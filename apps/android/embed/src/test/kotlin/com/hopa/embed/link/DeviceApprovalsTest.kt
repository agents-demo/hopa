package com.hopa.embed.link

import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.crypto.KeyWrapClient
import com.hopa.backend.devices.DeviceListClient
import com.hopa.backend.pairing.X25519Keys
import com.hopa.embed.BackendListener
import com.hopa.embed.DeviceView
import com.hopa.embed.link.session.SessionFixtures
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * T211 device approval (D6): waiting detection, Allow's wrap + local record,
 * Deny's revoke, the Windows/server parity and the no-auto-wrap rule.
 */
class DeviceApprovalsTest {
    private data class Call(val method: String, val path: String, val auth: String?, val body: JsonObject?)

    private class RecordingListener : BackendListener {
        val waiting = CopyOnWriteArrayList<DeviceView>()

        override fun onDeviceWaiting(device: DeviceView) {
            waiting += device
        }

        override fun onRemoteTask(taskId: String, from: DeviceView, state: String, summary: String?) = Unit
    }

    private class Fixture(
        val server: MockWebServer,
        val settings: SessionFixtures.FakeSettings,
        val calls: CopyOnWriteArrayList<Call>,
    ) : AutoCloseable {
        override fun close() = server.shutdown()
    }

