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
