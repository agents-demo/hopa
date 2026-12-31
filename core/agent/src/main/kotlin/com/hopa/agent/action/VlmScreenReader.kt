package com.hopa.agent.action

import com.hopa.contracts.ports.ScreenReaderPort
import kotlinx.coroutines.delay

/**
 * Samples fresh screen frames and asks a VLM to read each one. The returned
 * report is raw perception evidence with timestamps; the decision policy (the
 * model) interprets the readings and decides what they mean. No regex or
 * app-specific filtering happens here.
 */
class VlmScreenReader(
    private val capture: suspend () -> ByteArray?,
    private val describe: suspend (image: ByteArray, question: String) -> String,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val now: () -> Long = { System.currentTimeMillis() },
) : ScreenReaderPort {
    override suspend fun readScreen(
        question: String,
        frames: Int,
        intervalMs: Int,
        waitForChange: Boolean,
        seedImage: ByteArray?,
    ): String {
        val count = frames.coerceIn(1, MAX_FRAMES)
        val gap = intervalMs.coerceIn(0, MAX_INTERVAL_MS)
        val first: ByteArray? = if (waitForChange && count > 1) {
            awaitMotion()
        } else {
            capture()
        }
        val firstFrame = first ?: return "Screen read failed: no screen frame was available."
        val samples = mutableListOf<Pair<Long, ByteArray>>()
        val started = now()
        samples.add(0L to firstFrame)
        var previous = firstFrame
        for (i in 1 until count) {
            if (gap > 0) sleeper(gap.toLong())
            val current = capture() ?: previous
            samples.add((now() - started).coerceAtLeast(0L) to current)
            previous = current
        }
        val lines = mutableListOf<String>()
        if (seedImage != null) {
            lines += "[before] ${readText(seedImage, question)}"
        }
        samples.forEach { (at, image) ->
            lines += "[${at} ms] ${readText(image, question)}"
        }
        val total = samples.size + if (seedImage != null) 1 else 0
        return "Screen read (VLM, $total frame(s)):\n" + lines.joinToString("\n")
    }

    private suspend fun readText(image: ByteArray, question: String): String =
        runCatching { describe(image, question) }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "NONE"

    /** Wait until two consecutive polls both differ, i.e. sustained motion. */
    private suspend fun awaitMotion(): ByteArray? {
        val deadline = now() + WAIT_FOR_CHANGE_MS
        var last = capture()
        var changes = 0
        while (last != null && now() < deadline) {
            sleeper(POLL_MS)
            val current = capture() ?: continue
            changes = if (!current.contentEquals(last)) changes + 1 else 0
            last = current
            if (changes >= MOTION_STREAK) break
        }
        return last
    }

    private companion object {
        const val MAX_FRAMES = 24
        const val MAX_INTERVAL_MS = 15_000
        const val WAIT_FOR_CHANGE_MS = 30_000L
        const val POLL_MS = 300L
        const val MOTION_STREAK = 2
    }
}