    private fun b64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun deviceEntry(
        id: String,
        platform: String = "android",
        name: String = id,
        publicKey: ByteArray? = null,
        current: Boolean = false,
        revokedAt: String? = null,
    ): String {
        val key = publicKey?.let { ""","publicKey":"${b64Url(it)}"""" } ?: ""
        val revoked = revokedAt?.let { ""","revokedAt":"$it"""" } ?: ""
        return """{"id":"$id","memberId":"m1","platform":"$platform","name":"$name",""" +
            """"current":$current$key$revoked}"""
    }

    private fun jsonDevices(vararg entries: String): String =
        entries.joinToString(prefix = "[", postfix = "]")

    private suspend fun fixture(
        devices: () -> String,
        onPost: (() -> MockResponse)? = null,
        onDelete: ((String) -> MockResponse)? = null,
    ): Fixture {
        val calls = CopyOnWriteArrayList<Call>()
        val settings = SessionFixtures.FakeSettings()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val text = request.body.readUtf8()
                val body = text.takeIf { it.isNotBlank() }?.let {
                    runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull()
                }
                calls += Call(
                    method = request.method.orEmpty(),
                    path = request.path.orEmpty(),
                    auth = request.getHeader("Authorization"),
                    body = body,
                )
                return when {
                    request.method == "GET" && request.path == "/v1/devices" ->
                        MockResponse().setResponseCode(200).setBody(devices())
                    request.method == "POST" && request.path == "/v1/personal-key-wraps" ->
                        onPost?.invoke() ?: MockResponse().setResponseCode(201)
                            .setBody("""{"deviceId":"d2","wrapperDeviceId":"d1"}""")
                    request.method == "DELETE" && request.path.orEmpty().startsWith("/v1/devices/") ->
                        onDelete?.invoke(request.path.orEmpty().removePrefix("/v1/devices/"))
                            ?: MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val url = "ws://${server.hostName}:${server.port}/v1/gateway"
        settings.paired(url)
        settings.setBackendPrivateKey(Base64.getEncoder().encodeToString(testPhonePrivate))
        settings.setBackendContentKey(Base64.getEncoder().encodeToString(testContentKey))
        return Fixture(server, settings, calls)
    }

    private fun approvals(
        fixture: Fixture,
        wrapped: WrappedDeviceRecord = InMemoryWrappedDeviceRecord(),
        listener: BackendListener? = null,
        checkOnStart: Boolean = true,
        online: Set<String> = emptySet(),
    ): DeviceApprovals = DeviceApprovals(
        settings = fixture.settings,
        wrapped = wrapped,
        onlinePeers = { online },
        deviceListFactory = { DeviceListClient() },
        keyWrapFactory = { KeyWrapClient(it) },
        dispatcher = Dispatchers.IO,
        checkOnStart = checkOnStart,
        initialListener = listener,
    )

    private suspend fun awaitCondition(timeoutMs: Long = 5_000L, condition: suspend () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(5)
        }
    }

    private suspend fun devicesOf(approvals: DeviceApprovals): List<DeviceView> {
        val result = CompletableDeferred<List<DeviceView>>()
        approvals.devices { result.complete(it) }
        return withTimeout(5_000L) { result.await() }
    }

    @Test
    fun `an unwrapped device raises once and once again after a restart`() = runBlocking {
        val targetKey = X25519Keys.generatePrivateKey()
        val targetPublic = X25519Keys.publicKeyBytes(targetKey)
        val firstListener = RecordingListener()
        fixture(
            devices = {
                jsonDevices(
                    deviceEntry("d1", current = true),
                    deviceEntry("d2", platform = "windows", name = "Studio", publicKey = targetPublic),
                )
            },
        ).use { fixture ->
            val wrapped = InMemoryWrappedDeviceRecord()
            val approvals = approvals(
                fixture,
                wrapped = wrapped,
                listener = firstListener,
                online = setOf("d2"),
            )
            awaitCondition { firstListener.waiting.size == 1 }
            val view = firstListener.waiting.single()
            assertEquals("d2", view.deviceId)
            assertEquals("Studio", view.name)
            assertEquals("windows", view.platform)
            assertFalse(view.thisDevice)
            assertFalse(view.hasKey)
            assertTrue(view.reachable)

            // Repeated and overlapping checks do not repeat the event.
            approvals.checkWaiting()
            listOf(
                async(Dispatchers.IO) { approvals.checkWaiting() },
                async(Dispatchers.IO) { approvals.checkWaiting() },
                async(Dispatchers.IO) { approvals.checkWaiting() },
            ).awaitAll()
            assertEquals(1, firstListener.waiting.size)

            // A new process with the same persisted record raises it again on app start.
            val restartedListener = RecordingListener()
            val restarted = approvals(
                fixture,
                wrapped = wrapped,
                listener = restartedListener,
                checkOnStart = true,
            )
            awaitCondition { restartedListener.waiting.size == 1 }
            assertEquals("d2", restartedListener.waiting.single().deviceId)
            restarted.checkWaiting()
            assertEquals(1, restartedListener.waiting.size)

            assertEquals(0, fixture.calls.count { it.method == "POST" })
            assertEquals(0, fixture.calls.count { it.method == "DELETE" })
        }
    }

    @Test
    fun `Allow posts one wrap to the target and records it`() = runBlocking {
        val targetKey = X25519Keys.generatePrivateKey()
        val targetPublic = X25519Keys.publicKeyBytes(targetKey)
        val listener = RecordingListener()
        fixture(
            devices = {
                jsonDevices(
                    deviceEntry("d1", current = true),
                    deviceEntry("d2", platform = "windows", name = "Studio", publicKey = targetPublic),
                )
            },
            onPost = {
                MockResponse().setResponseCode(201)
                    .setBody("""{"deviceId":"d2","wrapperDeviceId":"d1"}""")
            },
        ).use { fixture ->
            val wrapped = InMemoryWrappedDeviceRecord()
            val approvals = approvals(fixture, wrapped = wrapped, listener = listener)
            awaitCondition { listener.waiting.size == 1 }

            approvals.allow("d2")
            awaitCondition { fixture.calls.any { it.method == "POST" } }
            awaitCondition { wrapped.list("h1").contains("d2") }

            val post = fixture.calls.single { it.method == "POST" }
            assertEquals("/v1/personal-key-wraps", post.path)
            assertEquals("Bearer a1", post.auth)
            assertEquals("d2", post.body?.get("deviceId")?.jsonPrimitive?.contentOrNull)
            val wrappedBytes = Base64.getUrlDecoder().decode(
                post.body?.get("wrappedKey")?.jsonPrimitive?.contentOrNull,
            )
            assertEquals(60, wrappedBytes.size)
            val unwrapped = KeyWrap.unwrapByDevice(wrappedBytes, testPhonePublic, targetKey)
            assertTrue(unwrapped.contentEquals(testContentKey))

            val views = devicesOf(approvals)
            assertEquals(2, views.size)
            val phone = views.single { it.deviceId == "d1" }
            val studio = views.single { it.deviceId == "d2" }
            assertTrue(phone.thisDevice)
            assertFalse(phone.hasKey)
            assertFalse(studio.thisDevice)
            assertTrue(studio.hasKey)
            assertEquals("windows", studio.platform)

            approvals.checkWaiting()
            assertEquals(1, listener.waiting.size)
        }
    }

    @Test
    fun `Allow posts again when another device already wrapped and when already recorded`() = runBlocking {
        val targetKey = X25519Keys.generatePrivateKey()
        val targetPublic = X25519Keys.publicKeyBytes(targetKey)
        var posts = 0
        fixture(
            devices = {
                jsonDevices(
                    deviceEntry("d1", current = true),
                    deviceEntry("d2", platform = "digitalmate-server", name = "Link host", publicKey = targetPublic),
                )
            },
            onPost = {
                posts += 1
                // The backend upserts and answers 200 when another device already wrapped this target.
                MockResponse().setResponseCode(200)
                    .setBody("""{"deviceId":"d2","wrapperDeviceId":"d0"}""")
            },
        ).use { fixture ->
            val wrapped = InMemoryWrappedDeviceRecord()
            val listener = RecordingListener()
            val approvals = approvals(fixture, wrapped = wrapped, listener = listener, checkOnStart = false)
            approvals.allow("d2")
            awaitCondition { posts == 1 }
            awaitCondition { wrapped.list("h1").contains("d2") }
            approvals.allow("d2")
            awaitCondition { posts == 2 }
            assertEquals(setOf("d2"), wrapped.list("h1"))

            approvals.checkWaiting()
            assertTrue(listener.waiting.isEmpty())
            val views = devicesOf(approvals)
            assertTrue(views.single { it.deviceId == "d2" }.hasKey)
            assertEquals(2, fixture.calls.count { it.method == "POST" })
        }
    }

    @Test
    fun `Deny revokes the device and excludes it from waiting and devices`() = runBlocking {
        var revoked = false
        val targetKey = X25519Keys.generatePrivateKey()
        val targetPublic = X25519Keys.publicKeyBytes(targetKey)
        fixture(
            devices = {
                val target = if (revoked) {
                    deviceEntry(
                        "d2",
                        platform = "windows",
                        name = "Studio",
                        publicKey = targetPublic,
                        revokedAt = "2026-12-31T00:00:00Z",
                    )
                } else {
                    deviceEntry("d2", platform = "windows", name = "Studio", publicKey = targetPublic)
                }
                jsonDevices(deviceEntry("d1", current = true), target)
            },
            onDelete = { id ->
                if (id == "d2") {
                    revoked = true
                    MockResponse().setResponseCode(204)
                } else {
                    MockResponse().setResponseCode(404).setBody("""{"code":"E_TENANT"}""")
                }
            },
        ).use { fixture ->
            val wrapped = InMemoryWrappedDeviceRecord()
            wrapped.add("h1", "d2")
            val listener = RecordingListener()
            val approvals = approvals(fixture, wrapped = wrapped, listener = listener, checkOnStart = false)

            approvals.deny("d2")
            awaitCondition { fixture.calls.any { it.method == "DELETE" } }
            awaitCondition { wrapped.list("h1").isEmpty() }

            val delete = fixture.calls.single { it.method == "DELETE" }
            assertEquals("/v1/devices/d2", delete.path)
            assertEquals("Bearer a1", delete.auth)
            assertTrue(revoked)

            val views = devicesOf(approvals)
            assertEquals(listOf("d1"), views.map { it.deviceId })
            approvals.checkWaiting()
            assertTrue(listener.waiting.isEmpty())
        }
    }

    @Test
    fun `a 404 E_TENANT deny is handled safely and a refused deny keeps the record`() = runBlocking {
        val targetKey = X25519Keys.generatePrivateKey()
        val targetPublic = X25519Keys.publicKeyBytes(targetKey)
        fixture(
            devices = {
                jsonDevices(
                    deviceEntry("d1", current = true),
                    deviceEntry("d2", platform = "windows", name = "Studio", publicKey = targetPublic),
                )
            },
            onDelete = { id ->
                when (id) {
                    "d2" -> MockResponse().setResponseCode(404).setBody("""{"code":"E_TENANT"}""")
                    else -> MockResponse().setResponseCode(400).setBody("""{"code":"E_SCHEMA"}""")
                }
            },
        ).use { fixture ->
            val wrapped = InMemoryWrappedDeviceRecord()
            wrapped.add("h1", "d2")
            wrapped.add("h1", "d3")
            val listener = RecordingListener()
            val approvals = approvals(fixture, wrapped = wrapped, listener = listener, checkOnStart = false)

            approvals.deny("d2")
            awaitCondition { fixture.calls.any { it.method == "DELETE" && it.path == "/v1/devices/d2" } }
            awaitCondition { wrapped.list("h1") == setOf("d3") }

            approvals.deny("d3")
            awaitCondition { fixture.calls.any { it.method == "DELETE" && it.path == "/v1/devices/d3" } }
            delay(50)
            assertEquals(setOf("d3"), wrapped.list("h1"))

            approvals.checkWaiting()
            assertTrue(listener.waiting.isEmpty())
            val views = devicesOf(approvals)
            assertEquals(listOf("d1"), views.map { it.deviceId })
        }
    }

    @Test
    fun `a QR-paired Windows PC and a DigitalMate server device are treated alike`() = runBlocking {
        val windowsKey = X25519Keys.generatePrivateKey()
        val serverKey = X25519Keys.generatePrivateKey()
        val listener = RecordingListener()
        fixture(
            devices = {
                jsonDevices(
                    deviceEntry("d1", current = true),
                    deviceEntry(
                        "d2",
                        platform = "windows",
                        name = "Studio",
                        publicKey = X25519Keys.publicKeyBytes(windowsKey),
                    ),
                    deviceEntry(
                        "d3",
                        platform = "digitalmate-server",
                        name = "Link host",
                        publicKey = X25519Keys.publicKeyBytes(serverKey),
                    ),
                )
            },
        ).use { fixture ->
            val wrapped = InMemoryWrappedDeviceRecord()
            val approvals = approvals(fixture, wrapped = wrapped, listener = listener)
            awaitCondition { listener.waiting.size == 2 }
            val events = listener.waiting.associateBy { it.deviceId }
            assertEquals(setOf("d2", "d3"), events.keys)
            assertEquals("windows", events.getValue("d2").platform)
            assertEquals("digitalmate-server", events.getValue("d3").platform)
            assertFalse(events.getValue("d2").thisDevice)
            assertFalse(events.getValue("d3").thisDevice)

            approvals.allow("d2")
            awaitCondition { wrapped.list("h1").contains("d2") }
            val views = devicesOf(approvals)
            assertTrue(views.single { it.deviceId == "d2" }.hasKey)
            assertFalse(views.single { it.deviceId == "d3" }.hasKey)

            // A restart with the persisted record leaves only the still-unwrapped server device waiting.
            val restartedListener = RecordingListener()
            val restarted = approvals(
                fixture,
                wrapped = wrapped,
                listener = restartedListener,
                checkOnStart = true,
            )
            awaitCondition { restartedListener.waiting.size == 1 }
            assertEquals("d3", restartedListener.waiting.single().deviceId)
        }
    }

    @Test
    fun `sign-in, app start and gateway changes never post a wrap`() = runBlocking {
        val targetKey = X25519Keys.generatePrivateKey()
        val targetPublic = X25519Keys.publicKeyBytes(targetKey)
        val listener = RecordingListener()
        fixture(
            devices = {
                jsonDevices(
                    deviceEntry("d1", current = true),
                    deviceEntry("d2", platform = "windows", name = "Studio", publicKey = targetPublic),
                )
            },
        ).use { fixture ->
            val wrapped = InMemoryWrappedDeviceRecord()
            val approvals = approvals(fixture, wrapped = wrapped, listener = listener, checkOnStart = true)
            awaitCondition { listener.waiting.size == 1 }
            approvals.onSignedIn()
            approvals.onGatewayDevicesChanged()
            approvals.setListener(RecordingListener())
            approvals.setListener(listener)
            listOf(
                async(Dispatchers.IO) { approvals.checkWaiting() },
                async(Dispatchers.IO) { approvals.checkWaiting() },
            ).awaitAll()
            awaitCondition { fixture.calls.count { it.method == "GET" } >= 1 }
            delay(50)
            assertEquals(0, fixture.calls.count { it.method == "POST" })
            assertEquals(0, fixture.calls.count { it.method == "DELETE" })
            assertEquals(1, listener.waiting.size)
            assertTrue(wrapped.list("h1").isEmpty())
        }
    }

    private companion object {
        val testPhonePrivate: ByteArray = X25519Keys.generatePrivateKey()
        val testPhonePublic: ByteArray = X25519Keys.publicKeyBytes(testPhonePrivate)
        val testContentKey: ByteArray = ByteArray(32) { index -> (index + 11).toByte() }
    }
}
