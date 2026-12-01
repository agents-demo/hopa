package com.hopa.sidecar.board

import com.hopa.board.engine.EngineSnapshot
import com.hopa.board.engine.EngineStore
import com.hopa.board.engine.NewerEngineVersion
import com.hopa.board.reminders.LocalSnooze
import com.hopa.board.reminders.QuietHours
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * What this PC keeps of the board between runs: the shared engine snapshot as `core/board` writes
 * it, plus this device's own alert bookkeeping (owner, 2026-11-29: the shared snapshot is not
 * changed for it).
 */
data class BoardFile(
    val engine: EngineSnapshot,
    /** Alert keys this device already showed, so a restart neither repeats nor loses one. */
    val shownAlerts: Set<String> = emptySet(),
    /** "Remind me later" presses on this device (C2: device-local). */
    val snoozes: List<LocalSnooze> = emptyList(),
    /** This member's quiet hours, a device setting (C2), or none. */
    val quietHours: QuietHours? = null,
)

/** What [BoardFileStore.load] found. */
sealed interface BoardLoad {
    /** No board yet: the board starts empty and pulls from seq 0. */
    data object Empty : BoardLoad

    data class Loaded(val file: BoardFile) : BoardLoad

    /**
     * The file could not be read. It was renamed to [keptAs] (never deleted), the board starts
     * empty and pulls from seq 0, and [lostOutbox] proposals that never reached the server are lost
     * (null when even that could not be counted).
     */
    data class Corrupt(val keptAs: Path?, val lostOutbox: Int?) : BoardLoad

    /** A newer app wrote it. It is kept as it is and never overwritten: the board needs an update. */
    data class Newer(val version: Int) : BoardLoad
}

/**
 * `board.json` in the sidecar data directory: `{engine, shownAlerts, snoozes, quietHours?}`, with
 * `engine` the object [EngineStore] writes. Written whole to a temporary file and moved into place,
 * like `BackendSessionStore`, so a crash leaves the old file or the new one, never half of one.
 *
 * The file holds decrypted board content: [log] lines carry counts and versions only.
 */
class BoardFileStore(
    private val file: Path,
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val engineStore: EngineStore = EngineStore(),
) {
    /** Set once a newer file was found: this build must not write over it. */
    @Volatile
    var readOnly: Boolean = false
        private set

    fun load(): BoardLoad {
        if (!Files.exists(file)) return BoardLoad.Empty
        val text = try {
            Files.readString(file)
        } catch (failed: java.io.IOException) {
            return corrupt(null, failed)
        }
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: return corrupt(null, null)
        val engineJson = root["engine"] as? JsonObject ?: return corrupt(root, null)
        val engine = try {
            engineStore.decode(engineJson.toString())
        } catch (newer: NewerEngineVersion) {
            readOnly = true
            log("board: board.json was written by engine v${newer.version}; kept, not overwritten")
            return BoardLoad.Newer(newer.version)
        } catch (failed: Exception) {
            return corrupt(root, failed)
        }
        return try {
            BoardLoad.Loaded(
                BoardFile(
                    engine = engine,
                    shownAlerts = root["shownAlerts"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet().orEmpty(),
                    snoozes = root["snoozes"]?.jsonArray?.map { snooze(it.jsonObject) }.orEmpty(),
                    quietHours = (root["quietHours"] as? JsonObject)?.let {
                        QuietHours(it.getValue("from").jsonPrimitive.content, it.getValue("to").jsonPrimitive.content)
                    },
                ),
            )
        } catch (failed: Exception) {
            corrupt(root, failed)
        }
    }

    fun save(board: BoardFile) {
        check(!readOnly) { "board.json belongs to a newer app version" }
        val root = buildJsonObject {
            put("engine", Json.parseToJsonElement(engineStore.encode(board.engine)))
            put("shownAlerts", JsonArray(board.shownAlerts.sorted().map(::JsonPrimitive)))
            put(
                "snoozes",
                buildJsonArray {
                    board.snoozes.forEach { snooze ->
                        add(
                            buildJsonObject {
                                put("memberId", snooze.memberId)
                                put("reminderKey", snooze.reminderKey)
                                put("at", snooze.at)
                            },
                        )
                    }
                },
            )
            board.quietHours?.let { quiet ->
                put(
                    "quietHours",
                    buildJsonObject {
                        put("from", quiet.from)
                        put("to", quiet.to)
                    },
                )
            }
        }
        val directory = file.toAbsolutePath().parent
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, "board", ".tmp")
        try {
            Files.writeString(temp, root.toString())
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    private fun snooze(json: JsonObject) = LocalSnooze(
        memberId = json.getValue("memberId").jsonPrimitive.content,
        reminderKey = json.getValue("reminderKey").jsonPrimitive.content,
        at = json.getValue("at").jsonPrimitive.content,
    )

    /** Keeps the unreadable file aside under a new name and counts the outbox it held, if it can. */
    private fun corrupt(root: JsonObject?, failure: Exception?): BoardLoad {
        val lost = runCatching {
            (root?.get("engine") as? JsonObject)?.get("outbox")?.jsonArray?.size
        }.getOrNull()
        val stamp = STAMP.format(Instant.ofEpochMilli(clock()))
        val kept = file.resolveSibling("${file.fileName}.corrupt-$stamp")
        val moved = runCatching { Files.move(file, kept, StandardCopyOption.REPLACE_EXISTING) }.isSuccess
        // The exception text may quote the file's content, so only its class is logged.
        log(
            "board: board.json is unreadable (${failure?.javaClass?.simpleName ?: "not a board file"}); " +
                (if (moved) "kept as ${kept.fileName}" else "could not be moved aside") +
                ", starting empty; lost outbox: ${lost ?: "unknown"}",
        )
        return BoardLoad.Corrupt(kept.takeIf { moved }, lost)
    }

    private companion object {
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC)
    }
}

/** Reads a string field, or null. */
internal fun JsonObject.stringOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
