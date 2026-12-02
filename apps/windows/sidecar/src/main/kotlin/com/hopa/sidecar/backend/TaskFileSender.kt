package com.hopa.sidecar.backend

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.files.client.FileHttp
import com.hopa.backend.link.FileFields
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Reads one local file, seals it under the household content key and uploads
 * the ciphertext through [FileHttp], returning the four fields a `task.create`
 * handoff carries inside its sealed body. The name, hash and bytes are never
 * logged — only the caller composes the frame that ships them, and [code] and
 * status are the only refusal details that travel back.
 */
internal class TaskFileSender(private val files: FileHttp) {

    /**
     * [path] must name an existing, non-empty file. A refusal (401/413/other)
     * answers the server's code, an unreachable server is `E_SYNC`, a file that
     * cannot be read is `E_DEVICE`, and an empty file is `E_SCHEMA`. There is no
     * plaintext fallback: the bytes that reach [files] are always ciphertext.
     */
    suspend fun prepare(contentKey: ByteArray, path: String): FileFields {
        val plaintext = read(path)
        val sealed = PayloadCipher.seal(contentKey, plaintext)
        val answer = try {
            files.postBytes("/v1/files", sealed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: IOException) {
            throw TaskSendException("E_SYNC", "the upload could not be sent")
        }
        if (answer.status !in 200..299) {
            throw TaskSendException(codeOf(answer.status, answer.body), "the upload was refused")
        }
        val fileId = fileIdOf(answer.body) ?: throw TaskSendException("E_SCHEMA", "the upload answer has no id")
        return FileFields(
            fileId = fileId,
            name = fileNameOf(path),
            size = plaintext.size.toLong(),
            sha256 = sha256Hex(plaintext),
        )
    }

    /** The file's bytes, or a named error; an empty file is refused before any sealing. */
    private fun read(path: String): ByteArray {
        val bytes = try {
            Files.readAllBytes(Path.of(path))
        } catch (failed: Exception) {
            // InvalidPathException (a malformed path) or IOException (an
            // unreadable file): both mean the file cannot be used.
            throw TaskSendException("E_DEVICE", "the file could not be read")
        }
        if (bytes.isEmpty()) throw TaskSendException("E_SCHEMA", "the file is empty")
        return bytes
    }

    /** The file's basename, never its full path, so the sealed body carries only a name. */
    private fun fileNameOf(path: String): String =
        runCatching { Path.of(path).fileName?.toString() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: path.substringAfterLast('\\').substringAfterLast('/').ifBlank { "file" }

    /** The server's `code` when it sent one, else a status-derived stable code. */
    private fun codeOf(status: Int, body: String): String {
        val code = runCatching {
            Json.parseToJsonElement(body).jsonObject["code"]?.jsonPrimitive?.content
        }.getOrNull()
        return code?.takeIf { it.isNotBlank() } ?: when (status) {
            401 -> "E_AUTH"
            413 -> "E_SCHEMA"
            else -> "E_SYNC"
        }
    }

    /** The upload answer's `id`, or null when the body is not the expected shape. */
    private fun fileIdOf(body: String): String? = runCatching {
        Json.parseToJsonElement(body).jsonObject["id"]?.jsonPrimitive?.content
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
