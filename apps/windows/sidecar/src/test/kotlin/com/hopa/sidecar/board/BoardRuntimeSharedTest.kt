package com.hopa.sidecar.board

import com.hopa.backend.board.client.BoardCipher
import com.hopa.backend.board.client.BoardHttp
import com.hopa.backend.board.client.BoardLink
import com.hopa.backend.board.client.HttpAnswer
import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.pairing.X25519Keys
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The board's shared-group resolution (ADR-0034 §3.12): pick a `kind='shared'`
 * group, open this device's V12.2 wrap (whose wrapper is unknown), and use the
 * session content key only when the fetch itself failed.
 */
class BoardRuntimeSharedTest {
    private class FakeHttp(private val answers: Map<String, HttpAnswer>) : BoardHttp {
        val calls = mutableListOf<String>()

        override suspend fun get(path: String): HttpAnswer {
            calls += path
            return answers.entries.firstOrNull { path.startsWith(it.key) }?.value ?: HttpAnswer(500, "")
        }

        override suspend fun post(path: String, json: String): HttpAnswer = HttpAnswer(500, "")

        override suspend fun put(path: String, json: String): HttpAnswer = HttpAnswer(500, "")
    }

    private class Capture : BoardOut {
        val logs = mutableListOf<String>()
        val frames = mutableListOf<JsonObject>()

        override fun send(frame: JsonObject) {
            frames += frame
        }

        override fun log(text: String) {
            logs += text
        }
    }

    private val personal = "11111111-1111-4111-8111-111111111111"
    private val shared = "22222222-2222-4222-8222-222222222222"
    private val devicePrivate = X25519Keys.generatePrivateKey()
    private val devicePublic = X25519Keys.publicKeyBytes(devicePrivate)
    private val phonePrivate = X25519Keys.generatePrivateKey()
    private val phonePublic = X25519Keys.publicKeyBytes(phonePrivate)

    private fun groups(withShared: Boolean = true): HttpAnswer {
        val sharedRow = if (withShared) {
            """,{"id":"$shared","kind":"shared","type":"family","name":"Home","memberCount":3,"permissions":[]}"""
        } else {
            ""
        }
        return HttpAnswer(
            200,
            """{"groups":[{"id":"$personal","kind":"personal","type":null,"name":"Me",""" +
                """"memberCount":1,"permissions":[]}$sharedRow]}""",
        )
    }

    private fun held(wrapped: ByteArray, wrapperPublicKey: ByteArray?): HttpAnswer = HttpAnswer(
        200,
        """{"scope":"shared","keyEpoch":0,"wrappedKey":"${
            Base64.getUrlEncoder().withoutPadding().encodeToString(wrapped)
        }","wrapperDeviceId":null,"wrapperPublicKey":${
            wrapperPublicKey?.let { "\"${Base64.getUrlEncoder().withoutPadding().encodeToString(it)}\"" } ?: "null"
        }}""",
    )

    private fun runtime(dir: Path, out: Capture) = BoardRuntime(
        dataDir = dir,
        out = out,
        frames = object : BoardFrames {
            override fun changed(seqs: Map<String, Long>, updateRequired: Boolean) = JsonObject(emptyMap())

            override fun dropped(opId: String, code: String) = JsonObject(emptyMap())

            override fun alertShow(alert: BoardAlert) = JsonObject(emptyMap())

            override fun alertCancel(key: String) = JsonObject(emptyMap())

            override fun secretPut(scope: String, deviceId: String, epoch: Int, keyB64: String) =
                JsonObject(emptyMap())
        },
    )

    @Test
    fun `a shared group is picked and the migrated wrap opens from a trusted key`() {
        val dir = Files.createTempDirectory("board-shared")
        val out = Capture()
        val groupKey = KeyWrap.generateContentKey()
        val wrapped = KeyWrap.wrapForDevice(groupKey, devicePublic, phonePrivate)
        BoardTrust(dir.resolve(BoardTrust.FILE)).add(TrustedKey.of("phone", phonePublic, TrustedKey.ADMISSION))
        val http = FakeHttp(
            mapOf(
                "/v1/groups" to groups(),
                "/v1/scope-keys/shared?group=$shared" to held(wrapped, wrapperPublicKey = null),
            ),
        )
        val answer = runBlocking {
            runtime(dir, out).resolveShared(
                link = BoardLink(http, send = {}),
                devicePrivateKey = devicePrivate,
            )
        }
        assertEquals(shared, answer!!.groupId, "never the personal group")
        assertEquals(0, answer.epoch)
        assertArrayEquals(groupKey, answer.key)
        // A pre-V12 op sealed under that group id still opens with the resolved key.
        val place = BoardCipher.Place(shared, "shared", "legacy-op", 0)
        val oldCt = BoardCipher.seal(groupKey, place, "buy milk".toByteArray())
        assertEquals("buy milk", BoardCipher.open(answer.key, place, oldCt).toString(Charsets.UTF_8))
        assertTrue(
            http.calls.contains("/v1/scope-keys/shared?group=$shared"),
            http.calls.joinToString(),
        )
        assertTrue(out.logs.none { it.contains("session content key") }, out.logs.joinToString())
    }

    @Test
    fun `the server-supplied wrapper key opens a wrap without a trust file`() {
        val dir = Files.createTempDirectory("board-shared")
        val groupKey = KeyWrap.generateContentKey()
        val wrapped = KeyWrap.wrapForDevice(groupKey, devicePublic, phonePrivate)
        val http = FakeHttp(
            mapOf(
                "/v1/groups" to groups(),
                "/v1/scope-keys/shared?group=$shared" to held(wrapped, wrapperPublicKey = phonePublic),
            ),
        )
        val answer = runBlocking {
            runtime(dir, Capture()).resolveShared(
                link = BoardLink(http, send = {}),
                devicePrivateKey = devicePrivate,
            )
        }
        assertArrayEquals(groupKey, answer!!.key)
    }

    @Test
    fun `no shared group starts no board`() {
        val dir = Files.createTempDirectory("board-shared")
        val http = FakeHttp(mapOf("/v1/groups" to groups(withShared = false)))
        val answer = runBlocking {
            runtime(dir, Capture()).resolveShared(
                link = BoardLink(http, send = {}),
                devicePrivateKey = devicePrivate,
            )
        }
        assertNull(answer, "the personal group is never the board")
    }

    @Test
    fun `a failed group fetch starts no board and never uses the session key`() {
        val dir = Files.createTempDirectory("board-shared")
        val out = Capture()
        val http = FakeHttp(emptyMap())
        val answer = runBlocking {
            runtime(dir, out).resolveShared(
                link = BoardLink(http, send = {}),
                devicePrivateKey = devicePrivate,
            )
        }
        assertNull(answer, "a failed fetch must not fall back to the token's group or key")
        assertTrue(out.logs.any { it.contains("groups unavailable") }, out.logs.joinToString())
    }

    @Test
    fun `a refused scope key starts no board`() {
        val dir = Files.createTempDirectory("board-shared")
        val out = Capture()
        val http = FakeHttp(mapOf("/v1/groups" to groups()))
        val answer = runBlocking {
            runtime(dir, out).resolveShared(
                link = BoardLink(http, send = {}),
                devicePrivateKey = devicePrivate,
            )
        }
        assertNull(answer)
        assertTrue(out.logs.any { it.contains("shared scope key refused") }, out.logs.joinToString())
    }
}
