package com.hopa.agent.action

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ComparisonPayloadTest {
    private val now = 1_700_000_000_000L

    @Test
    fun `valid rows are parsed with every field`() {
        val text = """
            {"rows":[
              {"source":"Booking","title":"Hotel A","price":120.5,"currency":"EUR",
               "availability":"free cancel","url":"https://booking.example/a",
               "capturedAt":1700000000001}
            ]}
        """.trimIndent()

        val rows = ComparisonPayload.parse(text, now)

        assertEquals(1, rows.size)
        val row = rows.single()
        assertEquals("Booking", row.source)
        assertEquals("Hotel A", row.title)
        assertEquals(120.5, row.price)
        assertEquals("EUR", row.currency)
        assertEquals("free cancel", row.availability)
        assertEquals("https://booking.example/a", row.url)
        assertEquals(1_700_000_000_001L, row.capturedAt)
    }

    @Test
    fun `an invalid link or price is dropped`() {
        val text = """
            {"rows":[
              {"source":"A","title":"ok","price":10,"currency":"EUR",
               "url":"https://a.example/x","capturedAt":1},
              {"source":"B","title":"js","price":10,"currency":"EUR",
               "url":"javascript:alert(1)","capturedAt":1},
              {"source":"C","title":"neg","price":-1,"currency":"EUR",
               "url":"https://c.example/x","capturedAt":1},
              {"source":"D","title":"no price","currency":"EUR",
               "url":"https://d.example/x","capturedAt":1}
            ]}
        """.trimIndent()

        val rows = ComparisonPayload.parse(text, now)

        assertEquals(listOf("A"), rows.map { it.source })
    }

    @Test
    fun `a row without a time gets the current time`() {
        val text = """
            {"rows":[{"source":"A","title":"ok","price":10,"currency":"EUR",
             "url":"https://a.example/x"}]}
        """.trimIndent()

        assertEquals(now, ComparisonPayload.parse(text, now).single().capturedAt)
    }

    @Test
    fun `empty or broken input parses to no rows`() {
        assertTrue(ComparisonPayload.parse("", now).isEmpty())
        assertTrue(ComparisonPayload.parse("not json", now).isEmpty())
        assertTrue(ComparisonPayload.parse("""{"rows":[]}""", now).isEmpty())
    }
}
