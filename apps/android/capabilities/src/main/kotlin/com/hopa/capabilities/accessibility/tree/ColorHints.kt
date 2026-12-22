package com.hopa.capabilities.accessibility.tree

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Accessibility exposes a colour swatch or palette button as an empty control:
 * no text, no description, only a rectangle and a fill colour. Read that colour
 * from the same frame the screen already uses, so a text model can tell a red
 * button from a green one. The screenshot never leaves the phone.
 */
object ColorHints {
    fun wants(observation: Observation): Boolean {
        if (observation.tree.type == "blocked") return false
        val screen = observation.screenSize
        var unlabelledButtons = 0
        var swatchText = false
        fun walk(node: ObservationNode) {
            val bounds = node.bounds
            if (bounds != null && bounds.size == 4) {
                val width = bounds[2] - bounds[0]
                val height = bounds[3] - bounds[1]
                val area = width * height
                val screenArea = max(1, screen.width * screen.height)
                val blank = node.text.isBlank() && node.description.isBlank()
                if (blank && node.clickable && width >= 20 && height >= 20 &&
                    area in 400..(screenArea / 20)
                ) {
                    unlabelledButtons += 1
                }
                if (blank && node.type.contains("TextView", ignoreCase = true) &&
                    width >= 240 && height >= 40 && area < screenArea / 6
                ) {
                    swatchText = true
                }
            }
            for (child in node.children) walk(child)
        }
        walk(observation.tree)
        return unlabelledButtons >= 12 || swatchText
    }

    fun enrich(observation: Observation, frame: ByteArray?): Observation {
        if (frame == null) return observation
        val bitmap = runCatching { BitmapFactory.decodeByteArray(frame, 0, frame.size) }.getOrNull()
            ?: return observation
        if (bitmap.width <= 0 || bitmap.height <= 0) return observation
        val screen = observation.screenSize
        val tree = update(observation.tree, bitmap, screen)
        return observation.copy(tree = tree)
    }

    private fun update(node: ObservationNode, bitmap: Bitmap, screen: ScreenSize): ObservationNode {
        val bounds = node.bounds
        var node2 = node
        if (bounds != null && bounds.size == 4 && node.text.isBlank() && node.description.isBlank()) {
            val left = bounds[0].coerceIn(0, bitmap.width - 1)
            val top = bounds[1].coerceIn(0, bitmap.height - 1)
            val right = bounds[2].coerceIn(left + 1, bitmap.width)
            val bottom = bounds[3].coerceIn(top + 1, bitmap.height)
            val width = right - left
            val height = bottom - top
            val area = width * height
            val screenArea = max(1, screen.width * screen.height)
            if (node.clickable && width >= 20 && height >= 20 && area in 400..(screenArea / 20)) {
                uniformColor(bitmap, left, top, right, bottom)?.let { rgb ->
                    node2 = node.copy(description = "color ${hex(rgb)}")
                }
            } else if (node.type.contains("TextView", ignoreCase = true) &&
                width >= 240 && height >= 40 && area < screenArea / 6
            ) {
                val colors = horizontalSwatches(bitmap, left, top, right, bottom)
                if (colors.size in 2..8) {
                    node2 = node.copy(description = "colors " + colors.joinToString(", ") { hex(it) })
                }
            } else if (node.clickable && node.type.contains("Image", ignoreCase = true) &&
                width >= 200 && height >= 200 &&
                width.toFloat() / height in 0.5f..2.0f
            ) {
                val lines = canvasLineBands(bitmap, left, top, right, bottom)
                node2 = node.copy(
                    description = if (lines == 0) "canvas blank" else "canvas lines $lines",
                )
            }
        }
        if (node.children.isEmpty()) return node2
        val children = node.children.map { update(it, bitmap, screen) }
        return node2.copy(children = children)
    }

    private fun uniformColor(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): Triple<Int, Int, Int>? {
        val insetX = max(1, (right - left) / 5)
        val insetY = max(1, (bottom - top) / 5)
        val l = min(right - 1, left + insetX)
        val t = min(bottom - 1, top + insetY)
        val r = max(l + 1, right - insetX)
        val b = max(t + 1, bottom - insetY)
        val points = mutableListOf<Triple<Int, Int, Int>>()
        val steps = 4
        for (iy in 0 until steps) {
            for (ix in 0 until steps) {
                val x = l + (r - l - 1) * ix / max(1, steps - 1)
                val y = t + (b - t - 1) * iy / max(1, steps - 1)
                val pixel = bitmap.getPixel(x, y)
                points += Triple((pixel shr 16) and 0xff, (pixel shr 8) and 0xff, pixel and 0xff)
            }
        }
        val median = median(points)
        val spread = points.maxOf { p ->
            max(abs(p.first - median.first), max(abs(p.second - median.second), abs(p.third - median.third)))
        }
        return if (spread <= 24) median else null
    }

