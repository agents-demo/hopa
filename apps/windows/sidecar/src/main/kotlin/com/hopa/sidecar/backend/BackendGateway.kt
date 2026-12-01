package com.hopa.sidecar.backend

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.TaskDraft
import com.hopa.backend.wire.BackendEnvelope
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The phone's answer to one approval ask: the sender and the `approval` object
 * it signed. The whole answer travels back to
 * [com.hopa.sidecar.approval.HostApproval], which checks the tap and the
 * signature against the question it asked; the window never re-builds it.
 */
data class ApprovalAnswer(
    val from: String,
    val approval: JsonObject,
    val allow: Boolean,
)

/**
 * The outcome of one task this PC sent: the server accepted it (with the task
 * id it routes under), refused it, or never answered.
 */
sealed interface TaskSendOutcome {
    data class Accepted(val taskId: String) : TaskSendOutcome

    data class Refused(val code: String) : TaskSendOutcome

    data object TimedOut : TaskSendOutcome
}

/**
 * The sidecar's side of the gateway: encrypted `task.create` in, the engine's
 * answer sealed into `task.result`, and the plaintext `diag.*` exemption.
 *
 * Bodies are the R29 convention: a real task body is
 * `{"sealed": base64url(IV(12) || ciphertext || tag(16))}` under the household
 * content key, with plaintext `{"goal": ...}` inbound and `{"text": ...}`
 * outbound. Diagnostics (and only diagnostics) travel in plaintext.
 *
 * A malformed or unauthenticated body becomes a `task.error`, never a thrown
 * handler: one bad frame must not cost the link. Log lines carry the frame
 * type and task id only, never a body, a key or a token.
 */
