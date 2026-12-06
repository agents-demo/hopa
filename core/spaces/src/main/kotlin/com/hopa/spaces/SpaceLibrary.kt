package com.hopa.spaces

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The chips above the list. */
enum class SpacesFilter { ALL, GAMES, TOOLS, PINNED }

/** How the library orders itself. [RECENTLY_USED] is the default. */
enum class SpacesSort { RECENTLY_USED, NEWEST, ALPHABETICAL }

/** One sticky group: "Today", "Pinned" and so on. A null label means no header. */
data class SpaceSection(
    val label: String?,
    val spaces: List<SpaceSummary>,
)

/**
 * Pure library logic: search, filters, ordering and the age buckets. No Android
 * and no storage, so the rules are unit-tested on the host.
 */
object SpaceLibrary {
    const val STALE_DAYS = 30L
    const val CONTINUE_LIMIT = 4

    /** Search matches the title and the original prompt, so "unicorn" works. */
    fun visible(spaces: List<SpaceSummary>, query: String, filter: SpacesFilter): List<SpaceSummary> {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        return spaces.filter { space ->
            matchesFilter(space, filter) && words.all { word ->
                space.title.lowercase().contains(word) || space.prompt.lowercase().contains(word)
            }
        }
    }

    fun sections(
        spaces: List<SpaceSummary>,
        sort: SpacesSort,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<SpaceSection> {
        if (spaces.isEmpty()) return emptyList()
        if (sort == SpacesSort.ALPHABETICAL) {
            val ordered = spaces.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
            val pinned = ordered.filter { it.pinned }
            val rest = ordered.filterNot { it.pinned }
            return buildList {
                if (pinned.isNotEmpty()) add(SpaceSection("Pinned", pinned))
                if (rest.isNotEmpty()) add(SpaceSection(null, rest))
            }
        }

        val ordered = if (sort == SpacesSort.NEWEST) {
            spaces.sortedByDescending { it.createdAt }
        } else {
            spaces.sortedByDescending { it.lastOpenedAt ?: it.updatedAt }
        }
        val pinned = ordered.filter { it.pinned }
        val rest = ordered.filterNot { it.pinned }
        val sections = mutableListOf<SpaceSection>()
        if (pinned.isNotEmpty()) sections += SpaceSection("Pinned", pinned)

        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val stamp: (SpaceSummary) -> Long = if (sort == SpacesSort.NEWEST) {
            { it.createdAt }
        } else {
            { it.lastOpenedAt ?: it.updatedAt }
        }
        rest.groupBy { bucket(stamp(it), today, zone) }
            .toSortedMap()
            .forEach { (bucket, group) ->
                sections += SpaceSection(LABELS[bucket], group)
            }
        return sections
    }

    /** What the "Continue" row shows: opened spaces, most recent first. */
    fun recent(spaces: List<SpaceSummary>, limit: Int = CONTINUE_LIMIT): List<SpaceSummary> = spaces
        .filter { it.lastOpenedAt != null }
        .sortedByDescending { it.lastOpenedAt }
        .take(limit)

    /** Unpinned Spaces nobody opened for a month. */
    fun stale(
        spaces: List<SpaceSummary>,
        now: Long = System.currentTimeMillis(),
        days: Long = STALE_DAYS,
    ): List<SpaceSummary> {
        val cutoff = now - days * 24L * 60L * 60L * 1000L
        return spaces
            .filterNot { it.pinned }
            .filter { (it.lastOpenedAt ?: it.updatedAt) < cutoff }
            .sortedBy { it.lastOpenedAt ?: it.updatedAt }
    }

    fun count(spaces: List<SpaceSummary>, filter: SpacesFilter): Int = spaces.count { matchesFilter(it, filter) }

    private fun matchesFilter(space: SpaceSummary, filter: SpacesFilter): Boolean = when (filter) {
        SpacesFilter.ALL -> true
        SpacesFilter.GAMES -> space.kind == SpaceKind.GAME
        SpacesFilter.TOOLS -> space.kind == SpaceKind.TOOL
        SpacesFilter.PINNED -> space.pinned
    }

    private fun bucket(millis: Long, today: LocalDate, zone: ZoneId): Int {
        val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(date, today)
        return when {
            days <= 0L -> 0
            days == 1L -> 1
            days < 7L -> 2
            else -> 3
        }
    }

    private val LABELS = listOf("Today", "Yesterday", "This week", "Earlier")
}
