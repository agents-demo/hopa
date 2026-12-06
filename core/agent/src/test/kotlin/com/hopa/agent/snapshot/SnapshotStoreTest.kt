package com.hopa.agent.snapshot

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class SnapshotStoreTest {

    @TempDir
    lateinit var folder: File

    private var clock = 1_700_000_000_000L

    private fun store(ttl: Long = 24L * 60 * 60 * 1_000): SnapshotStore =
        SnapshotStore(File(folder, "snapshots.json"), now = { clock }, ttlMillis = ttl)

    @Test
    fun a_snapshot_keeps_its_screen_and_state() {
        val store = store()
        store.save("Finish the order", "com.example.shop", "Cart: 2 items", state = "cart")

        val snapshot = store.find("com.example.shop", "Finish the order")!!
        assertEquals("Cart: 2 items", snapshot.screen)
        assertEquals("cart", snapshot.state)
        assertEquals(clock, snapshot.at)
        assertTrue(snapshot.fresh(clock))
    }

    @Test
    fun an_expired_snapshot_is_not_offered() {
        val ttl = 60_000L
        val store = store(ttl)
        store.save("Finish the order", "com.example.shop", "Cart: 2 items")

        clock += ttl + 1

        assertTrue(store.fresh().isEmpty())
        assertNull(store.find("com.example.shop", "Finish the order"))
    }

    @Test
    fun secrets_are_masked_before_the_file_is_written() {
        val store = store()
        store.save(
            "Pay",
            "com.example.bank",
            "Card 4111 1111 1111 1111, verification code 123456",
        )

        val raw = File(folder, "snapshots.json").readText()
        assertFalse(raw.contains("4111"))
        assertFalse(raw.contains("123456"))
        assertTrue(store.fresh().single().screen.contains("[redacted]"))
    }

    @Test
    fun the_same_app_and_goal_replaces_the_old_snapshot() {
        val store = store()
        store.save("Finish the order", "com.example.shop", "one")
        store.save("finish  the order", "com.example.shop", "two")

        assertEquals(1, store.fresh().size)
        assertEquals("two", store.fresh().single().screen)
    }

    @Test
    fun the_store_keeps_the_last_few_snapshots_only() {
        val store = store()
        repeat(12) { index ->
            store.save("goal $index", "com.example.app$index", "screen $index")
        }

        assertEquals(10, store.fresh().size)
    }

    @Test
    fun count_follows_save_and_clear() {
        val store = store()
        store.save("goal", "com.example.app", "screen")

        assertEquals(1, store.count())

        store.clear()
        assertEquals(0, store.count())
    }
}
