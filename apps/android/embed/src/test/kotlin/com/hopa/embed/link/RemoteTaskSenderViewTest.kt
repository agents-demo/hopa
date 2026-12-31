package com.hopa.embed.link

import com.hopa.backend.devices.DeviceListClient
import com.hopa.embed.BackendListener
import com.hopa.embed.DeviceView
import com.hopa.embed.link.session.SessionFixtures
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** T214: a remote task's sender view comes from the device list without secrets. */
class RemoteTaskSenderViewTest {
    private class RecordingListener : BackendListener {
        val waiting = CopyOnWriteArrayList<DeviceView>()

        override fun onDeviceWaiting(device: DeviceView) {
            waiting += device
        }

        override fun onRemoteTask(taskId: String, from: DeviceView, state: String, summary: String?) = Unit
    }

    private fun devicesJson(vararg entries: String): String =
        entries.joinToString(prefix = "[", postfix = "]")

    private fun entry(
        id: String,
        platform: String,
        name: String,
        current: Boolean = false,
    ): String = """{"id":"$id","memberId":"m1","platform":"$platform","name":"$name","current":$current}"""

    private fun server(status: Int = 200, body: String = "[]"): MockWebServer =
        MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (status == 200) {
                        MockResponse().setResponseCode(200).setBody(body)
                    } else {
                        MockResponse().setResponseCode(status).setBody("""{"code":"E_SYNC"}""")
                    }
            }
            start()
        }

    private fun approvals(
        server: MockWebServer,
        wrapped: WrappedDeviceRecord = InMemoryWrappedDeviceRecord(),
        online: Set<String> = emptySet(),
    ): DeviceApprovals {
        val settings = SessionFixtures.FakeSettings().paired(
            "ws://${server.hostName}:${server.port}/v1/gateway",
        )
        return DeviceApprovals(
            settings = settings,
            wrapped = wrapped,
            onlinePeers = { online },
            deviceListFactory = { DeviceListClient() },
            checkOnStart = false,
        )
    }

    @Test
    fun `sender view carries the device name platform key and reachability`() = runBlocking {
        val wrapped = InMemoryWrappedDeviceRecord().apply { add("h1", "d2") }
        val server = server(
            body = devicesJson(
                entry("d1", "android", "Phone", current = true),
                entry("d2", "windows", "Studio"),
                entry("d3", "digitalmate-server", "DigitalMate server"),
            ),
        )
        try {
            val approvals = approvals(server, wrapped = wrapped, online = setOf("d2"))

            val windows = approvals.senderView("d2")
            assertEquals("d2", windows.deviceId)
            assertEquals("Studio", windows.name)
            assertEquals("windows", windows.platform)
            assertFalse(windows.thisDevice)
            assertTrue(windows.hasKey)
            assertTrue(windows.reachable)

            val control = approvals.senderView("d3")
            assertEquals("d3", control.deviceId)
            assertEquals("DigitalMate server", control.name)
            assertEquals("digitalmate-server", control.platform)
            assertFalse(control.thisDevice)
            assertFalse(control.hasKey)
            assertFalse(control.reachable)

            // No token or key ever appears in the view.
            assertFalse(control.toString().contains("a1"))
            assertFalse(control.toString().contains("key"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `sender view falls back safely when the device list fails`() = runBlocking {
        val server = server(status = 500)
        try {
            val approvals = approvals(server, online = setOf("pc-unknown"))

            val control = approvals.senderView("digitalmate-server")
            assertEquals("digitalmate-server", control.deviceId)
            assertEquals("DigitalMate server", control.name)
            assertEquals("digitalmate-server", control.platform)
            assertFalse(control.thisDevice)

            val unknown = approvals.senderView("pc-unknown")
            assertEquals("pc-unknown", unknown.deviceId)
            assertEquals("pc-unknown", unknown.name)
            assertEquals("unknown", unknown.platform)
            assertFalse(unknown.thisDevice)
            assertFalse(unknown.hasKey)
            assertTrue(unknown.reachable)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `the shared listener can be set and unset`() {
        val server = server()
        try {
            val approvals = approvals(server)
            val listener = RecordingListener()
            assertNull(approvals.listenerOrNull())
            approvals.setListener(listener)
            assertSame(listener, approvals.listenerOrNull())
            approvals.setListener(null)
            assertNull(approvals.listenerOrNull())
        } finally {
            server.shutdown()
        }
    }
}
