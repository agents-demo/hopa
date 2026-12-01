package com.hopa.backend.files.client

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * [OkHttpFileHttp] against a loopback server: an upload carries the bearer, the
 * octet-stream type and the bytes, a download returns the stored bytes, a 404 is
 * an empty answer, a refusal is a status answer, and an unreachable server throws.
 */
class FileHttpTest {
    @Test
    fun `an upload posts the bytes with the bearer and the octet-stream type`() {
        val accepted = MockResponse().setResponseCode(200).setBody("""{"id":"f-1","expiresAt":1}""")
        withServer(accepted) { server ->
            val answer = runBlocking { client(server).postBytes("/v1/files", byteArrayOf(1, 2, 3)) }

            assertEquals(200, answer.status)
            assertEquals("""{"id":"f-1","expiresAt":1}""", answer.body)

            val request = server.takeRequest()
            assertEquals("/v1/files", request.path)
            assertEquals("Bearer tok-1", request.getHeader("Authorization"))
            assertEquals("application/octet-stream", request.getHeader("Content-Type"))
            assertArrayEquals(byteArrayOf(1, 2, 3), request.body.readByteArray())
        }
    }

    @Test
    fun `a download returns the stored bytes`() {
        val payload = byteArrayOf(9, 8, 7, 6)
        withServer(MockResponse().setResponseCode(200).setBody(Buffer().write(payload))) { server ->
            val answer = runBlocking { client(server).getBytes("/v1/files/f-1") }

            assertEquals(200, answer.status)
            assertArrayEquals(payload, answer.bytes)
        }
    }

    @Test
    fun `a 404 download is an empty answer, not a throw`() {
        withServer(MockResponse().setResponseCode(404)) { server ->
            val answer = runBlocking { client(server).getBytes("/v1/files/missing") }

            assertEquals(404, answer.status)
            assertEquals(0, answer.bytes.size)
        }
    }

    @Test
    fun `a 401 upload is a status answer, not a throw`() {
        withServer(MockResponse().setResponseCode(401).setBody("""{"code":"E_AUTH","message":"no"}""")) { server ->
            val answer = runBlocking { client(server).postBytes("/v1/files", byteArrayOf(1)) }

            assertEquals(401, answer.status)
            assertEquals("""{"code":"E_AUTH","message":"no"}""", answer.body)
        }
    }

    @Test
    fun `an unreachable server throws`() {
        val server = MockWebServer().apply { start() }
        val url = server.url("/").toString()
        server.shutdown()
        val http = OkHttpFileHttp(url, token = { "tok-1" })

        assertThrows(IOException::class.java) { runBlocking { http.getBytes("/v1/files/f-1") } }
        assertThrows(IOException::class.java) { runBlocking { http.postBytes("/v1/files", byteArrayOf(1)) } }
    }

    private fun client(server: MockWebServer): OkHttpFileHttp =
        OkHttpFileHttp(server.url("/").toString(), token = { "tok-1" })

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
}
