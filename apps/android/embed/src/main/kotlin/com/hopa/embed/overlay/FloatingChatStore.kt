package com.hopa.embed.overlay

import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Floating runs as one JSON file per run under `floating/`. Writes land in a
 * temp file beside the target and are renamed into place, so a kill mid-write
 * never leaves half a run. A file that fails to parse is moved to `corrupt/`
 * and skipped. Retention keeps 30 days and 200 runs, pruning appended runs
 * first. No key, token or screenshot is ever stored here.
 */
class FloatingChatStore internal constructor(
    private val directory: File,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val beforeCommit: ((File) -> Unit)? = null,
) {
    fun save(run: FloatingRun) {
        synchronized(lock) {
            saveLocked(run)
            pruneLocked(nowMillis())
        }
    }

    fun readRun(runId: String): FloatingRun? = synchronized(lock) {
        val file = fileFor(runId) ?: return null
        if (!file.isFile) return null
        val run = parseFile(file)
        if (run == null) moveToCorrupt(file)
        run
    }

    /** Every stored run, oldest first; corrupt files are moved aside and skipped. */
    fun allRuns(): List<FloatingRun> = synchronized(lock) {
        loadAllLocked().sortedWith(compareBy({ it.summary.startedAt }, { it.summary.runId }))
    }

    /** Finished runs the host has not appended yet, oldest first. */
    fun pendingRuns(): List<FloatingRunSummary> = synchronized(lock) {
        pruneLocked(nowMillis())
        loadAllLocked()
            .map { it.summary }
            .filter { it.finishedAt != null && !it.appended }
            .sortedWith(compareBy({ it.startedAt }, { it.runId }))
    }

    /** All kept runs, newest first, at most [limit]. */
    @JvmOverloads
    fun recentRuns(limit: Int = 20): List<FloatingRunSummary> = synchronized(lock) {
        if (limit <= 0) return emptyList()
        loadAllLocked()
            .map { it.summary }
            .sortedWith(compareByDescending<FloatingRunSummary> { it.startedAt }.thenByDescending { it.runId })
            .take(limit)
    }

    fun markAppended(runIds: List<String>) {
        if (runIds.isEmpty()) return
        synchronized(lock) {
            for (id in runIds.distinct()) {
                val file = fileFor(id) ?: continue
                if (!file.isFile) continue
                val current = parseFile(file) ?: run {
                    moveToCorrupt(file)
                    continue
                }
                if (current.summary.appended) continue
                saveLocked(current.copy(summary = current.summary.copy(appended = true)))
            }
        }
    }

    /** Marks a draft run finished with its lane, engine and outcome. */
    fun finishRun(
        runId: String,
        lane: RunLane,
        appPackage: String?,
        appLabel: String?,
        engine: RunEngine,
        outcome: RunOutcome,
        finishedAt: Long = nowMillis(),
    ) {
        synchronized(lock) {
            val file = fileFor(runId) ?: return
            val existing = if (file.isFile) parseFile(file) else null
            val base = existing?.summary ?: FloatingRunSummary(
                runId = runId,
                startedAt = finishedAt,
                goal = "",
                lane = lane,
                engine = engine,
            )
            val updated = FloatingRun(
                summary = base.copy(
                    lane = lane,
                    appPackage = appPackage,
                    appLabel = appLabel,
                    engine = engine,
                    outcome = outcome,
                    finishedAt = finishedAt,
                ),
                messages = existing?.messages ?: emptyList(),
            )
            saveLocked(updated)
            pruneLocked(nowMillis())
        }
    }

    /** The overlay's stand-in for its host conversation: one local run draft. */
    fun createConversation(): Conversation {
        val id = UUID.randomUUID().toString()
        return Conversation(id = id, title = "", updatedAt = nowMillis())
    }

    /** Appends one card message to the draft run identified by [conversationId]. */
    fun appendMessage(conversationId: String, message: ChatMessage) {
        synchronized(lock) {
            val file = fileFor(conversationId) ?: return
            val existing = if (file.isFile) parseFile(file) else null
            val base = existing?.summary ?: FloatingRunSummary(
                runId = conversationId,
                startedAt = message.timestamp,
                finishedAt = null,
                goal = if (message.role == "user") message.text else "",
                lane = RunLane.ASK,
                engine = RunEngine.PHONE,
            )
            val summary = if (base.goal.isBlank() && message.role == "user") {
                base.copy(goal = message.text)
            } else {
                base
            }
            val next = (existing?.messages ?: emptyList()) + FloatingMessage(
                fromUser = message.role == "user",
                text = message.text,
                at = message.timestamp,
            )
            saveLocked(FloatingRun(summary, next))
            pruneLocked(nowMillis())
        }
    }

    private fun saveLocked(run: FloatingRun) {
        val target = fileFor(run.summary.runId) ?: return
        ensureDirectory(directory)
        val temp = File(directory, "${run.summary.runId}.json.tmp")
        temp.writeText(json.encodeToString(StoredRun.serializer(), run.toStored()), Charsets.UTF_8)
        beforeCommit?.invoke(target)
        try {
            moveReplacing(temp, target)
        } catch (error: Exception) {
            temp.delete()
            throw error
        }
    }

    private fun moveReplacing(temp: File, target: File) {
        val source = temp.toPath()
        val dest = target.toPath()
        try {
            Files.move(source, dest, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(source, dest, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun pruneLocked(now: Long) {
        val runs = loadAllLocked()
        if (runs.isEmpty()) return
        val cutoff = now - RETENTION_MILLIS
        val old = runs.filter { run ->
            (run.summary.finishedAt ?: run.summary.startedAt) < cutoff
        }
        val remove = old.toMutableSet()
        val remaining = runs.filterNot { it in remove }
        if (remaining.size > MAX_RUNS) {
            val ordered = remaining.sortedWith(
                compareByDescending<FloatingRun> { it.summary.appended }
                    .thenBy { it.summary.startedAt }
                    .thenBy { it.summary.runId },
            )
            remove += ordered.take(remaining.size - MAX_RUNS)
        }
        for (run in remove) {
            fileFor(run.summary.runId)?.delete()
        }
    }

    private fun loadAllLocked(): List<FloatingRun> {
        ensureDirectory(directory)
        val files = directory.listFiles { file -> file.isFile && file.name.endsWith(JSON_SUFFIX) }
            .orEmpty()
            .toList()
        return files.mapNotNull { file ->
            val run = parseFile(file)
            if (run == null) {
                moveToCorrupt(file)
            }
            run
        }
    }

    private fun parseFile(file: File): FloatingRun? = runCatching {
        val stored = json.decodeFromString(StoredRun.serializer(), file.readText(Charsets.UTF_8))
        if (stored.schema != SCHEMA) null else stored.toRun()
    }.getOrNull()

    private fun moveToCorrupt(file: File) {
        ensureDirectory(corruptDir)
        val target = File(corruptDir, file.name)
        runCatching { moveReplacing(file, target) }
            .recoverCatching { file.delete() }
    }

    private fun ensureDirectory(directory: File) {
        if (!directory.exists()) directory.mkdirs()
    }

    private fun fileFor(runId: String): File? {
        if (runId.isBlank() || runId.contains('/') || runId.contains('\\') || runId.contains("..")) {
            return null
        }
        return File(directory, "$runId$JSON_SUFFIX")
    }

    private fun FloatingRun.toStored(): StoredRun = StoredRun(
        schema = SCHEMA,
        runId = summary.runId,
        startedAt = summary.startedAt,
        finishedAt = summary.finishedAt,
        goal = summary.goal,
        lane = summary.lane.name,
        appPackage = summary.appPackage,
        appLabel = summary.appLabel,
        engine = summary.engine.name,
        outcome = summary.outcome.name,
        appended = summary.appended,
        messages = messages.map { StoredMessage(it.fromUser, it.text, it.at) },
    )

    private fun StoredRun.toRun(): FloatingRun = FloatingRun(
        summary = FloatingRunSummary(
            runId = runId,
            startedAt = startedAt,
            finishedAt = finishedAt,
            goal = goal,
            lane = RunLane.valueOf(lane),
            engine = RunEngine.valueOf(engine),
            appPackage = appPackage,
            appLabel = appLabel,
            outcome = RunOutcome.valueOf(outcome),
            appended = appended,
        ),
        messages = messages.map { FloatingMessage(it.fromUser, it.text, it.at) },
    )

    private val corruptDir: File get() = File(directory, CORRUPT_DIR)
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private companion object {
        const val SCHEMA = 1
        const val JSON_SUFFIX = ".json"
        const val CORRUPT_DIR = "corrupt"
        const val MAX_RUNS = 200
        const val RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000
    }
}

@Serializable
private data class StoredRun(
    val schema: Int = 1,
    val runId: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val goal: String,
    val lane: String,
    val appPackage: String? = null,
    val appLabel: String? = null,
    val engine: String,
    val outcome: String,
    val appended: Boolean = false,
    val messages: List<StoredMessage> = emptyList(),
)

@Serializable
private data class StoredMessage(
    val fromUser: Boolean,
    val text: String,
    val at: Long,
)
