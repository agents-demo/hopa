package com.hopa.backend.board.client

import com.hopa.backend.wire.BackendEnvelope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

class BoardLinkTest {
    private class FakeHttp(val answers: MutableMap<String, HttpAnswer>) : BoardHttp {
        val calls = mutableListOf<String>()

        override suspend fun get(path: String): HttpAnswer = answer("GET $path")

        override suspend fun post(path: String, json: String): HttpAnswer = answer("POST $path $json")

        override suspend fun put(path: String, json: String): HttpAnswer = answer("PUT $path $json")

        private fun answer(call: String): HttpAnswer {
            calls += call
            return answers.entries.firstOrNull { call.startsWith(it.key) }?.value ?: HttpAnswer(500, "")
        }
    }

    private fun page(hasMore: Boolean, vararg ops: String) =
        HttpAnswer(200, """{"scope":"shared","hasMore":$hasMore,"ops":[${ops.joinToString(",")}]}""")

    private fun frame(type: String, body: kotlinx.serialization.json.JsonObject) =
        BackendEnvelope(id = "srv-$type", type = type, ts = 1, body = body)

    @Test
    fun `an append sends a board op and returns the ack`() = runBlocking {
        val sent = mutableListOf<BackendEnvelope>()
        lateinit var link: BoardLink
        link = BoardLink(FakeHttp(mutableMapOf()), send = { sent += it }, clock = { 5 })
        val result = async { link.append("private", "op-1", 1, byteArrayOf(1, 2, 3)) }
        while (sent.isEmpty()) yield()
        assertEquals("board.op", sent.single().type)
        assertEquals("op-1", sent.single().id)
        assertNull(sent.single().groupId)
        assertEquals(1, sent.single().body.getValue("keyEpoch").jsonPrimitive.int)
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            Base64.getDecoder().decode(sent.single().body.getValue("ct").jsonPrimitive.content),
        )
        link.receive(
            frame(
                "board.op.ack",
                buildJsonObject {
                    put("scope", "private")
                    put("seq", 42)
                    put("duplicate", false)
                },
            ),
        )
        assertEquals(AppendResult.Acked("private", 42, duplicate = false), result.await())
    }

    @Test
    fun `a board op names the shared group it belongs to`() = runBlocking {
        val sent = mutableListOf<BackendEnvelope>()
        val link = BoardLink(FakeHttp(mutableMapOf()), send = { sent += it }, groupId = "g-1")
        val result = async { link.append("shared", "op-1", 0, byteArrayOf(1)) }
        while (sent.isEmpty()) yield()
        assertEquals("g-1", sent.single().groupId)
        link.receive(
            frame(
                "board.op.ack",
                buildJsonObject {
                    put("scope", "shared")
                    put("seq", 1)
                    put("duplicate", false)
                },
            ),
        )
        assertEquals(AppendResult.Acked("shared", 1, duplicate = false), result.await())
    }

    @Test
    fun `an error frame answers the op in flight`() = runBlocking {
        val sent = mutableListOf<BackendEnvelope>()
        val link = BoardLink(FakeHttp(mutableMapOf()), send = { sent += it })
        val result = async { link.append("private", "op-1", 1, byteArrayOf(1)) }
        while (sent.isEmpty()) yield()
        link.receive(
            frame(
                "error",
                buildJsonObject {
                    put("code", "E_SCOPE")
                    put("retryable", false)
                },
            ),
        )
        assertEquals(AppendResult.Refused("E_SCOPE", retryable = false), result.await())
    }

    @Test
    fun `board changed is passed on`() = runBlocking {
        val changes = mutableListOf<Pair<String, Long>>()
        val link = BoardLink(FakeHttp(mutableMapOf()), send = {})
        link.onChanged = { scope, seq -> changes += scope to seq }
        link.receive(
            frame(
                "board.changed",
                buildJsonObject {
                    put("scope", "shared")
                    put("seq", 7)
                },
            ),
        )
        assertEquals(listOf("shared" to 7L), changes)
    }

    @Test
    fun `pull follows pages and reads every field`() = runBlocking {
        val ct = Base64.getEncoder().encodeToString(byteArrayOf(9, 9))
        fun op(seq: Int) =
            """{"seq":$seq,"opId":"op-$seq","fromDevice":"d1","memberId":"m1","actorPermissions":["board.private"],""" +
                """"at":"2026-11-11T12:00:00.000Z","keyEpoch":0,"ct":"$ct"}"""
        val http = FakeHttp(
            mutableMapOf(
                "GET /v1/board/ops?scope=shared&after=0&" to page(true, op(1), op(3)),
                "GET /v1/board/ops?scope=shared&after=3&" to page(false, op(5)),
            ),
        )
        val ops = BoardLink(http, send = {}).pullAll("shared", 0)
        assertEquals(listOf(1L, 3L, 5L), ops.map { it.seq })
        assertEquals("m1", ops.first().memberId)
        assertEquals(listOf("board.private"), ops.first().actorPermissions)
        assertArrayEquals(byteArrayOf(9, 9), ops.first().ct)
    }

    @Test
    fun `board reads name the resolved shared group`() = runBlocking {
        val http = FakeHttp(
            mutableMapOf(
                "GET /v1/board/ops?scope=shared&after=0&" to page(false),
                "GET /v1/board/head?group=g-1" to HttpAnswer(200, """{"heads":{"shared":3}}"""),
                "PUT /v1/board/cursor?group=g-1" to HttpAnswer(204, ""),
            ),
        )
        val link = BoardLink(http, send = {}, groupId = "g-1")

        link.pullAll("shared", 0)
        assertEquals(mapOf("shared" to 3L), link.head())
        link.putCursor("shared", 3)

        assertTrue(
            http.calls.any {
                it.startsWith("GET /v1/board/ops?scope=shared&after=0&limit=500&group=g-1")
            },
            http.calls.joinToString(),
        )
        assertTrue(http.calls.contains("GET /v1/board/head?group=g-1"), http.calls.joinToString())
        assertTrue(http.calls.any { it.startsWith("PUT /v1/board/cursor?group=g-1") }, http.calls.joinToString())
    }

    @Test
    fun `groups list the shared group and a shared scope key names it`() = runBlocking {
        val wrapped = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(60) { 2 })
        val http = FakeHttp(
            mutableMapOf(
                "GET /v1/groups" to HttpAnswer(
                    200,
                    """{"groups":[{"id":"g-personal","kind":"personal","type":null,"name":"Me",""" +
                        """"memberCount":1,"permissions":[]},{"id":"g-shared","kind":"shared",""" +
                        """"type":"family","name":"Home","memberCount":3,"permissions":[]}]}""",
                ),
                "GET /v1/scope-keys/shared?group=g-shared" to HttpAnswer(
                    200,
                    """{"scope":"shared","keyEpoch":0,"wrappedKey":"$wrapped",""" +
                        """"wrapperDeviceId":null,"wrapperPublicKey":null}""",
                ),
                "POST /v1/scope-keys/shared?group=g-shared" to HttpAnswer(201, ""),
            ),
        )
        val link = BoardLink(http, send = {})
        assertEquals(listOf("g-personal", "g-shared"), link.groups().map { it.id })
        assertEquals("family", link.groups().single { it.kind == "shared" }.type)
        val held = link.scopeKey("shared", "g-shared") as ScopeKeyAnswer.Held
        assertEquals(0, held.keyEpoch)
        link.putScopeKey("shared", "dev-2", ByteArray(60), 0, group = "g-shared")
        assertTrue(http.calls.contains("GET /v1/scope-keys/shared?group=g-shared"))
        assertTrue(http.calls.any { it.startsWith("POST /v1/scope-keys/shared?group=g-shared") })
    }

    @Test
    fun `scope key answers`() = runBlocking {
        val wrapped = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(60) { 1 })
        val held = BoardLink(
            FakeHttp(
                mutableMapOf(
                    "GET /v1/scope-keys/private" to HttpAnswer(
                        200,
                        """{"scope":"private","keyEpoch":2,"wrappedKey":"$wrapped",""" +
                            """"wrapperDeviceId":null,"wrapperPublicKey":null}""",
                    ),
                ),
            ),
            send = {},
        ).scopeKey("private")
        assertEquals(2, (held as ScopeKeyAnswer.Held).keyEpoch)
        val missing = BoardLink(
            FakeHttp(
                mutableMapOf(
                    "GET /v1/scope-keys/private" to HttpAnswer(
                        404,
                        """{"code":"E_TENANT","message":"no wrap","currentEpoch":null,""" +
                            """"bootstrapEpoch":2,"lostEpoch":1}""",
                    ),
                ),
            ),
            send = {},
        ).scopeKey("private")
        assertEquals(ScopeKeyAnswer.Missing(currentEpoch = null, bootstrapEpoch = 2, lostEpoch = 1), missing)
    }

    @Test
    fun `cursor and wrap requests carry their bodies`() = runBlocking {
        val http =
            FakeHttp(
                mutableMapOf(
                    "PUT /v1/board/cursor" to HttpAnswer(204, ""),
                    "POST /v1/scope-keys/private" to HttpAnswer(201, ""),
                ),
            )
        val link = BoardLink(http, send = {})
        link.putCursor("shared", 12)
        link.putScopeKey("private", "dad-laptop", ByteArray(60), 1)
        assertTrue(http.calls[0].contains(""""scope":"shared","seq":12"""))
        assertTrue(http.calls[1].contains(""""deviceId":"dad-laptop""""))
    }

    @Test
    fun `members carry the shared member id and each member's devices`() = runBlocking {
        val http = FakeHttp(
            mutableMapOf(
                "GET /v1/groups/g-1/members" to HttpAnswer(
                    200,
                    """{"selfMemberId":"m1","members":[{"id":"m1","displayName":"A","grants":""" +
                        """[{"permission":"board.private"},{"permission":"group.manage"},""" +
                        """{"permission":"approve.for","subjectMemberId":"m2"}],""" +
                        """"hasAccount":true,"pendingKey":false,"devices":[""" +
                        """{"id":"d1","memberId":"m1","publicKey":"abc123","name":"P"}]},""" +
                        """{"id":"m2","displayName":"B","grants":[],""" +
                        """"hasAccount":true,"pendingKey":true,"devices":[""" +
                        """{"id":"d2","memberId":"m2","publicKey":"def456"}]}]}""",
                ),
                "GET /v1/devices" to HttpAnswer(
                    200,
                    """[{"id":"d1","memberId":"m1","platform":"android","name":"P","current":true,""" +
                        """"publicKey":"abc123"},""" +
                        """{"id":"d2","memberId":"m2","platform":"windows","name":"Q",""" +
                        """"revokedAt":"2026-11-29T10:00:00Z","current":false}]""",
                ),
            ),
        )
        val link = BoardLink(http, send = {}, groupId = "g-1")
        val roster = link.members()
        assertEquals("m1", roster.selfMemberId)
        assertEquals(listOf(true, false), roster.members.map { it.holdsPrivate })
        assertEquals(listOf(false, true), roster.members.map { it.pendingKey })
        assertEquals("m2", roster.members.first().grants.last().subjectMemberId)
        assertEquals(
            listOf(
                MemberDevice("d1", "m1", publicKey = "abc123", name = "P"),
                MemberDevice("d2", "m2", publicKey = "def456"),
            ),
            roster.members.flatMap { it.devices },
        )
        assertTrue(http.calls.contains("GET /v1/groups/g-1/members"))
        assertEquals(
            listOf(
                GroupDevice("d1", "m1", revoked = false, current = true, publicKey = "abc123"),
                GroupDevice("d2", "m2", revoked = true, current = false),
            ),
            link.devices(),
        )
    }
}
