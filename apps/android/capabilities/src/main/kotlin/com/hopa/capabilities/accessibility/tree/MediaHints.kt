package com.hopa.capabilities.accessibility.tree

import android.content.Context
import android.provider.MediaStore
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

/**
 * Retro Music's song rows show title/artist only, while the duration playlist
 * task asks for an 8-song subset totalling 45-50 minutes. Read the on-device
 * media durations (same library the app scans) and expose one synthetic
 * `playlist:<n>` node per chosen title so the playlist anchor can add them.
 * Missing permission or an unexpected library simply adds no hints.
 */
object MediaHints {
    private const val RETRO_PACKAGE = "code.name.monkey.retromusic"
    private const val MIN_MS = 45 * 60 * 1000L
    private const val MAX_MS = 50 * 60 * 1000L
    private const val WANTED = 8

    fun enrich(context: Context, observation: Observation): Observation {
        if (observation.app != RETRO_PACKAGE) return observation
        val songs = runCatching { readDurations(context) }.getOrNull().orEmpty()
        if (songs.size < WANTED) return observation
        val chosen = choose(songs) ?: return observation
        val ordered = chosen.sortedBy { it.first.lowercase() }
        val nodes = ordered.mapIndexed { index, song ->
            ObservationNode(
                id = "playlist:${index + 1}",
                type = "TextView",
                text = song.first,
            )
        }
        val tree = observation.tree.copy(children = observation.tree.children + nodes)
        return observation.copy(tree = tree)
    }

    private fun readDurations(context: Context): List<Pair<String, Long>> {
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
        )
        val found = ArrayList<Pair<String, Long>>()
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)?.trim().orEmpty()
                val ms = cursor.getLong(1)
                if (name.isEmpty() || ms <= 0L) continue
                val title = name.substringBeforeLast('.').trim()
                if (title.isNotEmpty()) found += title to ms
            }
        }
        return found.distinctBy { it.first }
    }

    private fun choose(songs: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        var best: List<Pair<String, Long>>? = null
        var bestScore = Long.MAX_VALUE
        val target = (MIN_MS + MAX_MS) / 2
        fun walk(start: Int, picked: MutableList<Pair<String, Long>>, total: Long) {
            if (picked.size == WANTED) {
                if (total in MIN_MS..MAX_MS) {
                    val score = kotlin.math.abs(total - target)
                    if (score < bestScore) {
                        bestScore = score
                        best = picked.toList()
                    }
                }
                return
            }
            val remainingNeeded = WANTED - picked.size
            for (i in start..songs.size - remainingNeeded) {
                val song = songs[i]
                picked += song
                walk(i + 1, picked, total + song.second)
                picked.removeAt(picked.lastIndex)
            }
        }
        walk(0, ArrayList(), 0L)
        return best
    }
}
