package com.hopa.embed

import com.hopa.contracts.json.HopaJson
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DevIssuerProviderTest {
    @Test
    fun `posts the audience and parses the assertion from a trailing slash base url`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"assertion":"header.payload.signature"}"""))
        server.start()
        try {
            val provider = DevIssuerProvider(server.url("/").toString())
            assertEquals("header.payload.signature", provider.assertion())
            val request = server.takeRequest(1, TimeUnit.SECONDS)!!
            assertEquals("POST", request.method)
            assertEquals("/assertion", request.path)
            val body = HopaJson.element.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals(setOf("audience"), body.keys)
            assertEquals("hopa", (body["audience"] as JsonPrimitive).contentOrNull)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `works without a trailing slash on the base url`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"assertion":"a.b.c"}"""))
        server.start()
        try {
            val provider = DevIssuerProvider(server.url("/").toString().trimEnd('/'))
            assertEquals("a.b.c", provider.assertion())
            assertEquals("/assertion", server.takeRequest(1, TimeUnit.SECONDS)!!.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `non-2xx throws a safe message without echoing the body or assertion`() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(500)
                .setBody("""{"assertion":"raw-assertion-secret","error":"raw-error-secret"}"""),
        )
        server.start()
        try {
            val provider = DevIssuerProvider(server.url("/").toString())
            val error = assertThrows(IllegalStateException::class.java) { provider.assertion() }
            val message = error.message.orEmpty()
            assertTrue(message.isNotBlank())
            assertFalse(message.contains("raw-assertion-secret"))
            assertFalse(message.contains("raw-error-secret"))
            assertFalse(error.toString().contains("raw-assertion-secret"))
            assertFalse(error.toString().contains("raw-error-secret"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `malformed or blank assertions throw a safe message`() {
        val bodies = listOf(
            "not-json-raw-secret",
            """{"assertion":""}""",
            """{"assertion":"   "}""",
            """{"assertion":123}""",
            """{"other":"raw-error-secret"}""",
        )
        for (body in bodies) {
            val server = MockWebServer()
            server.enqueue(MockResponse().setResponseCode(200).setBody(body))
            server.start()
            try {
                val provider = DevIssuerProvider(server.url("/").toString())
                val error = assertThrows(IllegalStateException::class.java) { provider.assertion() }
                val message = error.message.orEmpty()
                assertTrue(message.isNotBlank())
                assertFalse(message.contains("raw-secret"))
                assertFalse(message.contains("raw-error-secret"))
            } finally {
                server.shutdown()
            }
        }
    }

    @Test
    fun `network failure throws a safe message`() {
        val server = MockWebServer()
        server.start()
        val baseUrl = server.url("/").toString()
        server.shutdown()
        val provider = DevIssuerProvider(baseUrl)
        val error = assertThrows(IllegalStateException::class.java) { provider.assertion() }
        assertTrue(error.message.orEmpty().isNotBlank())
        assertFalse(error.toString().contains("assertion"))
    }
}
