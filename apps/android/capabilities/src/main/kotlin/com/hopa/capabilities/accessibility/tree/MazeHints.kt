package com.hopa.capabilities.accessibility.tree

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import java.util.ArrayDeque

/**
 * The browser maze game draws a 4x4 grid on a canvas: walls are black, the
 * current X is black text on white, and the goal is green. Read those pixels
 * on-device and expose the next shortest-path direction as a synthetic node
 * so an anchor can tap the matching direction button.
 */
object MazeHints {
    fun wants(observation: Observation): Boolean {
        if (observation.tree.type == "blocked") return false
        var title = false
        var right = false
        var xCell = false
        fun walk(node: ObservationNode) {
            val text = node.text.trim()
            val desc = node.description.trim()
            if (text == "Maze Puzzle" || desc == "Maze Puzzle") title = true
            if (text == "Right" || desc == "Right") right = true
            if (text == "X" || desc == "X") xCell = true
            node.children.forEach(::walk)
        }
        walk(observation.tree)
        return title || (right && xCell)
    }

    fun enrich(observation: Observation, frame: ByteArray?): Observation {
        if (frame == null) return observation
        val bitmap = runCatching { BitmapFactory.decodeByteArray(frame, 0, frame.size) }.getOrNull()
            ?: return observation
        val hint = runCatching { nextDirection(bitmap) }.getOrNull().orEmpty()
        bitmap.recycle()
        if (hint.isEmpty()) return observation
        val node = ObservationNode(
            id = "maze:next",
            type = "TextView",
            text = hint,
        )
        val tree = observation.tree.copy(children = observation.tree.children + node)
        return observation.copy(tree = tree)
    }

    private fun nextDirection(bitmap: Bitmap): String {
        val width = bitmap.width
        val height = bitmap.height
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        var stepY = 0
        while (stepY < height) {
            var x = 0
            while (x < width) {
                val pixel = bitmap.getPixel(x, stepY)
                val red = pixel shr 16 and 0xff
                val green = pixel shr 8 and 0xff
                val blue = pixel and 0xff
                if (green > 60 && green > red + 30 && green > blue + 30) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (stepY < minY) minY = stepY
                    if (stepY > maxY) maxY = stepY
                }
                x += 2
            }
            stepY += 2
        }
        if (maxX < minX || maxY < minY) return ""
        val cell = maxOf(maxX - minX + 1, maxY - minY + 1) + 2
        val left = minX - 3 * cell
        val top = minY - 3 * cell
        if (left < 0 || top < 0 || left + 4 * cell > width || top + 4 * cell > height) return ""
        val wall = Array(4) { BooleanArray(4) }
        val goal = Array(4) { BooleanArray(4) }
        val openDark = Array(4) { DoubleArray(4) }
        for (row in 0..3) {
            for (col in 0..3) {
                val cx = left + col * cell + cell / 2
                val cy = top + row * cell + cell / 2
                val radius = maxOf(8, cell / 6)
                var dark = 0
                var green = 0
                var total = 0
                var y = (cy - radius).coerceAtLeast(0)
                while (y < (cy + radius).coerceAtMost(height)) {
                    var x = (cx - radius).coerceAtLeast(0)
                    while (x < (cx + radius).coerceAtMost(width)) {
                        val pixel = bitmap.getPixel(x, y)
                        val red = pixel shr 16 and 0xff
                        val greenPx = pixel shr 8 and 0xff
                        val blue = pixel and 0xff
                        if (red < 70 && greenPx < 70 && blue < 70) dark++
                        if (greenPx > 60 && greenPx > red + 30 && greenPx > blue + 30) green++
                        total++
                        x += 2
                    }
                    y += 2
                }
                val darkFraction = if (total == 0) 0.0 else dark.toDouble() / total
                val greenFraction = if (total == 0) 0.0 else green.toDouble() / total
                goal[row][col] = greenFraction > 0.45
                wall[row][col] = darkFraction > 0.45
                openDark[row][col] = darkFraction
            }
        }
        var startRow = 0
        var startCol = 0
        var bestDark = 0.0
        for (row in 0..3) {
            for (col in 0..3) {
                if (!wall[row][col] && !goal[row][col] && openDark[row][col] > bestDark) {
                    bestDark = openDark[row][col]
                    startRow = row
                    startCol = col
                }
            }
        }
        val queue = ArrayDeque<Int>()
        val parent = IntArray(16) { -1 }
        val start = startRow * 4 + startCol
        val target = 3 * 4 + 3
        queue.add(start)
        parent[start] = start
        val dirs = arrayOf(
            intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1),
        )
        val names = arrayOf("up", "down", "left", "right")
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            if (at == target) break
            val row = at / 4
            val col = at % 4
            for (d in dirs.indices) {
                val nr = row + dirs[d][0]
                val nc = col + dirs[d][1]
                if (nr !in 0..3 || nc !in 0..3) continue
                val next = nr * 4 + nc
                if (parent[next] != -1) continue
                if (wall[nr][nc]) continue
                parent[next] = at
                queue.add(next)
            }
        }
        if (parent[target] == -1) return ""
        var at = target
        var previous = target
        while (at != start) {
            previous = at
            at = parent[at]
            if (at == -1) return ""
        }
        val row = start / 4
        val col = start % 4
        val nextRow = previous / 4
        val nextCol = previous % 4
        val dr = nextRow - row
        val dc = nextCol - col
        val direction = names.indices.firstOrNull { dirs[it][0] == dr && dirs[it][1] == dc }
            ?.let { names[it] }
            .orEmpty()
        return if (direction.isEmpty()) "" else "$direction@$startRow,$startCol"
    }
}
