package com.hopa.spaces

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class SpaceLibraryTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-07T12:00:00Z").toEpochMilli()
    private val day = 24L * 60L * 60L * 1000L

    private fun space(
        id: String,
        title: String,
        prompt: String = "",
        kind: SpaceKind = SpaceKind.GAME,
        pinned: Boolean = false,
        opened: Long? = null,
        created: Long = now,
    ) = SpaceSummary(
        id = id,
        title = title,
        prompt = prompt,
        createdAt = created,
        updatedAt = created,
        version = 1,
        kind = kind,
        pinned = pinned,
        lastOpenedAt = opened,
        schema = SpaceSummary.SCHEMA,
    )

    @Test
    fun `search matches the title and the prompt`() {
        val spaces = listOf(
            space("1", "Unicorn Dice Race", "a bright dice race"),
            space("2", "Habit tracker", "check off each day"),
        )

        assertEquals(listOf("Unicorn Dice Race"), visible(spaces, "unicorn").map { it.title })
        assertEquals(listOf("Unicorn Dice Race"), visible(spaces, "DICE race").map { it.title })
        assertEquals(listOf("Habit tracker"), visible(spaces, "each day").map { it.title })
        assertTrue(visible(spaces, "zebra").isEmpty())
    }

    @Test
    fun `filters split games tools and pinned`() {
        val spaces = listOf(
            space("1", "Mole Rush", kind = SpaceKind.GAME),
            space("2", "Split the bill", kind = SpaceKind.TOOL),
            space("3", "Pomodoro", kind = SpaceKind.TOOL, pinned = true),
        )

        assertEquals(listOf("Mole Rush"), titles(spaces, SpacesFilter.GAMES))
        assertEquals(listOf("Split the bill", "Pomodoro"), titles(spaces, SpacesFilter.TOOLS))
        assertEquals(listOf("Pomodoro"), titles(spaces, SpacesFilter.PINNED))
        assertEquals(3, titles(spaces, SpacesFilter.ALL).size)
    }

    @Test
    fun `sections put pinned first and group the rest by age`() {
        val spaces = listOf(
            space("old", "Habit tracker", kind = SpaceKind.TOOL, opened = now - 20 * day),
            space("today", "Tic-Tac-Toe", opened = now - 60_000),
            space("week", "Mole Rush", opened = now - 3 * day),
            space("yesterday", "Emoji Match", opened = now - day),
            space("pin", "Pomodoro", kind = SpaceKind.TOOL, pinned = true, opened = now - 40 * day),
        )

        val sections = SpaceLibrary.sections(spaces, SpacesSort.RECENTLY_USED, now, zone)

        assertEquals(
            listOf("Pinned", "Today", "Yesterday", "This week", "Earlier"),
            sections.map { it.label },
        )
        assertEquals(listOf("Pomodoro"), sections[0].spaces.map { it.title })
        assertEquals(listOf("Tic-Tac-Toe"), sections[1].spaces.map { it.title })
        assertEquals(listOf("Emoji Match"), sections[2].spaces.map { it.title })
    }

    @Test
    fun `alphabetical ignores buckets but keeps pinned on top`() {
        val spaces = listOf(
            space("b", "Beta"),
            space("a", "alpha"),
            space("p", "Pinned one", pinned = true),
        )

        val sections = SpaceLibrary.sections(spaces, SpacesSort.ALPHABETICAL, now, zone)

        assertEquals(listOf("Pinned", null), sections.map { it.label })
        assertEquals(listOf("Pinned one"), sections[0].spaces.map { it.title })
        assertEquals(listOf("alpha", "Beta"), sections[1].spaces.map { it.title })
    }

    @Test
    fun `newest orders by creation, not by open`() {
        val spaces = listOf(
            space("new", "Newer", created = now - day),
            space("old", "Older", created = now - 10 * day, opened = now - 1000),
        )

        val sections = SpaceLibrary.sections(spaces, SpacesSort.NEWEST, now, zone)

        assertEquals(
            listOf("Newer", "Older"),
            sections.flatMap { it.spaces }.map { it.title },
        )
    }

    @Test
    fun `recent lists opened spaces and hides the rest`() {
        val spaces = listOf(
            space("a", "A", opened = now - 3 * day),
            space("b", "B", opened = now - 1000),
            space("c", "C"),
        )

        assertEquals(listOf("B", "A"), SpaceLibrary.recent(spaces).map { it.title })
    }

    @Test
    fun `stale finds old unpinned spaces`() {
        val spaces = listOf(
            space("old", "Old", opened = now - 45 * day),
            space("fresh", "Fresh", opened = now - 2 * day),
            space("pinned", "Pinned", pinned = true, opened = now - 60 * day),
            space("never", "Never opened", created = now - 40 * day),
        )

        assertEquals(listOf("Old", "Never opened"), SpaceLibrary.stale(spaces, now).map { it.title })
    }

    private fun visible(spaces: List<SpaceSummary>, query: String): List<SpaceSummary> =
        SpaceLibrary.visible(spaces, query, SpacesFilter.ALL)

    private fun titles(spaces: List<SpaceSummary>, filter: SpacesFilter): List<String> =
        SpaceLibrary.visible(spaces, "", filter).map { it.title }
}
