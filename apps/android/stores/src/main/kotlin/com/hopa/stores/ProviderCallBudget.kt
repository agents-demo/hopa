package com.hopa.stores

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * A small call budget for provider operations: one cap per turn and one per day,
 * per provider. It exists so a loop cannot spend a provider's rate limit or a
 * person's quota without a visible stop.
 *
 * The daily count is persisted; the per-turn count lives in memory because a turn
 * does not survive the process. A rejected call is a clear refusal, not a silent
 * retry.
 */
class ProviderCallBudget(
    private val file: File? = null,
    private val perTurn: Int = 20,
    private val perDay: Int = 200,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val turns = mutableMapOf<String, Int>()
    private var day: Long = Long.MIN_VALUE
    private var daily: MutableMap<String, Int> = mutableMapOf()

    /** Count one call, or throw why the cap refuses it. */
    fun take(provider: String, runId: String, at: Long = System.currentTimeMillis()) {
        loadFor(at)
        val turnKey = "${runId.lowercase()}|${provider.lowercase()}"
        val usedInTurn = turns[turnKey] ?: 0
        if (usedInTurn >= perTurn) {
            throw IllegalStateException(
                "$provider reached its $perTurn-call limit for this turn",
            )
        }
        val usedToday = daily[provider.lowercase()] ?: 0
        if (usedToday >= perDay) {
            throw IllegalStateException(
                "$provider reached its $perDay-call limit for today",
            )
        }
        turns[turnKey] = usedInTurn + 1
        daily[provider.lowercase()] = usedToday + 1
        save()
    }

    /** What the capability screen shows: today's count and this turn's count. */
    fun usage(provider: String, runId: String = "", at: Long = System.currentTimeMillis()): Usage {
        loadFor(at)
        return Usage(
            today = daily[provider.lowercase()] ?: 0,
            turn = if (runId.isBlank()) 0 else turns["${runId.lowercase()}|${provider.lowercase()}"] ?: 0,
            perDay = perDay,
            perTurn = perTurn,
        )
    }

    data class Usage(
        val today: Int,
        val turn: Int,
        val perDay: Int,
        val perTurn: Int,
    )

    /** Forget both counters and remove the saved daily file. */
    fun clear() {
        turns.clear()
        daily.clear()
        day = Long.MIN_VALUE
        runCatching { file?.delete() }
    }

    private fun loadFor(at: Long) {
        val current = at / DAY_MILLIS
        if (current == day) {
            return
        }
        day = current
        val stored = file?.let { path ->
            if (!path.exists()) {
                null
            } else {
                runCatching { json.decodeFromString<State>(path.readText()) }.getOrNull()
            }
        }
        daily = if (stored != null && stored.day == current) {
            stored.providers.toMutableMap()
        } else {
            mutableMapOf()
        }
    }

    private fun save() {
        val path = file ?: return
        runCatching {
            path.parentFile?.mkdirs()
            path.writeText(json.encodeToString(State(day = day, providers = daily)))
        }
    }

    @Serializable
    private data class State(
        val day: Long,
        val providers: Map<String, Int> = emptyMap(),
    )

    private companion object {
        const val DAY_MILLIS = 86_400_000L
    }
}
