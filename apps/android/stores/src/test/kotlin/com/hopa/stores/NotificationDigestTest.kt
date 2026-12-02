package com.hopa.stores

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.ZoneOffset

class NotificationDigestTest {
    @TempDir
    lateinit var folder: File

    private var clock = 1_700_000_000_000L

    private fun digest(): NotificationDigest = NotificationDigest(
        file = File(folder, "notifications.json"),
        now = { clock },
        zone = ZoneOffset.UTC,
    )

    @Test
    fun `an opted-in notification lands in today's digest`() {
        val digest = digest()

        digest.record("com.example.chat", "Chat", "Ann: hello", clock, listOf("Reply", "Mark read"))

        val entry = digest.today().single()
        assertEquals("com.example.chat", entry.packageName)
        assertEquals("Chat", entry.app)
        assertEquals("Ann: hello", entry.title)
        assertEquals(listOf("Reply", "Mark read"), entry.actions)
    }

    @Test
    fun `yesterday is dropped on the next day`() {
        val digest = digest()
        digest.record("com.example.chat", "Chat", "Old", clock)

        clock += 2L * 24 * 60 * 60 * 1000

        assertTrue(digest.today().isEmpty())
    }

    @Test
    fun `the same notification replaces its row`() {
        val digest = digest()
        digest.record("com.example.chat", "Chat", "First", clock)
        digest.record("com.example.chat", "Chat", "Edited", clock)

        assertEquals("Edited", digest.today().single().title)
    }

    @Test
    fun `clearing works for one row and for the whole day`() {
        val digest = digest()
        digest.record("com.example.chat", "Chat", "One", clock)
        digest.record("com.example.mail", "Mail", "Two", clock + 1_000)

        digest.clearOne(clock)
        assertEquals("Mail", digest.today().single().app)

        digest.clear()
        assertTrue(digest.today().isEmpty())
    }

    @Test
    fun `a blank title is not stored`() {
        val digest = digest()

        digest.record("com.example.chat", "Chat", "  ", clock)

        assertTrue(digest.today().isEmpty())
    }
}
