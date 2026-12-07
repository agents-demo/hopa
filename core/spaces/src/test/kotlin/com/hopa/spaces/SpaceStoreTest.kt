package com.hopa.spaces

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.UUID

class SpaceStoreTest {
    @TempDir
    lateinit var root: File

    private val store get() = SpaceStore(root)

    @Test
    fun `save list load and delete round-trip`() {
        val space = space("Unicorn Race")
        store.save(space)

        assertEquals(listOf("Unicorn Race"), store.list().map { it.title })
        val loaded = store.load(space.id)
        assertEquals(space.html, loaded?.html)
        assertEquals(space.prompt, loaded?.prompt)
        assertTrue(store.delete(space.id))
        assertNull(store.load(space.id))
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun `a corrupt meta is skipped`() {
        val space = space("Broken")
        store.save(space)
        File(File(root, space.id), "meta.json").writeText("{not json")

        assertTrue(store.list().isEmpty())
        assertNull(store.load(space.id))
    }

    @Test
    fun `an invalid id is refused`() {
        assertNull(store.load("../escape"))
        assertTrue(store.delete("../escape").not())
    }

    @Test
    fun `editing keeps the previous version and restore makes a new one`() {
        val first = space("Race")
        store.save(first)
        val second = first.copy(version = 2, html = "<!doctype html><html><body>v2</body></html>")
        store.save(second)

        assertEquals(listOf(2, 1), store.history(first.id).map { it.version })
        assertTrue(store.load(first.id, 1)?.html?.contains("hi") == true)
        assertTrue(store.restore(first.id, 1))
        val restored = store.load(first.id)
        assertEquals(3, restored?.version)
        assertTrue(restored?.html?.contains("hi") == true)
    }

    @Test
    fun `duplicate creates an independent copy`() {
        val source = space("Race")
        store.save(source)
        val copy = store.duplicate(source.id)

        assertTrue(copy != null)
        assertTrue(copy!!.summary.id != source.id)
        assertTrue(copy.summary.title.startsWith("Copy of"))
        assertEquals(2, store.list().size)
    }

    @Test
    fun `history keeps only the last five versions`() {
        var current = space("Race")
        store.save(current)
        for (version in 2..8) {
            current = current.copy(version = version, updatedAt = current.updatedAt + version)
            store.save(current)
        }

        val versions = store.history(current.id).map { it.version }
        assertEquals(listOf(8, 7, 6, 5, 4), versions)
    }

    @Test
    fun `an old meta gains a kind, a pin and an opened stamp`() {
        val space = space("Mole Rush")
        store.save(space)
        val meta = File(File(root, space.id), "meta.json")
        meta.writeText(
            """{"id":"${space.id}","title":"Mole Rush","prompt":"make a game",""" +
                """"createdAt":10,"updatedAt":20,"version":1,"sizeBytes":40,"glyph":"x"}""",
        )

        val migrated = store.list().single()

        assertEquals(SpaceKind.GAME, migrated.kind)
        assertEquals(SpaceSummary.SCHEMA, migrated.schema)
        assertEquals(20L, migrated.lastOpenedAt)
        assertTrue(meta.readText().contains("\"schema\":${SpaceSummary.SCHEMA}"))
    }

    @Test
    fun `rename changes the title and keeps the page`() {
        val space = space("Race")
        store.save(space)

        val renamed = store.rename(space.id, "  Desert rally  ")

        assertEquals("Desert rally", renamed?.title)
        val reloaded = store.load(space.id)
        assertEquals("Desert rally", reloaded?.title)
        assertEquals(space.html, reloaded?.html)
        assertEquals(space.version, reloaded?.version)
    }

    @Test
    fun `a blank rename is refused`() {
        val space = space("Race")
        store.save(space)

        assertNull(store.rename(space.id, "   "))
        assertEquals("Race", store.list().single().title)
    }

    @Test
    fun `a manual kind survives a rebuild and later migrations`() {
        val space = space("Pardes Picker")
        store.save(space)

        store.setKind(space.id, SpaceKind.TOOL)
        store.save(space.copy(version = 2, updatedAt = space.updatedAt + 1))

        val reloaded = store.list().single()
        assertEquals(SpaceKind.TOOL, reloaded.kind)
        assertTrue(reloaded.kindManual)
    }

    @Test
    fun `pin and open survive a reload`() {
        val space = space("Race")
        store.save(space)

        assertTrue(store.setPinned(space.id, true)?.pinned == true)
        assertEquals(1234L, store.markOpened(space.id, 1234L)?.lastOpenedAt)

        val reloaded = store.list().single()
        assertTrue(reloaded.pinned)
        assertEquals(1234L, reloaded.lastOpenedAt)
    }

    @Test
    fun `rebuilding keeps the pin and the last open`() {
        val first = space("Race").copy(pinned = true, lastOpenedAt = 99L)
        store.save(first)
        store.save(first.copy(version = 2, updatedAt = first.updatedAt + 1))

        val reloaded = store.list().single()
        assertTrue(reloaded.pinned)
        assertEquals(99L, reloaded.lastOpenedAt)
    }

    @Test
    fun `pinned spaces survive the cap`() {
        val pinned = space("Keep me").copy(
            pinned = true,
            lastOpenedAt = 1L,
            updatedAt = 1L,
        )
        store.save(pinned)
        repeat(60) { index ->
            store.save(
                space("S$index").copy(
                    lastOpenedAt = 1_000L + index,
                    updatedAt = 1_000L + index,
                ),
            )
        }

        val titles = store.list().map { it.title }
        assertEquals(50, titles.size)
        assertTrue(pinned.title in titles)
    }

    private fun space(title: String): Space {
        val now = System.currentTimeMillis()
        return Space(
            id = UUID.randomUUID().toString(),
            title = title,
            prompt = "make a game",
            html = "<!doctype html><html><body>hi</body></html>",
            createdAt = now,
            updatedAt = now,
            version = 1,
        )
    }
}
