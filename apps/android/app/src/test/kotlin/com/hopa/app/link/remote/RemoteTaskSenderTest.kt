package com.hopa.app.link.remote

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.link.TaskDraft
import com.hopa.backend.wire.BackendEnvelope
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The phone's side of a send. The server answers a create with either an
 * acceptance `task.ack` or a top-level `error`, both echoing the client's
 * traceparent, so the trace is the correlation key: a send reports success only
 * when its own ack arrives, and a refusal is the server's code.
 */
class RemoteTaskSenderTest {
    private val key = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun `a send is sealed and addressed while it waits for its ack`() = runBlocking {
        val link = SendRecordingLink()
        val sender = sender(link)
        val job = async { sender.send("pc-1", "Studio", "open the settings app") }
        link.sent.await()

        val frame = link.frames.single()
        assertEquals("task.create", frame.type)
        assertEquals("pc-1", frame.to)
        assertEquals("phone-1", frame.from)
        assertEquals("open the settings app", TaskDraft.goalOf(key, frame.body))
        assertFalse(frame.body.containsKey("goal"), "the goal must not travel in plaintext")
        assertEquals(TaskSendState.Sending("Studio"), sender.state.value)

        sender.onReply(ack("srv-1", frame.trace))
        assertEquals(TaskSendState.Sent("Studio", "srv-1"), job.await())
    }

    @Test
    fun `a refused create is the server's error code`() = runBlocking {
        val link = SendRecordingLink()
        val sender = sender(link)
        val job = async { sender.send("pc-1", "Studio", "open the settings app") }
        link.sent.await()

        sender.onError(error("E_TENANT", link.frames.single().trace))

        assertEquals(TaskSendState.Failed("E_TENANT"), job.await())
        assertEquals(TaskSendState.Failed("E_TENANT"), sender.state.value)
    }

    @Test
    fun `an error for another trace is ignored`() = runBlocking {
        val link = SendRecordingLink()
        val sender = sender(link)
        val job = async { sender.send("pc-1", "Studio", "open settings") }
        link.sent.await()

        sender.onError(error("E_RATE", OTHER_TRACE))

        assertTrue(sender.state.value is TaskSendState.Sending)
        sender.onReply(ack("srv-1", link.frames.single().trace))
        assertEquals(TaskSendState.Sent("Studio", "srv-1"), job.await())
    }

    @Test
    fun `a stale ack for another trace is ignored`() = runBlocking {
        val link = SendRecordingLink()
        val sender = sender(link)
        val job = async { sender.send("pc-1", "Studio", "open settings") }
        link.sent.await()

        sender.onReply(ack("srv-other", OTHER_TRACE))

        assertTrue(sender.state.value is TaskSendState.Sending)
        sender.onReply(ack("srv-1", link.frames.single().trace))
        assertEquals(TaskSendState.Sent("Studio", "srv-1"), job.await())
    }

    @Test
    fun `a missing ack is a timeout code, never a fabricated success`() = runBlocking {
        val link = SendRecordingLink()
        val sender = sender(link, ackTimeoutMs = 100)

        assertEquals(TaskSendState.Failed("E_TIMEOUT"), sender.send("pc-1", "Studio", "open settings"))
    }

    @Test
    fun `a sealed result after the acceptance ack is shown under the server id`() = runBlocking {
        val link = SendRecordingLink()
        val sender = sender(link)
        val job = async { sender.send("pc-1", "Studio", "open settings") }
        link.sent.await()
        sender.onReply(ack("srv-1", link.frames.single().trace))
        job.await()

        sender.onReply(result("srv-1", sealedText("opened it")))

        assertEquals(TaskSendState.Replied("Studio", "opened it"), sender.state.value)
    }

    @Test
    fun `a result from another device is ignored`() = runBlocking {
        val link = SendRecordingLink()
        val sender = sender(link)
        val job = async { sender.send("pc-1", "Studio", "open settings") }
        link.sent.await()
        sender.onReply(ack("srv-1", link.frames.single().trace))
        job.await()

        sender.onReply(result("srv-1", sealedText("not yours"), from = "tablet-9"))

        assertEquals(TaskSendState.Sent("Studio", "srv-1"), sender.state.value)
    }

