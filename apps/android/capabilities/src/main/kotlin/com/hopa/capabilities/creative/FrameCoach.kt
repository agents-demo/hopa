package com.hopa.capabilities.creative

import kotlin.math.abs

/**
 * Turns a luma plane into a score and a single hint. Pure on purpose: the
 * camera calls it on a downscaled frame, the tests call it on arrays.
 */
object FrameCoach {
    /** Builds a luma plane (0..255) from packed ARGB pixels. */
    fun lumaPlane(argb: IntArray): IntArray = IntArray(argb.size) { index ->
        val pixel = argb[index]
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        (r * 77 + g * 151 + b * 28) shr 8
    }

    fun analyze(
        luma: IntArray,
        width: Int,
        height: Int,
        subject: IntRect? = null,
    ): FrameScore {
        require(width > 2 && height > 2) { "frame too small" }
        require(luma.size >= width * height) { "luma plane is smaller than the frame" }

        var sum = 0L
        var dark = 0
        var bright = 0
        for (index in 0 until width * height) {
            val value = luma[index]
            sum += value
            if (value < 10) dark++
            if (value > 245) bright++
        }
        val total = width * height
        val mean = (sum / total).toInt()

        // Exposure: clipping at either end is what ruins a product shot; a
        // slightly dark frame is still recoverable. A very dark or very bright
        // average is penalised even when nothing is technically clipped, which
        // is exactly the "20/255" case a lamp-less room produces.
        val clipped = (dark + bright).toFloat() / total
        val comfort = when {
            mean < 40 -> mean / 40f
            mean > 240 -> (255 - mean) / 15f
            else -> 1f
        }.coerceIn(0f, 1f)
        val exposure = ((1f - clipped * 2.5f) * comfort).coerceIn(0f, 1f)

        // Sharpness: variance of the 4-neighbour Laplacian, normalised by size.
        var lapSum = 0.0
        var lapSquare = 0.0
        var counted = 0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val centre = luma[y * width + x]
                val lap = (
                    luma[(y - 1) * width + x] + luma[(y + 1) * width + x] +
                        luma[y * width + x - 1] + luma[y * width + x + 1] - 4 * centre
                    ).toFloat()
                lapSum += lap
                lapSquare += lap * lap
                counted++
            }
        }
        val lapMean = lapSum / counted
        val variance = (lapSquare / counted - lapMean * lapMean).toFloat()
        // Log-ish curve: a sharp 1080p frame lands around 0.35-0.6 here.
        val sharpness = (variance / (variance + 900f)).coerceIn(0f, 1f)

        // Clutter: edges outside the subject box, as a share of that area.
        val box = subject ?: IntRect(width / 4, height / 4, width * 3 / 4, height * 3 / 4)
        var outsideEdges = 0
        var outsidePixels = 0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                if (box.contains(x, y)) continue
                outsidePixels++
                val dx = abs(luma[y * width + x + 1] - luma[y * width + x - 1])
                val dy = abs(luma[(y + 1) * width + x] - luma[(y - 1) * width + x])
                if (dx + dy > 60) outsideEdges++
            }
        }
        val clutter = if (outsidePixels == 0) 0f else {
            (outsideEdges.toFloat() / outsidePixels * 4f).coerceIn(0f, 1f)
        }

        val fill = if (subject == null) {
            // Without a subject box, assume the middle 50% is the object; the
            // camera path always passes a real box.
            0.5f
        } else {
            (subject.area.toFloat() / total).coerceIn(0f, 1f)
        }

        return FrameScore(
            sharpness = sharpness,
            exposure = exposure,
            fill = fill,
            clutter = clutter,
            meanLuma = mean,
        )
    }

    /**
     * A rough subject box for the coaching: the border supplies the background
     * colour, and everything that differs from it is the object. A box that
     * spans the frame is not a subject but a busy scene, so it is reported as
     * unknown instead of producing a false "move back" hint.
     */
    fun subjectBox(luma: IntArray, width: Int, height: Int, threshold: Int = 28): IntRect? {
        if (width < 4 || height < 4) return null
        val edge = ArrayList<Int>(2 * (width + height))
        for (x in 0 until width) {
            edge += luma[x]
            edge += luma[(height - 1) * width + x]
        }
        for (y in 0 until height) {
            edge += luma[y * width]
            edge += luma[y * width + width - 1]
        }
        edge.sort()
        val background = edge[edge.size / 2]
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (abs(luma[y * width + x] - background) <= threshold) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right < left || bottom < top) return null
        val box = IntRect(left, top, right + 1, bottom + 1)
        val coversFrame = box.width > width * 0.9f && box.height > height * 0.9f
        return if (coversFrame) null else box
    }

    /**
     * One hint, in the order that actually helps: a blurred frame cannot be
     * fixed by moving closer, and a busy background matters less than a
     * missing subject.
     */
    fun hint(score: FrameScore, thresholds: CoachingThresholds = CoachingThresholds.DEFAULT): CoachingHint {
        if (score.sharpness < thresholds.minSharpness) return CoachingHint.HOLD_STILL
        if (score.meanLuma < 45 || score.exposure < thresholds.minExposure) {
            return if (score.meanLuma < 45) CoachingHint.TOO_DARK else CoachingHint.BLOWN
        }
        if (score.fill < thresholds.minFill) return CoachingHint.TOO_FAR
        if (score.fill > thresholds.maxFill) return CoachingHint.TOO_CLOSE
        if (score.clutter > thresholds.maxClutter) return CoachingHint.BUSY_BACKGROUND
        return CoachingHint.GOOD
    }

    /** The words under the viewfinder. Short on purpose: it is a hint, not a lesson. */
    fun text(hint: CoachingHint): String = when (hint) {
        CoachingHint.GOOD -> "Looks good"
        CoachingHint.HOLD_STILL -> "Hold steady"
        CoachingHint.TOO_DARK -> "Too dark - move to a light"
        CoachingHint.BLOWN -> "Too bright - step out of the glare"
        CoachingHint.TOO_FAR -> "Move closer"
        CoachingHint.TOO_CLOSE -> "Move back a little"
        CoachingHint.BUSY_BACKGROUND -> "A plainer surface photographs better"
    }
}
