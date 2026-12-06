package com.hopa.stores

import com.hopa.contracts.turn.ComparisonRow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ComparisonStoreTest {
    @TempDir
    lateinit var folder: File

    private var clock = 1_700_000_000_000L

    private fun store(): ComparisonStore = ComparisonStore(File(folder, "comparisons.json"), now = { clock })

    private fun row(source: String, title: String, price: Double, url: String = "https://example.com/hotel") =
        ComparisonRow(
            source = source,
            title = title,
            price = price,
            currency = "EUR",
            url = url,
            capturedAt = clock,
        )

    @Test
    fun `the latest comparison keeps source and timestamp`() {
        val store = store()

        val saved = store.save("3 hotels in Rome", listOf(row("Booking", "Hotel A", 120.0)))

        assertNotNull(saved)
        val latest = store.latest()!!
        assertEquals("3 hotels in Rome", latest.goal)
        assertEquals("Booking", latest.rows.single().source)
        assertEquals(clock, latest.rows.single().capturedAt)
    }

    @Test
    fun `a row without a source or an http link is dropped`() {
        val store = store()

        store.save(
            "hotels",
            listOf(
                row("Booking", "Hotel A", 120.0),
                row("", "No source", 100.0),
                row("Hotels", "Bad link", 90.0, url = "javascript:alert(1)"),
                row("Hotels", "Negative", -1.0),
            ),
        )

        val rows = store.latest()!!.rows
        assertEquals(1, rows.size)
        assertEquals("Booking", rows.single().source)
    }

    @Test
    fun `the same offer is not duplicated`() {
        val store = store()

        store.save("hotels", listOf(row("Booking", "Hotel A", 120.0)))
        store.save("hotels", listOf(row("Booking", "Hotel A", 120.0)))

        assertEquals(1, store.latest()!!.rows.size)
    }

    @Test
    fun `the file carries no token text`() {
        val store = store()
        store.save("hotels", listOf(row("Booking", "Hotel A", 120.0)))

        val raw = File(folder, "comparisons.json").readText()

        assertTrue(raw.contains("Booking"))
        assertTrue(!raw.contains("token", ignoreCase = true))
    }

    @Test
    fun `an empty comparison is not stored`() {
        assertNull(store().save("hotels", emptyList()))
        assertNull(store().latest())
    }

    @Test
    fun `count follows save and clear`() {
        val store = store()

        store.save("hotels", listOf(row("Booking", "Hotel A", 120.0)))
        assertEquals(1, store.count())

        store.clear()
        assertEquals(0, store.count())
    }
}
