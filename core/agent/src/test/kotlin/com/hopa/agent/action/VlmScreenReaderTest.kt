package com.hopa.agent.action

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VlmScreenReaderTest {
    @Test
    fun samples_frames_and_reports_timestamps() = runBlocking {
        val frames = ArrayDeque(listOf("one".toByteArray(), "two".toByteArray(), "three".toByteArray()))
        var clock = 0L
        val reader = VlmScreenReader(
            capture = { frames.removeFirst() },
            describe = { image, _ -> "text:" + image.decodeToString() },
            sleeper = { clock += it },
            now = { clock },
        )

        val report = reader.readScreen("read the caption", frames = 3, intervalMs = 3000, waitForChange = false)

        assertEquals(
            "Screen read (VLM, 3 frame(s)):\n[0 ms] text:one\n[3000 ms] text:two\n[6000 ms] text:three",
            report,
        )
    }

    @Test
    fun wait_for_change_skips_a_static_screen_and_starts_when_motion_is_sustained() = runBlocking {
        val sequence = ArrayDeque(
            listOf(
                "old", "old", "old", "old", "old", "old",
                "moving-1", "moving-2", "moving-3", "moving-4",
            ).map { it.toByteArray() },
        )
        var clock = 0L
        val reader = VlmScreenReader(
            capture = { sequence.removeFirst() },
            describe = { image, _ -> image.decodeToString() },
            sleeper = { clock += it },
            now = { clock },
        )

        val report = reader.readScreen("watch the video", frames = 3, intervalMs = 2000, waitForChange = true)

        assertTrue(report.contains("[0 ms] moving-2"), report)
        assertTrue(report.contains("moving-3"), report)
        assertFalse(report.contains("old"), report)
        assertFalse(report.contains("moving-1"), report)
    }

    @Test
    fun includes_the_decision_frame_before_the_live_samples() = runBlocking {
        val reader = VlmScreenReader(
            capture = { "live".toByteArray() },
            describe = { image, _ -> image.decodeToString() },
            sleeper = { },
            now = { 0L },
        )

        val report = reader.readScreen(
            question = "read",
            frames = 1,
            intervalMs = 0,
            waitForChange = false,
            seedImage = "decision".toByteArray(),
        )

        assertEquals(
            "Screen read (VLM, 2 frame(s)):\n[before] decision\n[0 ms] live",
            report,
        )
    }

    @Test
    fun reports_missing_frames_instead_of_inventing_text() = runBlocking {
        val reader = VlmScreenReader(
            capture = { null },
            describe = { _, _ -> "should not run" },
            sleeper = { },
            now = { 0L },
        )

        val report = reader.readScreen("read", frames = 1, intervalMs = 0, waitForChange = false)

        assertTrue(report.contains("no screen frame"), report)
    }
}
