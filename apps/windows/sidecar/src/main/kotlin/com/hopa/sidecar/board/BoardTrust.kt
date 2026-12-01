package com.hopa.sidecar.board

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One device public key this PC verified itself (D16): the phone that admitted it, or a key whose
 * fingerprint the person compared on both screens. [deviceId] is null when only the key is known
 * (admission returns the vouching phone's key, not its id): such a key can be trusted as a wrapper,
 * but the PC cannot address a wrap to it.
 */
@Serializable
data class TrustedKey(
    val deviceId: String?,
    val publicKeyB64: String,
    /** `admission` or `compared`. */
    val how: String,
) {
    val publicKey: ByteArray get() = Base64.getDecoder().decode(publicKeyB64)

    companion object {
        const val ADMISSION = "admission"
        const val COMPARED = "compared"

        fun of(deviceId: String?, publicKey: ByteArray, how: String) =
            TrustedKey(deviceId, Base64.getEncoder().encodeToString(publicKey), how)
    }
}

/**
 * `board-trust.json`: the verified keys. Public keys only, nothing secret; it matters for
 * integrity (whose key the PC trusts), so it is written whole and moved into place.
 */
class BoardTrust(private val file: Path) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    @Synchronized
    fun all(): List<TrustedKey> {
        if (!Files.exists(file)) return emptyList()
        return runCatching { json.decodeFromString(ListSerializer(TrustedKey.serializer()), Files.readString(file)) }
            .getOrDefault(emptyList())
    }

    /** Adds [key], or fills in the device id of a key already trusted without one. */
    @Synchronized
    fun add(key: TrustedKey) {
        val current = all()
        val same = current.firstOrNull { it.publicKeyB64 == key.publicKeyB64 }
        val next = when {
            same == null -> current + key
            same.deviceId == null && key.deviceId != null -> current.map { if (it === same) it.copy(deviceId = key.deviceId) else it }
            else -> return
        }
        write(next)
    }

    private fun write(keys: List<TrustedKey>) {
        val directory = file.toAbsolutePath().parent
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, "board-trust", ".tmp")
        try {
            Files.writeString(temp, json.encodeToString(ListSerializer(TrustedKey.serializer()), keys))
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    companion object {
        const val FILE = "board-trust.json"
    }
}
