package com.hopa.data.store

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hopa.stores.AppChoice
import com.hopa.stores.UsageMemoryStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.usageDataStore by preferencesDataStore(name = "hopa_usage")

/**
 * Persists the per-task app choices in their own preferences file, separate
 * from settings, so clearing this memory never touches keys or the model.
 */
class DataStoreUsageMemory(
    private val context: Context,
) : UsageMemoryStore {
    override suspend fun all(): List<AppChoice> {
        val raw = context.usageDataStore.data.first()[CHOICES] ?: return emptyList()
        return runCatching {
            Json.decodeFromString<List<AppChoice>>(raw)
        }.getOrDefault(emptyList()).sortedByDescending { it.lastUsed }
    }

    override suspend fun record(task: String, packageName: String, now: Long) {
        if (task.isBlank() || packageName.isBlank()) {
            return
        }
        context.usageDataStore.edit { prefs ->
            val rows = decode(prefs[CHOICES])
            val previous = rows.firstOrNull { it.task == task }
            val next = if (previous == null || previous.packageName != packageName) {
                AppChoice(task = task, packageName = packageName, count = 1, lastUsed = now)
            } else {
                previous.copy(count = previous.count + 1, lastUsed = now)
            }
            val merged = rows.filterNot { it.task == task } + next
            prefs[CHOICES] = Json.encodeToString(merged)
        }
    }

    override suspend fun clear(task: String) {
        context.usageDataStore.edit { prefs ->
            val rows = decode(prefs[CHOICES]).filterNot { it.task == task }
            if (rows.isEmpty()) {
                prefs.remove(CHOICES)
            } else {
                prefs[CHOICES] = Json.encodeToString(rows)
            }
        }
    }

    override suspend fun clearAll() {
        context.usageDataStore.edit { prefs -> prefs.remove(CHOICES) }
    }

    private fun decode(raw: String?): List<AppChoice> =
        raw?.let { runCatching { Json.decodeFromString<List<AppChoice>>(it) }.getOrNull() }
            .orEmpty()

    private companion object {
        val CHOICES = stringPreferencesKey("choices")
    }
}
