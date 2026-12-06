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
