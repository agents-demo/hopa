package com.hopa.embed.link

import com.hopa.approval.UiApprovalGateway
import com.hopa.backend.link.ProcessedTaskLog
import com.hopa.backend.pairing.BackendCredentials
import com.hopa.backend.wire.BackendEnvelope
import com.hopa.contracts.turn.TurnResult
import com.hopa.embed.link.remote.RemoteFileOutcome
import com.hopa.embed.link.remote.TaskSendState
import com.hopa.embed.link.session.SessionFixtures
import com.hopa.runtime.RunGate
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The link host wires every session callback to its embed handler. */
class EmbeddedBackendLinkTest {
    @Test
    fun `init wires every session callback to its embed handler`() = runBlocking {
        val settings = SessionFixtures.FakeSettings().paired("ws://x/v1/gateway")
        settings.setBackendContentKey(Base64.getEncoder().encodeToString(ByteArray(32) { 1 }))
        val fakeLink = SessionFixtures.FakeLink(
            credentials = BackendCredentials(
                deviceId = "d1",
                groupId = "h1",
                accessToken = "a1",
                refreshToken = "r1",
                expiresAt = "",
                gatewayUrl = "ws://x/v1/gateway",
            ),
            pushToken = { null },
            refresh = { null },
        )
        var stored: Map<String, Long> = emptyMap()
        val log = ProcessedTaskLog(load = { stored }, save = { stored = it })
        val synced = AtomicInteger()
        val link = EmbeddedBackendLink(
            settings = settings,
            currentSettings = { settings.snapshot },
            runGate = RunGate(),
            gateway = UiApprovalGateway(timeoutMillis = 100),
            processed = log,
            run = { TurnResult("Done.") },
            receiveFile = { RemoteFileOutcome.Failed("E_AGENT", false, "not used") },
            startService = {},
            stopService = {},
            ports = BackendLinkPorts(onSyncChanged = { seq -> synced.set(seq.toInt()) }),
            deviceName = "Xiaomi",
            appVersion = "0.1.0",
            linkFactory = { _, _, _, _, _ -> fakeLink },
        )
        try {
            link.session.onForeground()
            withTimeout(5_000) {
                while (
                    !fakeLink.started ||
                    fakeLink.onTask == null ||
                    fakeLink.onApproval == null ||
                    fakeLink.onDiagnostic == null ||
                    fakeLink.onSyncChanged == null ||
                    fakeLink.onReply == null ||
                    fakeLink.onBoard == null
                ) {
                    delay(10)
                }
            }
            assertNotNull(link.session.onTask)
            assertNotNull(link.session.onApproval)
            assertNotNull(link.session.onDiagnostic)
            assertNotNull(link.session.onSyncChanged)
            assertNotNull(link.session.onReply)
            assertNotNull(link.session.onError)

            fakeLink.onSyncChanged!!.invoke(7L)
            assertEquals(7, synced.get())

            // onTask: the delivery handler acks and runs through the runner.
            fakeLink.onTask!!.invoke(
                BackendEnvelope(
                    id = "e-task",
                    type = "task.create",
                    ts = 0,
                    trace = "trace-task",
                    from = "pc-1",
                    to = "d1",
                    task = "t-task",
                    body = buildJsonObject { put("goal", "open settings") },
                ),
            )
            assertEquals("task.error", fakeLink.sent.last().type)

            // onApproval: the approval handler acks and refuses a malformed body.
            fakeLink.onApproval!!.invoke(
                BackendEnvelope(
                    id = "e-approval",
                    type = "task.needs_approval",
                    ts = 0,
                    trace = "trace-approval",
                    from = "pc-1",
                    to = "d1",
                    task = "t-approval",
                    body = buildJsonObject {},
                ),
            )
            assertEquals("task.error", fakeLink.sent.last().type)
            assertEquals("E_SCHEMA", fakeLink.sent.last().body["code"]?.jsonPrimitive?.content)

            // onReply: a sent task's acceptance ack reaches the sender.
            val sendJob = async { link.sentTasks.send("pc-1", "Studio", "open settings") }
            withTimeout(5_000) { while (fakeLink.sent.none { it.type == "task.create" }) delay(10) }
            val sent = fakeLink.sent.last { it.type == "task.create" }
            fakeLink.onReply!!.invoke(
                BackendEnvelope(
                    id = "e-ack",
                    type = "task.ack",
                    ts = 0,
                    trace = sent.trace,
                    from = "server",
                    to = "d1",
                    body = buildJsonObject { put("task", "srv-1") },
                ),
            )
            assertEquals(TaskSendState.Sent("Studio", "srv-1"), sendJob.await())

            // onBoard error: a refused create reaches the sender by trace.
            link.sentTasks.reset()
            val refusedJob = async { link.sentTasks.send("pc-1", "Studio", "again") }
            withTimeout(5_000) {
                while (fakeLink.sent.count { it.type == "task.create" } < 2) delay(10)
            }
            val refused = fakeLink.sent.last { it.type == "task.create" }
            fakeLink.onBoard!!.invoke(
                BackendEnvelope(
                    id = "e-error",
                    type = "error",
                    ts = 0,
                    trace = refused.trace,
                    from = "server",
                    to = "d1",
                    body = buildJsonObject { put("code", "E_RATE") },
                ),
            )
            assertEquals(TaskSendState.Failed("E_RATE"), refusedJob.await())

            // onDiagnostic: the plaintext delivery is acked on the link.
            val before = fakeLink.acks.size
            fakeLink.onDiagnostic!!.invoke(
                BackendEnvelope(
                    id = "e-diag",
                    type = "diag.ping",
                    ts = 0,
                    trace = "trace-diag",
                    from = "server",
                    to = "d1",
                    task = "t-diag",
                ),
            )
            assertEquals(before + 1, fakeLink.acks.size)
            assertEquals("t-diag", fakeLink.acks.last().task)
            assertTrue(fakeLink.acks.last().trace == "trace-diag")
        } finally {
            link.session.disconnect()
        }
    }
}
