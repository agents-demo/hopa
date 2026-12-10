package com.hopa.capabilities.creative

import kotlin.math.max
import kotlin.math.min

/** One frame's numbers, all in 0..1 unless stated otherwise. */
data class FrameScore(
    /** Edge energy: high means sharp, low means blurred or flat. */
    val sharpness: Float,
    /** 1 when most pixels sit in the midtones, 0 when clipped. */
    val exposure: Float,
    /** How much of the frame the subject occupies, 0..1. */
    val fill: Float,
    /** Edge energy outside the subject: a busy background scores high. */
    val clutter: Float,
    /** Average luma, 0..255, for hints that need the raw number. */
    val meanLuma: Int,
)

/** What the person should do about the current frame. */
enum class CoachingHint {
    GOOD,
    HOLD_STILL,
    TOO_DARK,
    BLOWN,
    TOO_FAR,
    TOO_CLOSE,
    BUSY_BACKGROUND,
}

/**
 * Thresholds in one place so a real shoot tunes them once instead of hunting
 * through the camera code. The defaults come from the Phase-0 object set and
 * are expected to move after the first 30 objects.
 */
data class CoachingThresholds(
    val minSharpness: Float = 0.16f,
    val minExposure: Float = 0.35f,
    val minFill: Float = 0.18f,
    val maxFill: Float = 0.92f,
    val maxClutter: Float = 0.55f,
) {
    companion object {
        val DEFAULT = CoachingThresholds()
    }
}

/** A plain rectangle so the analyser stays free of Android types. */
data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = max(0, right - left)
    val height: Int get() = max(0, bottom - top)
    val area: Int get() = width * height

    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom

    fun clamp(width: Int, height: Int): IntRect = IntRect(
        left.coerceIn(0, width),
        top.coerceIn(0, height),
        right.coerceIn(0, width),
        bottom.coerceIn(0, height),
    )

    /** Grows by [fraction] of the frame, so a tight detection still coaches sensibly. */
    fun grow(fraction: Float, width: Int, height: Int): IntRect {
        val dx = (this.width * fraction).toInt()
        val dy = (this.height * fraction).toInt()
        return IntRect(left - dx, top - dy, right + dx, bottom + dy)
            .clamp(width, height)
    }

    fun shrink(fraction: Float): IntRect {
        val dx = (width * fraction).toInt()
        val dy = (height * fraction).toInt()
        return IntRect(
            left + dx,
            top + dy,
            max(left + dx + 1, right - dx),
            max(top + dy + 1, bottom - dy),
        )
    }

    companion object {
        fun of(left: Int, top: Int, width: Int, height: Int): IntRect =
            IntRect(left, top, left + width, top + height)

        fun full(width: Int, height: Int): IntRect = IntRect(0, 0, width, height)

        fun union(a: IntRect, b: IntRect): IntRect = IntRect(
            min(a.left, b.left),
            min(a.top, b.top),
            max(a.right, b.right),
            max(a.bottom, b.bottom),
        )
    }
}