    @Test
    fun `a result before the ack names an id is ignored`() = runBlocking {
        val link = SendRecordingLink()
        val sender = sender(link)
        val job = async { sender.send("pc-1", "Studio", "open settings") }
        link.sent.await()

        sender.onReply(result("srv-1", sealedText("too early")))

        assertTrue(sender.state.value is TaskSendState.Sending)
        sender.onReply(ack("srv-1", link.frames.single().trace))
        assertEquals(TaskSendState.Sent("Studio", "srv-1"), job.await())
    }

    @Test
    fun `a result sealed under another key is a schema failure`() = runBlocking {
        val link = SendRecordingLink()
        val sender = sender(link)
        val job = async { sender.send("pc-1", "Studio", "open settings") }
        link.sent.await()
        sender.onReply(ack("srv-1", link.frames.single().trace))
        job.await()

        val foreign = Base64.getUrlEncoder().withoutPadding().encodeToString(
            PayloadCipher.seal(ByteArray(32) { (it + 40).toByte() }, """{"text":"x"}""".toByteArray()),
        )
        sender.onReply(result("srv-1", foreign))

        assertEquals(TaskSendState.Failed("E_SCHEMA"), sender.state.value)
    }

    @Test
    fun `a peer error is its stable code`() = runBlocking {
        val link = SendRecordingLink()
        val sender = sender(link)
        val job = async { sender.send("pc-1", "Studio", "open settings") }
        link.sent.await()
        sender.onReply(ack("srv-1", link.frames.single().trace))
        job.await()

        sender.onReply(
            BackendEnvelope(
                id = "e-err",
                type = "task.error",
                ts = 0,
                from = "pc-1",
                to = "phone-1",
                task = "srv-1",
                body = buildJsonObject {
                    put("code", "E_POLICY")
                    put("message", "refused")
                    put("retryable", false)
                },
            ),
        )

        assertEquals(TaskSendState.Failed("E_POLICY"), sender.state.value)
    }

    @Test
    fun `no link is a device failure, not a crash`() = runBlocking {
        val sender = RemoteTaskSender(deviceId = { "phone-1" }, link = { null }, contentKey = { key })

        assertEquals(TaskSendState.Failed("E_DEVICE"), sender.send("pc-1", "Studio", "open settings"))
    }

    @Test
    fun `no household key is a schema failure`() = runBlocking {
        val sender = RemoteTaskSender(
            deviceId = { "phone-1" },
            link = { SendRecordingLink() },
            contentKey = { null },
        )

        assertEquals(TaskSendState.Failed("E_SCHEMA"), sender.send("pc-1", "Studio", "open settings"))
    }

    private fun sender(link: BackendLink, ackTimeoutMs: Long = 5_000) = RemoteTaskSender(
        deviceId = { "phone-1" },
        link = { link },
        contentKey = { key },
        ackTimeoutMs = ackTimeoutMs,
    )

    private fun ack(serverTask: String, trace: String?): BackendEnvelope = BackendEnvelope(
        id = "e-ack",
        type = "task.ack",
        ts = 0,
        trace = trace,
        from = "server",
        to = "phone-1",
        body = buildJsonObject { put("task", serverTask) },
    )

    private fun error(code: String, trace: String?): BackendEnvelope = BackendEnvelope(
        id = "e-error",
        type = "error",
        ts = 0,
        trace = trace,
        to = "phone-1",
        body = buildJsonObject { put("code", code) },
    )

    private fun result(serverTask: String, sealed: String, from: String = "pc-1"): BackendEnvelope = BackendEnvelope(
        id = "e-result",
        type = "task.result",
        ts = 0,
        from = from,
        to = "phone-1",
        task = serverTask,
        body = buildJsonObject { put("sealed", sealed) },
    )

    private fun sealedText(text: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(
        PayloadCipher.seal(key, buildJsonObject { put("text", text) }.toString().toByteArray()),
    )

    private companion object {
        const val OTHER_TRACE = "00-11111111111111111111111111111111-2222222222222222-01"
    }
}

private class SendRecordingLink : BackendLink {
    val frames = mutableListOf<BackendEnvelope>()
    val sent = CompletableDeferred<Unit>()
    override val state = MutableStateFlow<BackendState>(BackendState.Disconnected)
    override var onTask: (suspend (BackendEnvelope) -> Unit)? = null
    override var onApproval: (suspend (BackendEnvelope) -> Unit)? = null

    override fun start(scope: CoroutineScope) = Unit
    override suspend fun stop() = Unit

    override suspend fun send(frame: BackendEnvelope) {
        frames += frame
        sent.complete(Unit)
    }

    override suspend fun ack(task: BackendEnvelope) = Unit
    override suspend fun ping() = Unit
}
