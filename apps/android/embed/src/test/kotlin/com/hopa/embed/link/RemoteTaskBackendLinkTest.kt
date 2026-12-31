package com.hopa.embed.link

import com.hopa.approval.UiApprovalGateway
import com.hopa.backend.devices.DeviceListClient
import com.hopa.backend.link.ProcessedTaskLog
import com.hopa.backend.pairing.BackendCredentials
import com.hopa.backend.wire.BackendEnvelope
import com.hopa.capabilities.device.UnavailableDevicePort
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.turn.TurnResult
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.embed.BackendListener
import com.hopa.embed.DeviceView
import com.hopa.embed.link.remote.RemoteFileOutcome
import com.hopa.embed.link.remote.RemoteScreenState
import com.hopa.embed.link.session.SessionFixtures
import com.hopa.observation.source.ScreenSource
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.runtime.RunGate
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/** T214: the embedded backend link emits remote-task events to its shared listener. */
class RemoteTaskBackendLinkTest {
    private data class TaskEvent(val taskId: String, val from: DeviceView, val state: String, val summary: String?)

    private class RecordingListener : BackendListener {
        val events = CopyOnWriteArrayList<TaskEvent>()

        override fun onDeviceWaiting(device: DeviceView) = Unit

        override fun onRemoteTask(taskId: String, from: DeviceView, state: String, summary: String?) {
            events += TaskEvent(taskId, from, state, summary)
        }
    }

    private class StubDevice : DevicePort {
        override suspend fun observe(): Observation = Observation(
            id = "obs-test",
            timestamp = 0,
            screenSize = ScreenSize(width = 1080, height = 2400),
            tree = ObservationNode(type = "root"),
        )

        override suspend fun tap(ref: String?, x: Int?, y: Int?) = Unit
        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit
        override suspend fun launch(packageName: String) = Unit
        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = "com.android.settings"
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    private fun accessibilitySurface(): ScreenSourceDevice = ScreenSourceDevice(
        sources = listOf(ScreenSource("accessibility", StubDevice(), budgetMs = 50)),
        fallback = UnavailableDevicePort(),
    )

    private fun delivery(id: String): BackendEnvelope = BackendEnvelope(
        id = "e-$id",
        type = "task.create",
        ts = 0,
        trace = "trace-$id",
        from = "d3",
        to = "d1",
        task = id,
        body = buildJsonObject { put("goal", "open settings") },
    )

    @Test
    fun `a task from the gateway reaches the shared listener and duplicates stay quiet`() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET" && request.path == "/v1/devices") {
                    MockResponse().setResponseCode(200).setBody(
                        """[{"id":"d1","memberId":"m1","platform":"android","name":"Xiaomi","current":true},""" +
                            """{"id":"d3","memberId":"m1","platform":"digitalmate-server","name":"DigitalMate server"}]""",
                    )
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        server.start()
        val settings = SessionFixtures.FakeSettings().paired(
            "ws://${server.hostName}:${server.port}/v1/gateway",
        )
        val fakeLink = SessionFixtures.FakeLink(
            credentials = BackendCredentials(
                deviceId = "d1",
                groupId = "h1",
                accessToken = "a1",
                refreshToken = "r1",
                expiresAt = "",
                gatewayUrl = "ws://${server.hostName}:${server.port}/v1/gateway",
            ),
            pushToken = { null },
            refresh = { null },
        )
        var stored: Map<String, Long> = emptyMap()
        val log = ProcessedTaskLog(load = { stored }, save = { stored = it })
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
            ports = BackendLinkPorts(
                foreground = { true },
                surfaces = { accessibilitySurface() },
                screen = { RemoteScreenState(true, false, true, true) },
            ),
            deviceName = "Xiaomi",
            appVersion = "0.1.0",
            linkFactory = { _, _, _, _, _ -> fakeLink },
            deviceListFactory = { DeviceListClient() },
        )
        val listener = RecordingListener()
        try {
            link.deviceApprovals.setListener(listener)
            link.session.onForeground()
            withTimeout(5_000) { while (fakeLink.onTask == null) delay(10) }

            fakeLink.onTask!!.invoke(delivery("t-link"))

            assertEquals(
                listOf("received", "running", "done"),
                listener.events.map { it.state },
            )
            val first = listener.events.first()
            assertEquals("t-link", first.taskId)
            assertEquals("d3", first.from.deviceId)
            assertEquals("DigitalMate server", first.from.name)
            assertEquals("digitalmate-server", first.from.platform)
            assertFalse(first.from.thisDevice)
            assertEquals("Done.", listener.events.last().summary)

            fakeLink.onTask!!.invoke(delivery("t-link"))
            assertEquals(3, listener.events.size)

            link.deviceApprovals.setListener(null)
            fakeLink.onTask!!.invoke(delivery("t-link-2"))
            assertEquals(3, listener.events.size)
        } finally {
            link.session.disconnect()
            server.shutdown()
        }
    }
}
