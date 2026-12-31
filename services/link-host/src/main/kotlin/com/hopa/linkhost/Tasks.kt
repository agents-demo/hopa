package com.hopa.linkhost

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.TaskDraft
import com.hopa.backend.wire.BackendEnvelope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

sealed interface SendOutcome {
    data class Sent(val taskId: String, val replayed: Boolean) : SendOutcome

    data class Failed(val code: String) : SendOutcome
}

sealed interface GetOutcome {
    data class Found(val task: TaskRecord) : GetOutcome

    data class Failed(val code: String) : GetOutcome
}

/** Sends sealed goals with `operationId` as the frame id, tracks results and settles unknown sends. */
class TaskService(
    private val state: RuntimeState,
    private val events: EventWriter,
    private val store: TaskStore,
    private val diag: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ackTimeoutMs: Long = 10_000L,
    private val settleWaitMs: Long = 5_000L,
) {
    private sealed interface AcceptResult {
        data class Accepted(val taskId: String, val state: String, val duplicate: Boolean) : AcceptResult

        data class Refused(val code: String) : AcceptResult

        data object Unknown : AcceptResult
    }

    private sealed interface SendWait {
        data object NotSent : SendWait

        data class Await(val result: AcceptResult) : SendWait
    }

    private data class PendingSend(
        val operationId: String,
        val toDeviceId: String,
        val frame: BackendEnvelope,
    )

    private val acceptWaiters = ConcurrentHashMap<String, CompletableDeferred<AcceptResult>>()
    private val pendingSends = ConcurrentHashMap<String, PendingSend>()

    @Volatile
    private var link: BackendLink? = null

    fun attachLink(next: BackendLink?) {
        link = next
    }

    /** The socket stopped being live: pending acceptance waits become E_UNKNOWN, not a retry. */
    fun onLinkLost() {
        acceptWaiters.values.toList().forEach { it.complete(AcceptResult.Unknown) }
    }

    suspend fun send(operationId: String, toDeviceId: String, goal: String): SendOutcome {
        if (!state.snapshot().keyHeld) return SendOutcome.Failed(ErrorCodes.KEY_WAITING)
        val key = state.personalKey() ?: return SendOutcome.Failed(ErrorCodes.KEY_WAITING)
        val snapshot = state.snapshot()
        val liveLink = link
        if (!snapshot.connected || liveLink == null) return SendOutcome.Failed(ErrorCodes.LINK_DOWN)
        val session = snapshot.session ?: return SendOutcome.Failed(ErrorCodes.LINK_DOWN)
        val body = try {
            TaskDraft.sealedBody(key, goal)
        } catch (_: IllegalArgumentException) {
            return SendOutcome.Failed(ErrorCodes.SCHEMA)
        }
        val frame = BackendEnvelope(
            id = operationId,
            type = "task.create",
            ts = clock(),
            trace = traceFor(operationId),
            from = session.deviceId,
            to = toDeviceId,
            body = body,
        )
        val pending = PendingSend(operationId, toDeviceId, frame)
        pendingSends[operationId] = pending
        return when (val wait = sendAndAwait(pending, liveLink)) {
            SendWait.NotSent -> {
                pendingSends.remove(operationId, pending)
                SendOutcome.Failed(ErrorCodes.LINK_DOWN)
            }

            is SendWait.Await -> when (val result = wait.result) {
                is AcceptResult.Accepted -> {
                    pendingSends.remove(operationId, pending)
                    recordAccepted(pending, result.taskId, mapBackendState(result.state))
                    SendOutcome.Sent(result.taskId, result.duplicate)
                }

                is AcceptResult.Refused -> {
                    pendingSends.remove(operationId, pending)
                    SendOutcome.Failed(mapGatewayError(result.code))
                }

                AcceptResult.Unknown -> SendOutcome.Failed(ErrorCodes.UNKNOWN)
            }
        }
    }

    suspend fun get(taskId: String?, operationId: String?): GetOutcome {
        if (taskId != null && taskId.isNotBlank()) {
            store.findByTaskId(taskId)?.let { return GetOutcome.Found(it) }
        }
        if (operationId != null && operationId.isNotBlank()) {
            val normalized = canonicalUuid(operationId) ?: operationId
            store.findByOperationId(normalized)?.let { return GetOutcome.Found(it) }
            val pending = pendingSends[normalized] ?: pendingSends[operationId]
            if (pending != null) return settle(pending)
        }
        return GetOutcome.Failed(ErrorCodes.NOT_FOUND)
    }

    /** Resends the identical frame with the same operationId; the backend replays the row it kept. */
    private suspend fun settle(pending: PendingSend): GetOutcome {
        val liveLink = awaitConnectedLink() ?: return GetOutcome.Failed(ErrorCodes.LINK_DOWN)
        return when (val wait = sendAndAwait(pending, liveLink)) {
            SendWait.NotSent -> GetOutcome.Failed(ErrorCodes.LINK_DOWN)
            is SendWait.Await -> when (val result = wait.result) {
                is AcceptResult.Accepted -> {
                    pendingSends.remove(pending.operationId, pending)
                    val record = recordAccepted(pending, result.taskId, mapBackendState(result.state))
                    GetOutcome.Found(record)
                }

                is AcceptResult.Refused -> {
                    pendingSends.remove(pending.operationId, pending)
                    GetOutcome.Failed(mapGatewayError(result.code))
                }

                AcceptResult.Unknown -> GetOutcome.Failed(ErrorCodes.UNKNOWN)
            }
        }
    }

    private suspend fun awaitConnectedLink(): BackendLink? {
        link?.let { if (state.snapshot().connected) return it }
        if (settleWaitMs <= 0) return null
        val ready = withTimeoutOrNull(settleWaitMs) {
            state.revision.first { state.snapshot().connected && link != null }
        }
        return if (ready != null) link else null
    }

    private suspend fun sendAndAwait(pending: PendingSend, liveLink: BackendLink): SendWait {
        val trace = pending.frame.trace.orEmpty()
        val waiter = CompletableDeferred<AcceptResult>()
        acceptWaiters[trace] = waiter
        val sent = try {
            liveLink.send(pending.frame)
            true
        } catch (cancelled: CancellationException) {
            acceptWaiters.remove(trace)
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (!sent) {
            acceptWaiters.remove(trace)
            return SendWait.NotSent
        }
        val result = try {
            withTimeoutOrNull(ackTimeoutMs) { waiter.await() } ?: AcceptResult.Unknown
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            acceptWaiters.remove(trace)
        }
        return SendWait.Await(result)
    }

    /** Gateway frame handling: acceptance acks/refusals first, then relayed task replies. */
    suspend fun onReply(frame: BackendEnvelope) {
        if (frame.type == "task.ack") {
            val bodyTask = frame.body.stringOrNull("task")
            if (bodyTask != null) {
                val trace = frame.trace
                val waiter = if (trace != null) acceptWaiters.remove(trace) else null
                if (waiter != null) {
                    val state = frame.body.stringOrNull("state").orEmpty()
                    val duplicate = (frame.body["duplicate"] as? JsonPrimitive)?.booleanOrNull ?: false
                    waiter.complete(AcceptResult.Accepted(bodyTask, state, duplicate))
                }
                return
            }
        }
        if (frame.type == "error") {
            onServerError(frame)
            return
        }
        val taskId = frame.task?.takeIf { it.isNotBlank() } ?: return
        when (frame.type) {
            "task.ack" -> updateTask(taskId, "received", null)
            "task.progress" -> updateTask(taskId, "running", null)
            "task.result" -> {
                val denied = approvalDenied(frame.body)
                val nextState = if (denied) "denied" else "done"
                val summary = openResultSummary(frame.body, state.personalKey())
                updateTask(taskId, nextState, summary)
            }

            "task.error" -> {
                val code = frame.body.stringOrNull("code")
                val nextState = if (code == "E_DEADLINE") "expired" else "failed"
                updateTask(taskId, nextState, null)
            }
        }
    }

    /** A top-level gateway `error` frame refuses the pending create it echoes by trace. */
    suspend fun onServerError(frame: BackendEnvelope) {
        if (frame.type != "error") return
        val trace = frame.trace ?: return
        val waiter = acceptWaiters.remove(trace) ?: return
        val code = frame.body.stringOrNull("code") ?: "E_UNKNOWN"
        waiter.complete(AcceptResult.Refused(code))
    }

    private suspend fun recordAccepted(pending: PendingSend, taskId: String, state: String): TaskRecord {
        val existing = store.findByOperationId(pending.operationId) ?: store.findByTaskId(taskId)
        val same = existing?.takeIf { it.taskId == taskId }
        val resolvedState = if (same != null && isTerminal(same.state) && !isTerminal(state)) {
            same.state
        } else {
            state
        }
        val summary = same?.summary
        if (same != null && same.state == resolvedState && same.summary == summary) {
            return same
        }
        val record = TaskRecord(
            operationId = pending.operationId,
            taskId = taskId,
            toDeviceId = pending.toDeviceId,
            state = resolvedState,
            summary = summary,
            updatedAt = TaskStore.nowIso(clock()),
        )
        store.save(record)
        events.taskUpdated(record)
        return record
    }

    private suspend fun updateTask(taskId: String, nextState: String, summary: String?) {
        val current = store.findByTaskId(taskId) ?: return
        if (isTerminal(current.state)) {
            if (current.state != nextState) return
            if (summary == null || current.summary == summary) return
        }
        val mergedSummary = summary ?: current.summary
        if (current.state == nextState && current.summary == mergedSummary) return
        val updated = current.copy(
            state = nextState,
            summary = mergedSummary,
            updatedAt = TaskStore.nowIso(clock()),
        )
        store.save(updated)
        events.taskUpdated(updated)
    }

    companion object {
        val UUID_PATTERN = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
        const val MAX_SUMMARY_CHARS = 2_000

        fun canonicalUuid(value: String): String? {
            if (!UUID_PATTERN.matches(value)) return null
            return runCatching { UUID.fromString(value).toString() }.getOrNull()
        }

        /** Deterministic traceparent so a replay of the same operationId matches the backend's ack. */
        fun traceFor(operationId: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(operationId.toByteArray(Charsets.UTF_8))
            val traceId = hex(digest.copyOfRange(0, 16))
            val parentId = hex(digest.copyOfRange(16, 24))
            return "00-$traceId-$parentId-01"
        }

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        fun isTerminal(state: String): Boolean =
            state == "done" || state == "failed" || state == "denied" || state == "expired"

        fun mapBackendState(state: String): String = when (state) {
            "queued", "delivered" -> "sent"
            "acked" -> "received"
            "progress" -> "running"
            "needs_approval" -> "waiting_approval"
            "done" -> "done"
            "failed" -> "failed"
            "cancelled" -> "failed"
            "expired" -> "expired"
            else -> "sent"
        }

        fun mapGatewayError(code: String): String = when (code) {
            "E_TENANT", "E_DEVICE" -> ErrorCodes.DEVICE
            "E_SCHEMA" -> ErrorCodes.SCHEMA
            "E_AUTH" -> ErrorCodes.AUTH
            else -> ErrorCodes.LINK_DOWN
        }

        private fun approvalDenied(body: JsonObject): Boolean {
            val approval = body["approval"] as? JsonObject ?: return false
            val allow = (approval["allow"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
            return allow == false
        }

        /** Opens a sealed `{"text": ...}` result (or a plaintext `summary` for older senders). */
        fun openResultSummary(body: JsonObject, contentKey: ByteArray?): String? {
            val sealed = body.stringOrNull("sealed")
            val text = if (sealed != null) {
                if (contentKey == null) return null
                try {
                    val blob = Base64.getUrlDecoder().decode(sealed)
                    val plaintext = PayloadCipher.open(contentKey, blob)
                    val opened = Json.parseToJsonElement(String(plaintext, Charsets.UTF_8)).jsonObject
                    opened.stringOrNull("text") ?: opened.stringOrNull("summary")
                } catch (_: Exception) {
                    null
                }
            } else {
                body.stringOrNull("summary") ?: body.stringOrNull("text")
            }
            return text?.takeIf { it.isNotEmpty() }?.take(MAX_SUMMARY_CHARS)
        }

        private fun JsonObject.stringOrNull(key: String): String? {
            val primitive = this[key] as? JsonPrimitive ?: return null
            if (!primitive.isString) return null
            return primitive.contentOrNull
        }
    }
}