class BackendGateway(
    private val link: BackendLink,
    private val contentKey: ByteArray,
    private val run: suspend (goal: String) -> String,
    private val onDiagState: () -> JsonObject = { JsonObject(emptyMap()) },
    private val deviceId: () -> String = { "" },
    private val phoneId: () -> String? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    init {
        require(contentKey.size == CONTENT_KEY_BYTES) {
            "content key must be $CONTENT_KEY_BYTES bytes"
        }
    }

    /**
     * The one approval awaiting a phone answer. Approvals are serialised by the
     * engine turn gate and `ApprovalRouter` asks one at a time, so a single slot
     * is enough. [serverTask] is the id the server reassigns — learned from its
     * acceptance `task.ack` body, never from the envelope we sent.
     *
     * [trace] is the traceparent this ask sent. Both the acceptance ack and its
     * refusal echo it, so a `task.send` ack for a different trace can never be
     * mistaken for this ask's ack.
     */
    private class Waiting(
        val clientTask: String,
        val phone: String,
        val trace: String,
        val answer: CompletableDeferred<ApprovalAnswer>,
    ) {
        @Volatile var serverTask: String? = null
    }

    @Volatile
    private var waiting: Waiting? = null

    /** The one task this PC sent, awaiting its acceptance ack or refusal, by trace. */
    private class Sending(
        val trace: String,
        val answer: CompletableDeferred<TaskSendOutcome>,
    )

    @Volatile
    private var sending: Sending? = null

    /**
     * Points the link's delivery seams at this gateway. [link.onBoard] is a
     * single slot: the board installs its handler before this gateway attaches
     * (`GatewayHost.start` starts the board first), and the board needs the same
     * `error`, `board.op.ack` and `board.changed` frames. Keep that handler and
     * chain to it instead of replacing it, so the board's appends still get
     * their ack and the gateway still sees the refusal of a task it sent.
     */
    fun attach() {
        link.onTask = { frame -> dispatch(frame) }
        // `diag.*` is plaintext and goal-less; the shared client keeps it off
        // the goal-bearing task handler so Android never turns it into a task.
        link.onDiagnostic = { frame -> dispatch(frame) }
        // The phone's answer to an approval we asked arrives as a relayed
        // `task.result`; route it to the waiter, never to the task handler.
        link.onReply = { frame -> onReply(frame) }
        val board = link.onBoard
        link.onBoard = { frame ->
            // A top-level `error` can refuse a task we sent or a board op, so
            // both handlers see it.
            if (frame.type == "error") {
                onGatewayError(frame)
            }
            board?.invoke(frame)
        }
    }

    /**
     * Puts one approval question to the phone and waits for its answer. The
     * frame mirrors the engine's `gateway.approval.ask` request — the body is
     * `{goal, approval}` built by [GatewayHost.askApproval], and the decision
     * comes back as a relayed `task.result` whose `body.approval.allow` is a
     * JSON boolean. A missing phone, a send failure, a timeout and a malformed
     * answer all return null, which never allows.
     *
     * The whole answer, not just the boolean, travels back: the sidecar's
     * [com.hopa.sidecar.approval.HostApproval] checks the tap and the signature
     * against the question it asked, so the sender and the `approval` object
     * must arrive unchanged.
     */
    suspend fun askApproval(body: JsonObject, timeoutMs: Long): ApprovalAnswer? {
        val to = phoneId() ?: return null
        val clientTask = newId()
        // A traceparent joins the ask to its acceptance ack (and to its refusal):
        // both echo it, and a send's ack carries a different one.
        val trace = TaskDraft.newTraceparent()
        val request = Waiting(clientTask = clientTask, phone = to, trace = trace, answer = CompletableDeferred())
        waiting = request
        try {
            try {
                link.send(
                    BackendEnvelope(
                        id = newId(),
                        type = "task.needs_approval",
                        ts = clock(),
                        trace = trace,
                        from = deviceId(),
                        to = to,
                        task = clientTask,
                        body = body,
                    ),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                warn("task.needs_approval task=$clientTask send failed (${failed.javaClass.simpleName})")
                return null
            }
            return withTimeoutOrNull(timeoutMs) { request.answer.await() }
        } finally {
            // Only clear the slot if this ask still owns it: a newer ask must
            // not be cleared by a finishing one.
            if (waiting === request) {
                waiting = null
            }
        }
    }

    /**
     * Seals nothing and runs nothing: it sends one already-sealed `task.create`
     * and waits for the server's answer, matched by the frame's traceparent.
     *
     * A create is only a success once the acceptance `task.ack` names the
     * server-assigned id; a top-level `error` is the refusal's stable code, and
     * silence is [TaskSendOutcome.TimedOut] — never a fabricated success.
     */
    suspend fun sendTask(frame: BackendEnvelope, timeoutMs: Long = SEND_TIMEOUT_MS): TaskSendOutcome {
        val trace = frame.trace?.takeIf { it.isNotBlank() } ?: return TaskSendOutcome.Refused("E_SCHEMA")
        val request = Sending(trace = trace, answer = CompletableDeferred())
        sending = request
        try {
            try {
                link.send(frame)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                warn("task.send failed (${failed.javaClass.simpleName})")
                return TaskSendOutcome.Refused("E_DEVICE")
            }
            return withTimeoutOrNull(timeoutMs) { request.answer.await() } ?: TaskSendOutcome.TimedOut
        } finally {
            if (sending === request) {
                sending = null
            }
        }
    }

    /**
     * A relayed reply. An acceptance `task.ack` teaches us the server-assigned
     * task id; a `task.result` from the phone we asked completes the ask with
     * its boolean `body.approval.allow`. A malformed body never completes as
     * allow, and nothing else is an answer.
     */
    private fun onReply(frame: BackendEnvelope) {
        when (frame.type) {
            "task.ack" -> onAck(frame)
            "task.result" -> onResult(frame)
            else -> Unit
        }
    }

    /** The server's acceptance ack carries the reassigned task id in its body. */
    private fun onAck(frame: BackendEnvelope) {
        // A send's acceptance is claimed by its own trace first, so it can never
        // be written into the approval slot (and vice versa).
        val send = sending
        if (send != null && frame.trace == send.trace) {
            val serverTask = serverTaskOf(frame) ?: return
            send.answer.complete(TaskSendOutcome.Accepted(serverTask))
            return
        }
        val request = waiting ?: return
        // Only the ask's own ack names its server id; a frame from another
        // trace (a task.send, or an older ask) must not touch this slot.
        if (frame.trace != request.trace) return
        val serverTask = serverTaskOf(frame) ?: return
        request.serverTask = serverTask
    }

    /** `body.task` as a non-blank string, or null. */
    private fun serverTaskOf(frame: BackendEnvelope): String? =
        (frame.body["task"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }

    /** A refused frame: only the send whose trace it echoes is answered. */
    private fun onGatewayError(frame: BackendEnvelope) {
        val send = sending ?: return
        if (frame.trace != send.trace) return
        val code = (frame.body["code"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: "E_AGENT"
        send.answer.complete(TaskSendOutcome.Refused(code))
    }

    private fun onResult(frame: BackendEnvelope) {
        val request = waiting ?: return
        // A decision is only accepted from the phone we asked, and only when the
        // acceptance ack has already taught us the server-assigned id and the
        // result names exactly that id. A result before the ack, a mismatched id
        // or a missing id is a deny-by-timeout, never an allow.
        val serverTask = request.serverTask ?: return
        if (frame.from != request.phone) return
        if (frame.task != serverTask) return
        val answer = approvalAnswer(frame) ?: return
        request.answer.complete(answer)
    }

    /** Null unless the body carries a JSON-boolean `approval.allow`; the sender must be known. */
    private fun approvalAnswer(frame: BackendEnvelope): ApprovalAnswer? {
        val from = frame.from?.takeIf { it.isNotBlank() } ?: return null
        val approval = frame.body["approval"] as? JsonObject ?: return null
        val allow = approval["allow"] as? JsonPrimitive ?: return null
        if (allow.isString) return null
        val boolean = allow.content.toBooleanStrictOrNull() ?: return null
        return ApprovalAnswer(from = from, approval = approval, allow = boolean)
    }

    /** Whether an approval ask is still awaiting a phone answer. Visible for tests. */
    internal fun hasPendingApproval(): Boolean = waiting != null

    /**
     * Handles one delivered frame and returns the reply to send, or null when
     * the frame is not ours. Visible for tests; [attach] wires it to the link.
     */
    suspend fun handle(frame: BackendEnvelope): BackendEnvelope? = when {
        frame.type == "admin.action" -> handleAction(frame)
        frame.type == "task.create" -> handleCreate(frame)
        frame.type in DIAG_TYPES -> handleDiag(frame)
        else -> null
    }

    /**
     * Starts the link and keeps this coroutine alive until the caller's scope
     * is cancelled. Handler failures are caught per frame, so a thrown turn
     * never kills the link.
     */
    suspend fun runForever(scope: CoroutineScope) {
        attach()
        link.start(scope)
        awaitCancellation()
    }

    /**
     * A server-authored `admin.action` arrives in plaintext: the server wrote
     * the goal, so there is nothing to unseal. The turn runs and its answer is
     * recorded by the engine (records/conversation); the reply is status-only so
     * the answer text never enters a server task event. Failure is a `task.error`
     * with only the class name logged, exactly as the sealed path does.
     */
    private suspend fun handleAction(frame: BackendEnvelope): BackendEnvelope {
        val goal = (frame.body["goal"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return error(frame, "E_SCHEMA", "admin.action needs a goal")

        try {
            run(goal)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            warn("admin.action task=${frame.task} run failed (${failed.javaClass.simpleName})")
            return error(frame, "E_AGENT", "the sidecar could not run the task")
        }

        return result(frame, buildJsonObject { put("plaintext", true) })
    }

    private suspend fun handleCreate(frame: BackendEnvelope): BackendEnvelope {
        val sealedText = (frame.body["sealed"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: return error(frame, "E_SCHEMA", "task.create needs a sealed body")

        val blob = try {
            Base64.getUrlDecoder().decode(sealedText)
        } catch (malformed: IllegalArgumentException) {
            return error(frame, "E_DECRYPT", "the sealed task body is not base64url")
        }
        val plaintext = try {
            PayloadCipher.open(contentKey, blob)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unauthentic: Exception) {
            // Tampered ciphertext, a wrong key or a truncated blob.
            return error(frame, "E_DECRYPT", "the sealed task body failed authentication")
        }
        val goal = try {
            val body = Json.parseToJsonElement(String(plaintext, Charsets.UTF_8)).jsonObject
            (body["goal"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.contentOrNull
                ?.takeIf { it.isNotBlank() }
        } catch (malformed: Exception) {
            null
        } ?: return error(frame, "E_SCHEMA", "the sealed task body is not a goal")

        val answer = try {
            run(goal)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            // The exception text may quote the goal or a model reply, so only
            // the class name is logged and only a stable code is sent.
            warn("task.create task=${frame.task} run failed (${failed.javaClass.simpleName})")
            return error(frame, "E_AGENT", "the sidecar could not run the task")
        }

        val sealed = PayloadCipher.seal(
            contentKey,
            buildJsonObject { put("text", answer) }.toString().toByteArray(Charsets.UTF_8),
        )
        return result(frame, buildJsonObject { put("sealed", base64Url(sealed)) })
    }

    private suspend fun handleDiag(frame: BackendEnvelope): BackendEnvelope {
        val body = when (frame.type) {
            "diag.ping" -> JsonObject(frame.body + ("pong" to JsonPrimitive(clock())))
            "diag.state" -> {
                val state = runCatching { onDiagState() }.getOrElse { JsonObject(emptyMap()) }
                JsonObject(state + ("platform" to JsonPrimitive("windows")))
            }
            else -> buildJsonObject { put("reset", "accepted") }
        }
        return result(frame, body)
    }

    /**
     * Sends the reply first and acks only then. A failed send leaves the task
     * unacked, so the server redelivers it after a reconnect.
     */
    private suspend fun acknowledge(frame: BackendEnvelope) {
        try {
            link.ack(frame)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            warn("task.ack ${frame.type} task=${frame.task} failed (${failed.javaClass.simpleName})")
        }
    }

    private suspend fun dispatch(frame: BackendEnvelope) {
        try {
            val reply = handle(frame) ?: return
            try {
                link.send(reply)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                warn("send ${frame.type} task=${frame.task} failed (${failed.javaClass.simpleName})")
                return
            }
            acknowledge(frame)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            warn("${frame.type} task=${frame.task} failed (${failed.javaClass.simpleName})")
        }
    }

    private fun result(frame: BackendEnvelope, body: JsonObject): BackendEnvelope = BackendEnvelope(
        id = newId(),
        type = "task.result",
        ts = clock(),
        trace = frame.trace,
        to = frame.from,
        task = frame.task,
        body = body,
    )

    private fun error(frame: BackendEnvelope, code: String, message: String): BackendEnvelope = BackendEnvelope(
        id = newId(),
        type = "task.error",
        ts = clock(),
        trace = frame.trace,
        to = frame.from,
        task = frame.task,
        body = buildJsonObject {
            put("code", code)
            put("message", message)
            put("retryable", false)
        },
    )

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** Identifier-only; a body or an exception text could carry a secret. */
    private fun warn(text: String) {
        System.err.println("[gateway] $text")
        System.err.flush()
    }

    private companion object {
        const val CONTENT_KEY_BYTES = 32

        /** How long a `task.send` waits for the server's acceptance or refusal. */
        const val SEND_TIMEOUT_MS = 10_000L

        val DIAG_TYPES = setOf("diag.ping", "diag.state", "diag.reset")
    }
}
