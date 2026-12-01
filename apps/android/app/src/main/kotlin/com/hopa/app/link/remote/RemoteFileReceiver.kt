package com.hopa.app.link.remote

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.files.client.FileHttp
import com.hopa.backend.link.FileFields
import com.hopa.contracts.error.ErrorCodes
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException

/**
 * The receiving half of a file handoff: download the ciphertext, open it under
 * the household content key, verify the sender's sha256, and only then write
 * the plaintext to app storage under a name we generate (never the sender's
 * name verbatim as a path).
 *
 * The bytes are verified in memory before anything reaches disk, so a tampered
 * or wrong file never touches storage. [offer] hands the saved file to the
 * Android surface (share sheet, with a notification fallback) and is injected,
 * so a JVM test can record it without Android.
 */
class RemoteFileReceiver(
    private val files: FileHttp,
    private val contentKey: suspend () -> ByteArray?,
    private val directory: () -> File,
    private val offer: suspend (File, String) -> Unit,
) {
    suspend fun receive(file: FileFields): RemoteFileOutcome {
        val key = contentKey() ?: return RemoteFileOutcome.Failed("E_SCHEMA", false, "the phone has no content key")
        if (!isPlausibleSha(file.sha256)) {
            return RemoteFileOutcome.Failed("E_SCHEMA", false, "the file handoff is malformed")
        }
        val answer = try {
            files.getBytes("/v1/files/${file.fileId}")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            return RemoteFileOutcome.Failed("E_DEVICE", true, "the file could not be downloaded")
        }
        if (answer.status !in 200..299) {
            // A transient 5xx is retryable so the A3 redelivery story re-offers
            // the file; a 404 (foreign or expired) is terminal and never retried.
            val retryable = answer.status in 500..599
            return RemoteFileOutcome.Failed("E_DEVICE", retryable, "the file is not available")
        }
        val plaintext = try {
            PayloadCipher.open(key, answer.bytes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            // AEADBadTagException, a wrong key or a malformed blob: the bytes
            // are not what was promised, so nothing is written.
            return RemoteFileOutcome.Failed(ErrorCodes.FILE_HASH, false, "the file failed verification")
        }
        if (!sha256Hex(plaintext).equals(file.sha256, ignoreCase = true)) {
            return RemoteFileOutcome.Failed(ErrorCodes.FILE_HASH, false, "the file failed verification")
        }
        val target = try {
            val dir = directory()
            if (!dir.exists() && !dir.mkdirs()) {
                return RemoteFileOutcome.Failed("E_DEVICE", true, "the file could not be saved")
            }
            File(dir, safeName(file.name))
        } catch (failed: Exception) {
            return RemoteFileOutcome.Failed("E_DEVICE", true, "the file could not be saved")
        }
        try {
            target.writeBytes(plaintext)
        } catch (failed: Exception) {
            return RemoteFileOutcome.Failed("E_DEVICE", true, "the file could not be saved")
        }
        val name = file.name.ifBlank { "file" }
        offer(target, name)
        return RemoteFileOutcome.Saved(target, name)
    }

    /**
     * A generated path, never the sender's name: a UUID stem plus a sanitized
     * extension, so a hostile name cannot steer the write anywhere.
     */
    private fun safeName(original: String): String {
        val ext = original.substringAfterLast('.', "")
            .filter { it.isLetterOrDigit() }
            .take(MAX_EXTENSION_CHARS)
        val stem = "received-" + UUID.randomUUID().toString()
        return if (ext.isNotEmpty()) "$stem.$ext" else stem
    }

    private fun isPlausibleSha(sha256: String): Boolean =
        sha256.length == SHA256_HEX_CHARS && sha256.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val SHA256_HEX_CHARS = 64
        const val MAX_EXTENSION_CHARS = 16
    }
}

/** What one file handoff came to: a saved file, or a named refusal. */
sealed interface RemoteFileOutcome {
    data class Saved(val file: File, val name: String) : RemoteFileOutcome

    data class Failed(val code: String, val retryable: Boolean, val message: String) : RemoteFileOutcome
}
