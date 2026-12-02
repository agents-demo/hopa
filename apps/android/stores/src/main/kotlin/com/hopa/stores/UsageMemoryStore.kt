package com.hopa.stores

/**
 * The per-task app memory behind routing. It is written only after a run that
 * actually used an app, never inferred from clipboard or notifications.
 */
interface UsageMemoryStore {
    suspend fun all(): List<AppChoice>

    /** Remember [packageName] for [task]; a different app replaces the choice. */
    suspend fun record(task: String, packageName: String, now: Long = System.currentTimeMillis())

    suspend fun clear(task: String)

    suspend fun clearAll()

    /**
     * What the model may see about previous choices. Short, factual, and only
     * the task, package and count; no message content or names of people.
     */
    suspend fun promptText(): String {
        val rows = all()
        if (rows.isEmpty()) {
            return ""
        }
        return "App choices the person made before: " +
            rows.joinToString("; ") { "${it.task} -> ${it.packageName} (${it.count}x)" } +
            ". Prefer those apps when they fit the task."
    }
}
