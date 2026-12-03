package com.hopa.agent.snapshot

import kotlinx.serialization.json.Json
import java.io.File

/**
 * Snapshots on disk, one per app and goal. Saving replaces an older snapshot
 * for the same pair, expired ones are pruned, and the file keeps the last few
 * so it cannot grow without a bound.
 */
class SnapshotStore(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val ttlMillis: Long = DEFAULT_TTL,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun save(goal: String, app: String, screen: String, state: String = "") {
        if (goal.isBlank() || app.isBlank() || screen.isBlank()) {
            return
        }
        val at = now()
        val kept = all().filterNot {
            it.app.equals(app, ignoreCase = true) && normalise(it.goal) == normalise(goal)
        }
        val snapshot = Snapshot(
            goal = goal,
            app = app,
            screen = SnapshotRedaction.clean(screen).take(MAX_SCREEN),
            state = SnapshotRedaction.clean(state).take(MAX_STATE),
            at = at,
            expiresAt = at + ttlMillis,
        )
        write((kept + snapshot).takeLast(MAX))
    }

    fun fresh(now: Long = now()): List<Snapshot> = all()
        .filter { it.fresh(now) }
        .sortedByDescending { it.at }

    fun find(app: String, goal: String, now: Long = now()): Snapshot? = fresh(now)
        .firstOrNull {
            it.app.equals(app, ignoreCase = true) && normalise(it.goal) == normalise(goal)
        }

    fun delete(app: String, goal: String) {
        write(
            all().filterNot {
                it.app.equals(app, ignoreCase = true) && normalise(it.goal) == normalise(goal)
            },
        )
    }

    fun clear() {
        runCatching { file.delete() }
    }

    private fun all(): List<Snapshot> {
        if (!file.exists()) {
            return emptyList()
        }
        return runCatching {
            json.decodeFromString<List<Snapshot>>(file.readText())
        }.getOrDefault(emptyList())
    }

    private fun write(snapshots: List<Snapshot>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(snapshots))
        }
    }

    private fun normalise(value: String): String = value.lowercase().replace(Regex("\\s+"), " ").trim()

    fun count(): Int = all().size

    private companion object {
        const val MAX = 10
        const val MAX_SCREEN = 4_000
        const val MAX_STATE = 1_000
        const val DEFAULT_TTL = 24L * 60 * 60 * 1_000
    }
}
