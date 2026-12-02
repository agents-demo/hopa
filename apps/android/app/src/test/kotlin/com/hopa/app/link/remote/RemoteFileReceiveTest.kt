package com.hopa.app.link.remote

import com.hopa.backend.board.client.HttpAnswer
import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.files.client.FileHttp
import com.hopa.backend.files.client.HttpBytes
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.link.FileFields
import com.hopa.backend.link.ProcessedTaskLog
import com.hopa.backend.link.TaskDraft
import com.hopa.backend.wire.BackendEnvelope
import com.hopa.contracts.turn.TurnResult
import com.hopa.runtime.RunGate
import com.hopa.stores.AppSettings
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The phone receives a file handoff: download the ciphertext, open it under the
 * household key, verify the sender's sha256, then write it to app storage under
 * a generated name. A tampered or mismatched file is refused with `E_FILE_HASH`
 * and never reaches disk; a phone without a key answers `E_SCHEMA` and never
 * downloads. The receive runs through the runner, so the reply is the real
 * `task.result`/`task.error` the gateway relays.
 */
class RemoteFileReceiveTest {
    private val contentKey = ByteArray(32) { (it + 1).toByte() }
    private val plaintext = "the plaintext of the report".toByteArray(Charsets.UTF_8)

    @Test
    fun `a delivered file is downloaded, verified and saved`() = runBlocking {
        val dir = tempDir()
        val fixture = Fixture(
            files = FakeFileHttp { path ->
                assertEquals("/v1/files/f-1", path)
                HttpBytes(200, PayloadCipher.seal(contentKey, plaintext))
            },
            directory = { dir },
        )

        fixture.runner.handle(fileDelivery("t-file"))

        assertEquals(listOf("task.ack", "task.result"), fixture.link.frames.map { it.type })
        assertEquals("Saved the file.", fixture.link.frames[1].body["summary"]?.jsonPrimitive?.contentOrNull)
        // The plaintext landed on disk under a generated name, never the sender's.
        val saved = dir.listFiles()!!.single()
        assertArrayEquals(plaintext, saved.readBytes())
        assertFalse(saved.name.contains("report.txt"))
        // The offer saw the saved file and the sender's name for display only.
        assertEquals(1, fixture.offered.size)
        assertArrayEquals(plaintext, fixture.offered.single().first.readBytes())
        assertEquals("report.txt", fixture.offered.single().second)
    }

    @Test
    fun `a tampered ciphertext is refused and nothing is written`() = runBlocking {
        val dir = tempDir()
        val sealed = PayloadCipher.seal(contentKey, plaintext)
        sealed[sealed.size - 1] = (sealed[sealed.size - 1] + 1).toByte()
        val fixture = Fixture(
            files = FakeFileHttp { HttpBytes(200, sealed) },
            directory = { dir },
        )

        fixture.runner.handle(fileDelivery("t-tampered"))

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        assertEquals("E_FILE_HASH", fixture.link.frames[1].body["code"]?.jsonPrimitive?.contentOrNull)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        assertTrue(fixture.offered.isEmpty())
    }

    @Test
    fun `a hash mismatch is refused and nothing is written`() = runBlocking {
        val dir = tempDir()
        val other = "different bytes".toByteArray(Charsets.UTF_8)
        val fixture = Fixture(
            files = FakeFileHttp { HttpBytes(200, PayloadCipher.seal(contentKey, other)) },
            directory = { dir },
        )

        fixture.runner.handle(fileDelivery("t-mismatch"))

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        assertEquals("E_FILE_HASH", fixture.link.frames[1].body["code"]?.jsonPrimitive?.contentOrNull)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        assertTrue(fixture.offered.isEmpty())
    }

