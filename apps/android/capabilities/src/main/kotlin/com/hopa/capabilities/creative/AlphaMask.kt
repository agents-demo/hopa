package com.hopa.capabilities.creative

import kotlin.math.max
import kotlin.math.min

/**
 * Small, allocation-light operations on an 8-bit alpha mask (one byte per
 * pixel, 0 = background, 255 = subject). Kept free of Android types so the
 * matte tuning is testable on the host.
 */
object AlphaMask {
    fun coverage(mask: ByteArray, threshold: Int = 8): Float {
        if (mask.isEmpty()) return 0f
        var sum = 0L
        for (value in mask) sum += value.toInt() and 0xFF
        return (sum.toFloat() / mask.size) / 255f
    }

    /** Tight bounds of everything above [threshold], or null when empty. */
    fun bounds(mask: ByteArray, width: Int, height: Int, threshold: Int = 8): IntRect? {
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if ((mask[row + x].toInt() and 0xFF) <= threshold) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right < left || bottom < top) return null
        return IntRect(left, top, right + 1, bottom + 1)
    }

    /** Separable box minimum: shrinks the subject by [radius] pixels. */
    fun erode(mask: ByteArray, width: Int, height: Int, radius: Int): ByteArray =
        if (radius <= 0) mask.copyOf() else rank(mask, width, height, radius, minimum = true)

    /** Separable box maximum: grows the subject by [radius] pixels. */
    fun dilate(mask: ByteArray, width: Int, height: Int, radius: Int): ByteArray =
        if (radius <= 0) mask.copyOf() else rank(mask, width, height, radius, minimum = false)

    /**
     * 0/128/255 trimap from a hard mask: sure background, unknown band,
     * sure subject. Alpha matting only needs to solve the band.
     */
    fun trimap(
        mask: ByteArray,
        width: Int,
        height: Int,
        bandRadius: Int = 3,
    ): ByteArray {
        val grown = dilate(mask, width, height, bandRadius)
        val shrunk = erode(mask, width, height, bandRadius)
        return ByteArray(mask.size) { index ->
            val outside = (grown[index].toInt() and 0xFF) < 8
            val inside = (shrunk[index].toInt() and 0xFF) > 247
            when {
                inside -> 255.toByte()
                outside -> 0
                else -> 128.toByte()
            }
        }
    }

    /** Zeroes a filled circle; used by the freehand eraser. */
    fun eraseCircle(
        mask: ByteArray,
        width: Int,
        height: Int,
        centreX: Int,
        centreY: Int,
        radius: Int,
    ): ByteArray {
        if (radius <= 0) return mask
        val out = mask.copyOf()
        val r2 = radius * radius
        val minY = (centreY - radius).coerceAtLeast(0)
        val maxY = (centreY + radius).coerceAtMost(height - 1)
        val minX = (centreX - radius).coerceAtLeast(0)
        val maxX = (centreX + radius).coerceAtMost(width - 1)
        for (y in minY..maxY) {
            val dy = y - centreY
            for (x in minX..maxX) {
                val dx = x - centreX
                if (dx * dx + dy * dy <= r2) out[y * width + x] = 0
            }
        }
        return out
    }

    /**
     * Clears the connected blob under the seed, so a tap removes one leftover
     * without touching the product.
     */
    fun eraseComponent(
        mask: ByteArray,
        width: Int,
        height: Int,
        seedX: Int,
        seedY: Int,
        threshold: Int = 32,
    ): ByteArray {
        if (seedX !in 0 until width || seedY !in 0 until height) return mask
        val out = mask.copyOf()
        val start = seedY * width + seedX
        if ((out[start].toInt() and 0xFF) < threshold) return out
        val seen = BooleanArray(out.size)
        val queue = IntArray(out.size)
        var head = 0
        var tail = 0
        queue[tail++] = start
        seen[start] = true
        while (head < tail) {
            val index = queue[head++]
            out[index] = 0
            val x = index % width
            val y = index / width
            if (x > 0) visit(index - 1, out, seen, queue, tail, threshold)?.let { tail = it }
            if (x < width - 1) visit(index + 1, out, seen, queue, tail, threshold)?.let { tail = it }
            if (y > 0) visit(index - width, out, seen, queue, tail, threshold)?.let { tail = it }
            if (y < height - 1) visit(index + width, out, seen, queue, tail, threshold)?.let { tail = it }
        }
        return out
    }

    /**
     * Keeps the blob nearest the middle of the frame. A desk shot has more
     * "subject" than the product — a monitor edge, a cable — and the biggest
     * blob is often the wrong one, so area only breaks ties.
     */
    fun keepMostCentral(mask: ByteArray, width: Int, height: Int, threshold: Int = 128): ByteArray {
        val seen = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var bestStart = -1
        var bestScore = -1f
        val centreX = width / 2f
        val centreY = height / 2f
        val maxDistance = kotlin.math.hypot(centreX, centreY).coerceAtLeast(1f)
        for (start in mask.indices) {
            if (seen[start]) continue
            if ((mask[start].toInt() and 0xFF) < threshold) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var size = 0
            var sumX = 0L
            var sumY = 0L
            while (head < tail) {
                val index = queue[head++]
                size++
                sumX += index % width
                sumY += index / width
                val x = index % width
                val y = index / width
                if (x > 0) visit(index - 1, mask, seen, queue, tail, threshold)?.let { tail = it }
                if (x < width - 1) visit(index + 1, mask, seen, queue, tail, threshold)?.let { tail = it }
                if (y > 0) visit(index - width, mask, seen, queue, tail, threshold)?.let { tail = it }
                if (y < height - 1) visit(index + width, mask, seen, queue, tail, threshold)?.let { tail = it }
            }
            val dX = sumX / size - centreX
            val dY = sumY / size - centreY
            val distance = kotlin.math.hypot(dX, dY) / maxDistance
            // Centrality dominates, area only separates blobs at the same place.
            val score = (1f - distance) * 2f + (size.toFloat() / mask.size).coerceAtMost(1f)
            if (score > bestScore) {
                bestScore = score
                bestStart = start
            }
        }
        if (bestStart < 0) return ByteArray(mask.size)
        val keep = BooleanArray(mask.size)
        var head = 0
        var tail = 0
        queue[tail++] = bestStart
        keep[bestStart] = true
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            if (x > 0) visit(index - 1, mask, keep, queue, tail, threshold)?.let { tail = it }
            if (x < width - 1) visit(index + 1, mask, keep, queue, tail, threshold)?.let { tail = it }
            if (y > 0) visit(index - width, mask, keep, queue, tail, threshold)?.let { tail = it }
            if (y < height - 1) visit(index + width, mask, keep, queue, tail, threshold)?.let { tail = it }
        }
        return ByteArray(mask.size) { index -> if (keep[index]) mask[index] else 0 }
    }

    /**
     * Removes everything except the largest connected blob. Product shots get
     * a stray window corner or a cable end far more often than they get two
     * real subjects.
     */
    fun keepLargest(mask: ByteArray, width: Int, height: Int, threshold: Int = 128): ByteArray {
        val seen = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var bestStart = -1
        var bestSize = 0
        for (start in mask.indices) {
            if (seen[start]) continue
            if ((mask[start].toInt() and 0xFF) < threshold) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var size = 0
            while (head < tail) {
                val index = queue[head++]
                size++
                val x = index % width
                val y = index / width
                if (x > 0) visit(index - 1, mask, seen, queue, tail, threshold)?.let { tail = it }
                if (x < width - 1) visit(index + 1, mask, seen, queue, tail, threshold)?.let { tail = it }
                if (y > 0) visit(index - width, mask, seen, queue, tail, threshold)?.let { tail = it }
                if (y < height - 1) visit(index + width, mask, seen, queue, tail, threshold)?.let { tail = it }
            }
            if (size > bestSize) {
                bestSize = size
                bestStart = start
            }
        }
        if (bestStart < 0) return ByteArray(mask.size)
        // Second pass over the winner only: mark its blob, clear the rest.
        val keep = BooleanArray(mask.size)
        var head = 0
        var tail = 0
        queue[tail++] = bestStart
        keep[bestStart] = true
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            if (x > 0) visit(index - 1, mask, keep, queue, tail, threshold)?.let { tail = it }
            if (x < width - 1) visit(index + 1, mask, keep, queue, tail, threshold)?.let { tail = it }
            if (y > 0) visit(index - width, mask, keep, queue, tail, threshold)?.let { tail = it }
            if (y < height - 1) visit(index + width, mask, keep, queue, tail, threshold)?.let { tail = it }
        }
        return ByteArray(mask.size) { index -> if (keep[index]) mask[index] else 0 }
    }

    /** One-pixel feather: a box blur on the band, which hides the sticker edge. */
    fun feather(mask: ByteArray, width: Int, height: Int, radius: Int = 1): ByteArray {
        if (radius <= 0) return mask.copyOf()
        val horizontal = ByteArray(mask.size)
        for (y in 0 until height) {
            val row = y * width
            var sum = 0
            var count = 0
            for (x in -radius..radius) {
                val index = row + x.coerceIn(0, width - 1)
                sum += mask[index].toInt() and 0xFF
                count++
            }
            for (x in 0 until width) {
                horizontal[row + x] = (sum / count).toByte()
                val leaving = row + (x - radius).coerceIn(0, width - 1)
                val entering = row + (x + radius + 1).coerceIn(0, width - 1)
                sum += (mask[entering].toInt() and 0xFF) - (mask[leaving].toInt() and 0xFF)
            }
        }
        val out = ByteArray(mask.size)
        for (x in 0 until width) {
            var sum = 0
            var count = 0
            for (y in -radius..radius) {
                sum += horizontal[y.coerceIn(0, height - 1) * width + x].toInt() and 0xFF
                count++
            }
            for (y in 0 until height) {
                out[y * width + x] = (sum / count).toByte()
                val leaving = (y - radius).coerceIn(0, height - 1) * width + x
                val entering = (y + radius + 1).coerceIn(0, height - 1) * width + x
                sum += (horizontal[entering].toInt() and 0xFF) -
                    (horizontal[leaving].toInt() and 0xFF)
            }
        }
        return out
    }

    private fun rank(
        mask: ByteArray,
        width: Int,
        height: Int,
        radius: Int,
        minimum: Boolean,
    ): ByteArray {
        val horizontal = ByteArray(mask.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var value = if (minimum) 255 else 0
                for (dx in -radius..radius) {
                    val sample = mask[row + (x + dx).coerceIn(0, width - 1)].toInt() and 0xFF
                    value = if (minimum) min(value, sample) else max(value, sample)
                }
                horizontal[row + x] = value.toByte()
            }
        }
        val out = ByteArray(mask.size)
        for (x in 0 until width) {
            for (y in 0 until height) {
                var value = if (minimum) 255 else 0
                for (dy in -radius..radius) {
                    val sample = horizontal[(y + dy).coerceIn(0, height - 1) * width + x].toInt() and 0xFF
                    value = if (minimum) min(value, sample) else max(value, sample)
                }
                out[y * width + x] = value.toByte()
            }
        }
        return out
    }

    /** Enqueue helper shared by the two flood fills. */
    private inline fun visit(
        index: Int,
        mask: ByteArray,
        seen: BooleanArray,
        queue: IntArray,
        tail: Int,
        threshold: Int,
    ): Int? {
        if (seen[index]) return null
        if ((mask[index].toInt() and 0xFF) < threshold) return null
        seen[index] = true
        queue[tail] = index
        return tail + 1
    }
}
