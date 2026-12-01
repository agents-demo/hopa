package com.hopa.app.link.remote

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.TaskDraft
import com.hopa.backend.wire.BackendEnvelope
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * One direction of a composer: seal a goal with the household key, send the
 * `task.create`, and wait for the server to accept or refuse it.
 *
 * A `task.create` is not a success when it leaves the socket. The server answers
 * a rejected create with a top-level `error` and an accepted one with a
 * `task.ack` whose body names the task id it routes under; both echo the
 * client's traceparent, so the send's `trace` is the correlation key. A send
 * reports [TaskSendState.Sent] only for its own acceptance, the server's code
 * for a refusal, and `E_TIMEOUT` when neither arrives — never a fabricated
 * success.
 *
 * The peer's answer arrives later as a `task.result` for the server-assigned
 * id. Only a reply from the peer we addressed, naming exactly that id, is shown.
 *
 * Only one send is in flight: the composer is one dialog, and a second send
 * replaces the pending one instead of interleaving two conversations.
 */
class RemoteTaskSender(
    private val deviceId: () -> String,
    private val link: () -> BackendLink?,
    private val contentKey: suspend () -> ByteArray?,
    private val ackTimeoutMs: Long = DEFAULT_ACK_TIMEOUT_MS,
) {
    private val _state = MutableStateFlow<TaskSendState>(TaskSendState.Idle)
    val state: StateFlow<TaskSendState> = _state.asStateFlow()

    private class Pending(
        val trace: String,
        val toDeviceId: String,
        val toName: String,
    ) {
        val answer = CompletableDeferred<TaskSendState>()

        @Volatile
        var serverTask: String? = null
    }

    @Volatile
    private var pending: Pending? = null

    /** For a sheet opening again: the last answer belongs to the last send. */
    fun reset() {
        pending = null
        _state.value = TaskSendState.Idle
    }

    /** Seals and sends one goal; the outcome is also [state] by the time it returns. */
    suspend fun send(toDeviceId: String, toName: String, goal: String): TaskSendState {
        val live = link() ?: return fail("E_DEVICE")
        val key = contentKey() ?: return fail("E_SCHEMA")
        val frame = try {
            TaskDraft.create(key, toDeviceId, deviceId(), goal)
        } catch (invalid: IllegalArgumentException) {
            return fail("E_SCHEMA")
        }
        val trace = frame.trace.orEmpty()
        if (trace.isBlank()) return fail("E_SCHEMA")
        val request = Pending(trace, toDeviceId, toName)
        pending = request
        _state.value = TaskSendState.Sending(toName)
        try {
            live.send(frame)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            return fail("E_DEVICE")
        }
        // The acceptance ack and the refusal race the same deadline. A late
        // frame after this point belongs to a send nobody is showing.
        val outcome = withTimeoutOrNull(ackTimeoutMs) { request.answer.await() }
            ?: return fail("E_TIMEOUT")
        return outcome
    }

    /**
     * A relayed `task.ack`/`task.result`/`task.error` on this device's socket.
     * An ack is accepted only for the pending send's trace; a result only from
     * the addressed peer for the server-assigned id.
     */
    suspend fun onReply(frame: BackendEnvelope) {
        val request = pending ?: return
        when (frame.type) {
            "task.ack" -> {
                if (frame.trace != request.trace) return
                val serverTask = (frame.body["task"] as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                    ?: return
                request.serverTask = serverTask
                val accepted = TaskSendState.Sent(request.toName, serverTask)
                _state.value = accepted
                request.answer.complete(accepted)
            }

            "task.result", "task.error" -> {
                val serverTask = request.serverTask ?: return
                if (frame.from != request.toDeviceId) return
                if (frame.task != serverTask) return
                val next = if (frame.type == "task.error") {
                    TaskSendState.Failed(
                        (frame.body["code"] as? JsonPrimitive)?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                            ?: "E_AGENT",
                    )
                } else {
                    val text = openText(frame)
                    if (text == null) TaskSendState.Failed("E_SCHEMA") else TaskSendState.Replied(request.toName, text)
                }
                pending = null
                _state.value = next
                request.answer.complete(next)
            }
        }
    }

    /** A gateway `error` frame: the server refused the create. Matched by trace. */
    suspend fun onError(frame: BackendEnvelope) {
        val request = pending ?: return
        if (frame.type != "error") return
        if (frame.trace != request.trace) return
        val code = (frame.body["code"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: "E_AGENT"
        pending = null
        val refused = TaskSendState.Failed(code)
        _state.value = refused
        request.answer.complete(refused)
    }

    /** The peer's `{"sealed": base64url({"text": …})}` answer, or null. */
    private suspend fun openText(frame: BackendEnvelope): String? {
        val sealed = (frame.body["sealed"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val key = contentKey() ?: return null
        return try {
            val blob = Base64.getUrlDecoder().decode(sealed)
            val body = Json.parseToJsonElement(String(PayloadCipher.open(key, blob), Charsets.UTF_8)).jsonObject
            (body["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        } catch (unreadable: Exception) {
            null
        }
    }

    private fun fail(code: String): TaskSendState {
        pending = null
        val failed = TaskSendState.Failed(code)
        _state.value = failed
        return failed
    }

    companion object {
        /** How long a create may wait for the server's acceptance or refusal. */
        const val DEFAULT_ACK_TIMEOUT_MS = 10_000L
    }
}