    @Test
    fun `a transient 5xx download is a retryable E_DEVICE refusal`() = runBlocking {
        val dir = tempDir()
        val fixture = Fixture(
            files = FakeFileHttp { HttpBytes(503, byteArrayOf()) },
            directory = { dir },
        )

        fixture.runner.handle(fileDelivery("t-503"))

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        val body = fixture.link.frames[1].body
        assertEquals("E_DEVICE", body["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals(true, body["retryable"]?.jsonPrimitive?.booleanOrNull)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        assertTrue(fixture.offered.isEmpty())
    }

    @Test
    fun `a 404 download is a non-retryable E_DEVICE refusal`() = runBlocking {
        val dir = tempDir()
        val fixture = Fixture(
            files = FakeFileHttp { HttpBytes(404, byteArrayOf()) },
            directory = { dir },
        )

        fixture.runner.handle(fileDelivery("t-404"))

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        val body = fixture.link.frames[1].body
        assertEquals("E_DEVICE", body["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals(false, body["retryable"]?.jsonPrimitive?.booleanOrNull)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        assertTrue(fixture.offered.isEmpty())
    }

    @Test
    fun `a phone without a content key answers E_SCHEMA and never downloads`() = runBlocking {
        val dir = tempDir()
        val files = FakeFileHttp { HttpBytes(200, PayloadCipher.seal(contentKey, plaintext)) }
        val fixture = Fixture(files = files, directory = { dir }, contentKey = null)

        fixture.runner.handle(fileDelivery("t-nokey"))

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        assertEquals("E_SCHEMA", fixture.link.frames[1].body["code"]?.jsonPrimitive?.contentOrNull)
        assertTrue(files.gets.isEmpty(), "a phone without a key must not download")
    }

    private fun fileDelivery(id: String): BackendEnvelope =
        TaskDraft.create(
            contentKey,
            toDeviceId = "d1",
            fromDeviceId = "pc-1",
            goal = "send this report to the phone",
            file = FileFields(
                fileId = "f-1",
                name = "report.txt",
                size = plaintext.size.toLong(),
                sha256 = sha256Hex(plaintext),
            ),
        ).copy(task = id)

    private fun tempDir(): File = Files.createTempDirectory("hopa-received").toFile()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class Fixture(
        files: FileHttp,
        directory: () -> File,
        contentKey: ByteArray? = ByteArray(32) { (it + 1).toByte() },
    ) {
        val link = RecordingLink()
        private var stored: Map<String, Long> = emptyMap()
        val log = ProcessedTaskLog(
            load = { stored },
            save = { stored = it },
        )
        val runGate = RunGate()
        val offered = mutableListOf<Pair<File, String>>()

        private val receiver = RemoteFileReceiver(
            files = files,
            contentKey = { contentKey },
            directory = directory,
            offer = { file, name -> offered += file to name },
        )

        val runner = RemoteTaskRunner(
            deviceId = { "d1" },
            link = { link },
            processed = log,
            settings = { AppSettings(screenPath = "auto", accessibilityAllowed = true) },
            contentKey = { contentKey },
            surfaces = { com.hopa.observation.source.ScreenSourceDevice(
                sources = emptyList(),
                fallback = com.hopa.capabilities.device.UnavailableDevicePort(),
            ) },
            screen = {
                RemoteScreenState(
                    screenOn = true,
                    keyguardLocked = false,
                    accessibilityOn = true,
                    accessibilityBound = true,
                )
            },
            runGate = runGate,
            foreground = { true },
            startService = {},
            stopService = {},
            postApproval = {},
            releaseSurface = {},
            run = { TurnResult("Done.") },
            receiveFile = { file -> receiver.receive(file) },
        )
    }

    private class RecordingLink : BackendLink {
        val frames = mutableListOf<BackendEnvelope>()
        override val state = MutableStateFlow<BackendState>(BackendState.Disconnected)
        override var onTask: (suspend (BackendEnvelope) -> Unit)? = null
        override var onApproval: (suspend (BackendEnvelope) -> Unit)? = null

        override fun start(scope: CoroutineScope) = Unit
        override suspend fun stop() = Unit
        override suspend fun send(frame: BackendEnvelope) {
            frames += frame
        }

        override suspend fun ack(task: BackendEnvelope) {
            frames += task.copy(id = "ack-${task.task}", type = "task.ack")
        }

        override suspend fun ping() = Unit
    }

    private class FakeFileHttp(
        private val onGet: suspend (path: String) -> HttpBytes,
    ) : FileHttp {
        val gets = mutableListOf<String>()

        override suspend fun getBytes(path: String): HttpBytes {
            gets += path
            return onGet(path)
        }

        override suspend fun postBytes(path: String, bytes: ByteArray): HttpAnswer =
            HttpAnswer(200, """{"id":"f-1"}""")
    }
}
