package com.hopa.stores

/** The JVM implementation for tests and previews. */
class InMemoryUsageMemory : UsageMemoryStore {
    private val rows = linkedMapOf<String, AppChoice>()

    override suspend fun all(): List<AppChoice> = rows.values.sortedByDescending { it.lastUsed }

    override suspend fun record(task: String, packageName: String, now: Long) {
        if (task.isBlank() || packageName.isBlank()) {
            return
        }
        val previous = rows[task]
        rows[task] = if (previous == null || previous.packageName != packageName) {
            AppChoice(task = task, packageName = packageName, count = 1, lastUsed = now)
        } else {
            previous.copy(count = previous.count + 1, lastUsed = now)
        }
    }

    override suspend fun clear(task: String) {
        rows.remove(task)
    }

    override suspend fun clearAll() {
        rows.clear()
    }
}
