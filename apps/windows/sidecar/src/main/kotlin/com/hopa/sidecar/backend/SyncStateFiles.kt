package com.hopa.sidecar.backend

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The position in one household's op log: `{"seq":N,"householdId":"…","deviceId":"…"}`.
 * The owner is what makes a stale file harmless after a re-pair.
 */
@Serializable
private data class CursorState(
    val seq: Long = 0,
    val householdId: String = "",
    val deviceId: String = "",
)

/** The titles this PC last synced in one household, with that household's id. */
@Serializable
private data class TitlesState(
    val householdId: String = "",
    val titles: Map<String, String> = emptyMap(),
)

private val json = Json {
    ignoreUnknownKeys = true
}

/**
 * The seq this PC applied up to, written atomically like the session file. It
 * holds no title, message or key, only the position and its owner.
 */
internal class SyncCursorFile(private val file: Path) {
    /**
     * The stored seq for this household and device, or null when the file
     * belongs to another pairing — a different household's seq means nothing.
     */
    fun read(householdId: String, deviceId: String): Long? {
        if (!Files.exists(file)) return 0
        val state = runCatching {
            json.decodeFromString(CursorState.serializer(), Files.readString(file))
        }.getOrNull() ?: return 0
        if (state.householdId != householdId || state.deviceId != deviceId) return null
        return state.seq.coerceAtLeast(0)
    }

    fun write(seq: Long, householdId: String, deviceId: String) {
        val state = CursorState(seq = seq, householdId = householdId, deviceId = deviceId)
        writeAtomically(file, json.encodeToString(CursorState.serializer(), state), ownerOnly = false)
    }
}

/**
 * The title this PC last synced per thread. A title that differs from its entry
 * is an unsent local edit; a title applied from the log is recorded here so the
 * next pass does not echo it back. Titles from another household are not this
 * household's history and are ignored.
 */
internal class SyncedTitlesFile(private val file: Path) {
    fun read(householdId: String): Map<String, String> {
        if (!Files.exists(file)) return emptyMap()
        val state = runCatching {
            json.decodeFromString(TitlesState.serializer(), Files.readString(file))
        }.getOrNull() ?: return emptyMap()
        if (state.householdId != householdId) return emptyMap()
        return state.titles.filterValues { it.isNotBlank() }
    }

    fun write(householdId: String, titles: Map<String, String>) {
        val state = TitlesState(householdId = householdId, titles = titles)
        writeAtomically(file, json.encodeToString(TitlesState.serializer(), state), ownerOnly = true)
    }
}

/**
 * Temp file then rename, so a crash leaves the previous version intact rather
 * than half a document. Title text is private, so that file stays owner-only
 * where the filesystem supports it.
 */
private fun writeAtomically(file: Path, text: String, ownerOnly: Boolean) {
    val directory = file.toAbsolutePath().parent
    Files.createDirectories(directory)
    val temp = Files.createTempFile(directory, file.fileName.toString(), ".tmp")
    try {
        Files.writeString(temp, text)
        if (ownerOnly) {
            runCatching {
                Files.getFileAttributeView(temp, PosixFileAttributeView::class.java)
                    ?.setPermissions(PosixFilePermissions.fromString("rw-------"))
            }
        }
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        runCatching { Files.deleteIfExists(temp) }
    }
}
