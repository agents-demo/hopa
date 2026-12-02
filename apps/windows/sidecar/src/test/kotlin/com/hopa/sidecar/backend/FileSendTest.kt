package com.hopa.sidecar.backend

import com.hopa.backend.board.client.HttpAnswer
import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.files.client.FileHttp
import com.hopa.backend.files.client.HttpBytes
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.wire.BackendEnvelope
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The PC sends a file as a sealed task: read the bytes, seal them under the
 * household content key, upload the ciphertext through [FileHttp], then compose
 * a `task.create` whose sealed body carries `{fileId, name, size, sha256}` next
 * to the goal. The fake records exactly what left the machine, so the test can
 * prove the upload is ciphertext and the wire form leaks no file name.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FileSendTest {
    private val contentKey = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun `a file is sealed, uploaded and reduced to the four fields`() = runTest {
        val file = tempFile()
        val bytes = Files.readAllBytes(file)
        val files = FakeFileHttp()
        val fields = TaskFileSender(files).prepare(contentKey, file.toString())

        // The upload is ciphertext, and it opens back to the original bytes.
        val (path, uploaded) = files.posted.single()
        assertEquals("/v1/files", path)
        assertArrayEquals(bytes, PayloadCipher.open(contentKey, uploaded))

        // The fields match the plaintext: id from the upload answer, basename,
        // plaintext size, and the file's real sha256.
        assertEquals("f-1", fields.fileId)
        assertEquals(file.fileName.toString(), fields.name)
        assertEquals(bytes.size.toLong(), fields.size)
        assertEquals(sha256Hex(bytes), fields.sha256)
    }

    @Test
    fun `the composed task create carries the four fields sealed and leaks no name`() = runTest {
        val file = tempFile()
        val bytes = Files.readAllBytes(file)
        val goal = "send this report to the phone"
        val files = FakeFileHttp()
        val fields = TaskFileSender(files).prepare(contentKey, file.toString())

        val link = FakeLink()
        val gateway = BackendGateway(
            link = link,
            contentKey = contentKey,
            run = { "never" },
            deviceId = { "pc-1" },
            phoneId = { "phone-1" },
        )
        gateway.attach()

        val sent = async { composeAndSend(gateway, session(), contentKey, "phone-1", goal, fields) }
        runCurrent()

        // The delivered frame is the task.create, and its sealed body carries the
        // goal and the four fields.
        val frame = link.sent.single()
        assertEquals("task.create", frame.type)
        val opened = openBody(frame)
        assertEquals(goal, opened["goal"]!!.jsonPrimitive.content)
        assertEquals("f-1", opened["fileId"]!!.jsonPrimitive.content)
        assertEquals(file.fileName.toString(), opened["name"]!!.jsonPrimitive.content)
        assertEquals(bytes.size.toLong(), opened["size"]!!.jsonPrimitive.long)
        assertEquals(sha256Hex(bytes), opened["sha256"]!!.jsonPrimitive.content)

        // The wire form is only the sealed blob: no file name, no goal in plaintext.
        val wire = frame.body.toString()
        assertFalse(wire.contains(file.fileName.toString()), "the file name must not appear on the wire")
        assertFalse(wire.contains(goal), "the goal must not appear on the wire")

        // The acceptance ack completes the send with the server's task id.
        link.onReply!!.invoke(serverAckFor("srv-1", frame.trace))
        assertEquals("srv-1", sent.await())
    }

    @Test
    fun `a refused upload answers the server's code`() = runTest {
        val file = tempFile()
        val files = FakeFileHttp { _, _ -> HttpAnswer(401, """{"code":"E_AUTH","message":"no"}""") }

        assertEquals("E_AUTH", sendFailure(files, file.toString())?.code)
    }

    @Test
    fun `an unreachable server is E_SYNC`() = runTest {
        val file = tempFile()
        val files = FakeFileHttp { _, _ -> throw java.io.IOException("offline") }

        assertEquals("E_SYNC", sendFailure(files, file.toString())?.code)
    }

    @Test
    fun `an empty file is refused before anything is sealed`() = runTest {
        val file = Files.createTempFile("hopa-empty", ".bin")
        val files = FakeFileHttp()

        assertEquals("E_SCHEMA", sendFailure(files, file.toString())?.code)
        assertTrue(files.posted.isEmpty(), "nothing may be uploaded for an empty file")
    }

    @Test
    fun `a missing file is E_DEVICE`() = runTest {
        val files = FakeFileHttp()

        assertEquals("E_DEVICE", sendFailure(files, "C:\\does-not-exist\\nope.bin")?.code)
        assertTrue(files.posted.isEmpty())
    }

    /** Runs [files] through [TaskFileSender.prepare] and returns the refusal, or null on success. */
    private suspend fun sendFailure(files: FakeFileHttp, path: String): TaskSendException? = try {
        TaskFileSender(files).prepare(contentKey, path)
        null
    } catch (failed: TaskSendException) {
        failed
    }

    private fun tempFile(): Path {
        val file = Files.createTempFile("hopa", "-secret-report.txt")
        Files.write(file, "the plaintext of the report".toByteArray(Charsets.UTF_8))
        return file
    }

    private fun session(): BackendSession = BackendSession(
        deviceId = "pc-1",
        householdId = "h1",
        accessToken = "tok-1",
        refreshToken = "ref-1",
        expiresAt = "2026-12-01T00:15:00Z",
        gatewayUrl = "wss://hopa.test/v1/gateway",
        contentKeyBase64 = Base64.getEncoder().encodeToString(contentKey),
        privateKeyBase64 = "cA==",
    )

    private fun openBody(frame: BackendEnvelope): JsonObject {
        val sealed = Base64.getUrlDecoder().decode(frame.body["sealed"]!!.jsonPrimitive.content)
        return Json.parseToJsonElement(String(PayloadCipher.open(contentKey, sealed), Charsets.UTF_8)).jsonObject
    }

    private fun serverAckFor(serverTask: String, trace: String?): BackendEnvelope = BackendEnvelope(
        id = "ack-$serverTask",
        type = "task.ack",
        ts = 1,
        trace = trace,
        to = "pc-1",
        body = buildJsonObject {
            put("task", serverTask)
            put("state", "delivered")
            put("duplicate", false)
        },
    )

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** [FileHttp] over a canned answer; every post is recorded for assertions. */
    private class FakeFileHttp(
        private val onPost: suspend (path: String, bytes: ByteArray) -> HttpAnswer =
            { _, _ -> HttpAnswer(200, """{"id":"f-1","expiresAt":1}""") },
    ) : FileHttp {
        val posted = mutableListOf<Pair<String, ByteArray>>()

        override suspend fun postBytes(path: String, bytes: ByteArray): HttpAnswer {
            posted += path to bytes
            return onPost(path, bytes)
        }

        override suspend fun getBytes(path: String): HttpBytes = HttpBytes(404, ByteArray(0))
    }

    private class FakeLink : BackendLink {
        private val _state = MutableStateFlow<BackendState>(BackendState.Disconnected)
        override val state: StateFlow<BackendState> = _state
        override var onTask: (suspend (BackendEnvelope) -> Unit)? = null
        override var onDiagnostic: (suspend (BackendEnvelope) -> Unit)? = null
        override var onApproval: (suspend (BackendEnvelope) -> Unit)? = null
        override var onReply: (suspend (BackendEnvelope) -> Unit)? = null
        override var onBoard: (suspend (BackendEnvelope) -> Unit)? = null
        val sent = mutableListOf<BackendEnvelope>()

        override fun start(scope: CoroutineScope) = Unit

        override suspend fun stop() = Unit

        override suspend fun send(frame: BackendEnvelope) {
            sent += frame
        }

        override suspend fun ack(task: BackendEnvelope) = Unit

        override suspend fun ping() = Unit
    }
}
