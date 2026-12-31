package com.hopa.linkhost

import com.hopa.backend.pairing.X25519Keys
import com.hopa.contracts.json.HopaJson
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions

/** The session file content: the account and device identity and the rotating refresh token. */
data class StoredSession(
    val accountId: String,
    val groupId: String,
    val deviceId: String,
    val refreshToken: String,
)

/** The data directory could not be created, read, written or parsed. */
class DataDirException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The link host's one data directory: device key, session, personal key and task
 * store. Secret files are always written through a temp file and an atomic rename
 * with mode 0600; an existing wider mode is tightened when the file is loaded.
 */
class DataDir(val root: Path) {
    companion object {
        private val SECRET: Set<PosixFilePermission> = PosixFilePermissions.fromString("rw-------")

        fun open(raw: Path): DataDir = try {
            val root = raw.toAbsolutePath().normalize()
            Files.createDirectories(root)
            if (!Files.isDirectory(root)) throw DataDirException("data directory is not a directory")
            val dir = DataDir(root)
            dir.checkWritable()
            dir
        } catch (failure: DataDirException) {
            throw failure
        } catch (failure: Exception) {
            throw DataDirException("data directory is unusable", failure)
        }
    }

    private fun checkWritable() {
        val probe = tempFile("probe")
        try {
            Files.writeString(probe, "ok")
            forceSecret(probe)
        } catch (failure: Exception) {
            throw DataDirException("data directory is not writable", failure)
        } finally {
            runCatching { Files.deleteIfExists(probe) }
        }
    }

    private fun pathOf(name: String): Path = root.resolve(name)

    private fun tempFile(prefix: String): Path = try {
        Files.createTempFile(root, ".$prefix-", ".tmp", PosixFilePermissions.asFileAttribute(SECRET))
    } catch (_: UnsupportedOperationException) {
        Files.createTempFile(root, ".$prefix-", ".tmp")
    }

    private fun forceSecret(path: Path) {
        try {
            Files.setPosixFilePermissions(path, SECRET)
        } catch (_: UnsupportedOperationException) {
            // A non-POSIX filesystem still gets the atomic write, just no mode bits.
        }
    }

    /** Atomic temp+rename with mode 0600, both on the temp file and the final name. */
    fun writeFile(name: String, bytes: ByteArray) {
        val target = pathOf(name)
        val temp = tempFile(name)
        try {
            Files.write(temp, bytes)
            forceSecret(temp)
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
            forceSecret(target)
        } catch (failure: Exception) {
            throw DataDirException("could not write $name", failure)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    private fun readSecret(name: String): ByteArray {
        val path = pathOf(name)
        forceSecret(path)
        return Files.readAllBytes(path)
    }

    fun loadOrCreateDeviceKey(): ByteArray {
        val path = pathOf("device.key")
        return try {
            if (Files.exists(path)) {
                val bytes = readSecret("device.key")
                if (bytes.isEmpty()) throw DataDirException("device key is unusable")
                X25519Keys.publicKeyBytes(bytes)
                bytes
            } else {
                val key = X25519Keys.generatePrivateKey()
                writeFile("device.key", key)
                key
            }
        } catch (failure: DataDirException) {
            throw failure
        } catch (failure: Exception) {
            throw DataDirException("device key is unusable", failure)
        }
    }

    fun loadSession(): StoredSession? {
        val path = pathOf("session.json")
        if (!Files.exists(path)) return null
        return try {
            val text = String(readSecret("session.json"), Charsets.UTF_8)
            val payload = HopaJson.element.parseToJsonElement(text).jsonObject
            StoredSession(
                accountId = payload.required("accountId"),
                groupId = payload.required("groupId"),
                deviceId = payload.required("deviceId"),
                refreshToken = payload.required("refreshToken"),
            )
        } catch (failure: DataDirException) {
            throw failure
        } catch (failure: Exception) {
            throw DataDirException("session file is unusable", failure)
        }
    }

    fun saveSession(session: StoredSession) {
        val json = buildJsonObject {
            put("accountId", session.accountId)
            put("groupId", session.groupId)
            put("deviceId", session.deviceId)
            put("refreshToken", session.refreshToken)
        }
        writeFile("session.json", json.toString().toByteArray(Charsets.UTF_8))
    }

    fun deleteSession() {
        runCatching { Files.deleteIfExists(pathOf("session.json")) }
    }

    fun loadPersonalKey(): ByteArray? {
        val path = pathOf("personal.key")
        if (!Files.exists(path)) return null
        return try {
            val bytes = readSecret("personal.key")
            if (bytes.size != 32) throw DataDirException("personal key is unusable")
            bytes
        } catch (failure: DataDirException) {
            throw failure
        } catch (failure: Exception) {
            throw DataDirException("personal key is unusable", failure)
        }
    }

    fun savePersonalKey(key: ByteArray) {
        require(key.size == 32) { "personal key must be 32 bytes" }
        writeFile("personal.key", key)
    }

    fun readTasksText(): String? {
        val path = pathOf("tasks.json")
        if (!Files.exists(path)) return null
        return try {
            String(readSecret("tasks.json"), Charsets.UTF_8)
        } catch (failure: Exception) {
            throw DataDirException("tasks file is unusable", failure)
        }
    }

    fun writeTasksText(text: String) {
        writeFile("tasks.json", text.toByteArray(Charsets.UTF_8))
    }

    private fun kotlinx.serialization.json.JsonObject.required(key: String): String {
        val value = this[key] as? JsonPrimitive ?: throw DataDirException("session file is unusable")
        if (!value.isString) throw DataDirException("session file is unusable")
        return value.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw DataDirException("session file is unusable")
    }
}
