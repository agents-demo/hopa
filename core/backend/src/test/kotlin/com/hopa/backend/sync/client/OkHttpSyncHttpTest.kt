package com.hopa.backend.sync.client

import com.hopa.contracts.json.HopaJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

class OkHttpSyncHttpTest {
    @Test
    fun `push sends the path, bearer and sealed ops`() = runBlocking {
        val server = MockWebServer()
        try {
            val pushAnswer =
                """{"head":2,"accepted":[{"opId":"o-1","seq":1,"duplicate":false},""" +
                    """{"opId":"t-1","seq":2,"duplicate":true}]}"""
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody(pushAnswer),
            )
            val http = OkHttpSyncHttp(OkHttpClient())
            val ops = listOf(
                SealedOp("o-1", SyncKind.TURN_APPEND, "c-1", "m-1", "Y3Q=", 100),
                SealedOp("t-1", SyncKind.THREAD_UPSERT, "c-1", null, "Y3Q=", 101),
            )

            val answer = http.push("tok-1", server.url("/").toString(), ops)

            assertEquals(
                PushAnswer(2, listOf(PushAck("o-1", 1, false), PushAck("t-1", 2, true))),
                answer,
            )
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/v1/sync/ops", request.path)
            assertEquals("Bearer tok-1", request.getHeader("Authorization"))
            assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
            val body = HopaJson.element.parseToJsonElement(request.body.readUtf8()).jsonObject
            val sent = body.getValue("ops").jsonArray.map { it.jsonObject }
            assertEquals(listOf("o-1", "t-1"), sent.map { it.getValue("opId").jsonPrimitive.content })
            assertEquals("turn.append", sent[0].getValue("kind").jsonPrimitive.content)
            assertEquals("m-1", sent[0].getValue("turnId").jsonPrimitive.content)
            assertEquals("Y3Q=", sent[0].getValue("ct").jsonPrimitive.content)
            assertEquals(100L, sent[0].getValue("clientAt").jsonPrimitive.content.toLong())
            assertFalse(sent[1].containsKey("turnId"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a refused push becomes a sync http exception with the server code`() {
        val server = MockWebServer()
        try {
            server.enqueue(
                MockResponse().setResponseCode(409)
                    .setBody("""{"error":{"code":"E_CONFLICT","message":"already stored"}}"""),
            )
            server.enqueue(
                MockResponse().setResponseCode(400)
                    .setBody("""{"error":{"code":"E_SCHEMA","message":"threadId must not be blank"}}"""),
            )
            val http = OkHttpSyncHttp(OkHttpClient())
            val op = SealedOp("o-1", SyncKind.TURN_APPEND, "c-1", "m-1", "Y3Q=", 100)

            val conflict = assertThrows(SyncHttpException::class.java) {
                runBlocking { http.push("tok", server.url("/").toString(), listOf(op)) }
            }
            assertEquals("E_CONFLICT", conflict.code)
            assertEquals("already stored", conflict.message)
            assertEquals(409, conflict.status)

            val schema = assertThrows(SyncHttpException::class.java) {
                runBlocking { http.push("tok", server.url("/").toString(), listOf(op)) }
            }
            assertEquals("E_SCHEMA", schema.code)
            assertEquals(400, schema.status)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `pull parses the page and keeps an unknown kind as unknown`() = runBlocking {
        val server = MockWebServer()
        try {
            val ct = Base64.getEncoder().encodeToString(byteArrayOf(9, 8, 7))
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """{"ops":[""" +
                            """{"seq":41,"opId":"o-1","kind":"turn.append","threadId":"c-1","turnId":"m-1",""" +
                            """"fromDevice":"d-1","memberId":"m-1","clientAt":1733000000000,""" +
                            """"at":"2026-11-29T10:00:00Z","ct":"$ct"},""" +
                            """{"seq":42,"opId":"o-2","kind":"thread.rename","threadId":"c-1",""" +
                            """"fromDevice":"d-2","memberId":"m-1","clientAt":1733000000001,""" +
                            """"at":"2026-11-29T10:00:01Z","ct":"$ct"}],""" +
                            """"hasMore":false,"head":42}""",
                    ),
            )
            val http = OkHttpSyncHttp(OkHttpClient())

            val page = http.pull("tok-2", server.url("/").toString(), after = 40, limit = 2)

            assertEquals(42L, page.head)
            assertFalse(page.hasMore)
            assertEquals(2, page.ops.size)
            val op = page.ops[0]
            assertEquals(41L, op.seq)
            assertEquals("o-1", op.opId)
            assertEquals(SyncKind.TURN_APPEND, op.kind)
            assertEquals("c-1", op.threadId)
            assertEquals("m-1", op.turnId)
            assertEquals("d-1", op.fromDevice)
            assertEquals("m-1", op.memberId)
            assertEquals(1733000000000L, op.clientAt)
            assertEquals("2026-11-29T10:00:00Z", op.at)
            assertEquals(byteArrayOf(9, 8, 7).toList(), op.ciphertext.toList())
            assertNull(page.ops[1].kind)

            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/v1/sync/ops?after=40&limit=2", request.path)
            assertEquals("Bearer tok-2", request.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `an error body that is not json still reports the status`() = runBlocking {
        val server = MockWebServer()
        try {
            server.enqueue(MockResponse().setResponseCode(500).setBody("upstream is down"))
            val http = OkHttpSyncHttp(OkHttpClient())

            val failure = assertThrows(SyncHttpException::class.java) {
                runBlocking { http.pull("tok", server.url("/").toString(), after = 0, limit = 2) }
            }
            assertNull(failure.code)
            assertEquals(500, failure.status)
            assertTrue(failure.message.isNotBlank())
        } finally {
            server.shutdown()
        }
    }
}
