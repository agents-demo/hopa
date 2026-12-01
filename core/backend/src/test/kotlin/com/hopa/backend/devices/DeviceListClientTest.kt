package com.hopa.backend.devices

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `GET /v1/devices` with the caller's bearer, against a loopback server. Both
 * apps list the household from here, so the parse must fail closed: a device
 * without an id is dropped, and a refused call is a stable code, never a crash.
 */
class DeviceListClientTest {
    @Test
    fun `the household's devices are parsed with their state`() {
        withServer(okJson(DEVICES)) { server ->
            val devices = runBlocking {
                DeviceListClient(http = OkHttpClient()).list(server.gatewayUrl(), "token")
            }

            assertEquals(2, devices.size)
            val phone = devices.first()
            assertEquals("phone-1", phone.id)
            assertEquals("m-1", phone.memberId)
            assertEquals("android", phone.platform)
            assertEquals("Pixel", phone.name)
            assertEquals("2026-11-30T09:00:00Z", phone.lastSeenAt)
            assertNull(phone.revokedAt)
            assertTrue(phone.current)
            assertEquals("pc-1", devices[1].id)
            assertTrue(devices[1].revokedAt != null)
        }
    }

    @Test
    fun `the request carries the bearer and names the devices route`() {
        withServer(okJson(emptyList())) { server ->
            runBlocking { DeviceListClient(http = OkHttpClient()).list(server.gatewayUrl(), "token-1") }

            val request = server.takeRequest()
            assertEquals("/v1/devices", request.path)
            assertEquals("Bearer token-1", request.getHeader("Authorization"))
        }
    }

    @Test
    fun `a device without an id is dropped, not invented`() {
        withServer(
            okJson(
                listOf(
                    """{"id":"phone-1","memberId":"m-1","platform":"android","name":"Pixel","current":true}""",
                    """{"memberId":"m-1","platform":"android","name":"Ghost","current":false}""",
                ),
            ),
        ) { server ->
            val devices = runBlocking {
                DeviceListClient(http = OkHttpClient()).list(server.gatewayUrl(), "token")
            }

            assertEquals(listOf("phone-1"), devices.map { it.id })
        }
    }

    @Test
    fun `a refused call is its stable code`() {
        withServer(
            MockResponse().setResponseCode(401)
                .setBody("""{"code":"E_AUTH","message":"unknown or expired token"}"""),
        ) { server ->
            val failure = assertThrows(DeviceListException::class.java) {
                runBlocking { DeviceListClient(http = OkHttpClient()).list(server.gatewayUrl(), "token") }
            }

            assertEquals("E_AUTH", failure.code)
            assertEquals(401, failure.status)
        }
    }

    @Test
    fun `an unreachable server is E_SYNC and never throws a raw IOException`() {
        // Nothing listens on the port once the server is shut down.
        val server = MockWebServer().apply { start() }
        val url = server.gatewayUrl()
        server.shutdown()

        val failure = assertThrows(DeviceListException::class.java) {
            runBlocking { DeviceListClient(http = OkHttpClient()).list(url, "token") }
        }

        assertEquals("E_SYNC", failure.code)
    }

    @Test
    fun `a malformed list is refused instead of half-read`() {
        withServer(MockResponse().setResponseCode(200).setBody("""{"devices":[]}""")) { server ->
            val failure = assertThrows(DeviceListException::class.java) {
                runBlocking { DeviceListClient(http = OkHttpClient()).list(server.gatewayUrl(), "token") }
            }

            assertEquals("E_SCHEMA", failure.code)
        }
    }

    private fun withServer(response: MockResponse, block: (MockWebServer) -> Unit) {
        val server = MockWebServer()
        server.enqueue(response)
        server.start()
        try {
            block(server)
        } finally {
            server.shutdown()
        }
    }

    private fun MockWebServer.gatewayUrl(): String = "ws://$hostName:$port/v1/gateway"

    private fun okJson(devices: List<String>) =
        MockResponse().setResponseCode(200).setBody(devices.joinToString(prefix = "[", postfix = "]"))

    private companion object {
        val DEVICES = listOf(
            """{"id":"phone-1","memberId":"m-1","platform":"android","name":"Pixel",""" +
                """"lastSeenAt":"2026-11-30T09:00:00Z","revokedAt":null,"current":true}""",
            """{"id":"pc-1","memberId":"m-1","platform":"windows","name":"Studio",""" +
                """"lastSeenAt":null,"revokedAt":"2026-11-29T08:00:00Z","current":false}""",
        )
    }
}