    /**
     * The canvas backing store is 300x300 but it is drawn scaled on screen, so
     * a one-pixel stroke is interpolated into a thinner, blended line and loses
     * its exact hex value. Report the drawn bands instead of guessing colours:
     * the palette buttons remain exact, and the line count shows progress.
     */
    private fun canvasLineBands(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): Int {
        val inset = 4
        val l = (left + inset).coerceAtLeast(0)
        val t = (top + inset).coerceAtLeast(0)
        val r = (right - inset).coerceAtMost(bitmap.width)
        val b = (bottom - inset).coerceAtMost(bitmap.height)
        if (r <= l || b <= t) return 0
        var bands = 0
        var inBand = false
        var gap = 0
        for (y in t until b) {
            var inked = false
            var x = l
            while (x < r) {
                val pixel = bitmap.getPixel(x, y)
                val red = (pixel shr 16) and 0xff
                val green = (pixel shr 8) and 0xff
                val blue = pixel and 0xff
                if (255 - red + 255 - green + 255 - blue >= 90) {
                    inked = true
                    break
                }
                x += 2
            }
            if (inked) {
                if (!inBand) {
                    if (!inBand || gap > 12) bands += 1
                    inBand = true
                }
                gap = 0
            } else if (inBand) {
                gap += 1
                if (gap > 12) {
                    inBand = false
                    gap = 0
                }
            }
        }
        return bands
    }

    private fun horizontalSwatches(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): List<Triple<Int, Int, Int>> {
        val background = median(
            listOf(
                rgb(bitmap.getPixel(left, top)),
                rgb(bitmap.getPixel(right - 1, top)),
                rgb(bitmap.getPixel(left, bottom - 1)),
                rgb(bitmap.getPixel(right - 1, bottom - 1)),
            ),
        )
        val height = bottom - top
        val columns = BooleanArray(right - left)
        val samples = Array<Triple<Int, Int, Int>?>(right - left) { null }
        for (x in left until right) {
            val pixels = mutableListOf<Triple<Int, Int, Int>>()
            val yStep = max(2, height / 24)
            var y = top + yStep / 2
            while (y < bottom) {
                val p = rgb(bitmap.getPixel(x, y))
                if (distance(p, background) > 36) pixels += p
                y += yStep
            }
            if (pixels.size >= max(2, height / yStep / 6)) {
                columns[x - left] = true
                samples[x - left] = median(pixels)
            }
        }
        val groups = mutableListOf<Pair<Int, Int>>()
        var start = -1
        var gap = 0
        for (i in columns.indices) {
            if (columns[i]) {
                if (start < 0) start = i
                gap = 0
            } else if (start >= 0) {
                gap += 1
                if (gap > 24) {
                    if (i - gap - start >= 10) groups += start to (i - gap)
                    start = -1
                    gap = 0
                }
            }
        }
        if (start >= 0) {
            val end = columns.indexOfLast { it } + 1
            if (end - start >= 10) groups += start to end
        }
        return groups.take(8).mapNotNull { (a, b) ->
            val centerStart = a + (b - a) / 4
            val centerEnd = max(centerStart + 1, b - (b - a) / 4)
            val picked = (centerStart until centerEnd).mapNotNull { samples[it] }
            if (picked.isEmpty()) null else median(picked)
        }
    }

    private fun rgb(pixel: Int): Triple<Int, Int, Int> =
        Triple((pixel shr 16) and 0xff, (pixel shr 8) and 0xff, pixel and 0xff)

    private fun median(points: List<Triple<Int, Int, Int>>): Triple<Int, Int, Int> {
        val reds = points.map { it.first }.sorted()
        val greens = points.map { it.second }.sorted()
        val blues = points.map { it.third }.sorted()
        val middle = points.size / 2
        return Triple(reds[middle], greens[middle], blues[middle])
    }

    private fun distance(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>): Int =
        abs(a.first - b.first) + abs(a.second - b.second) + abs(a.third - b.third)

    private fun hex(rgb: Triple<Int, Int, Int>): String =
        "#%02x%02x%02x".format(rgb.first, rgb.second, rgb.third)
}
