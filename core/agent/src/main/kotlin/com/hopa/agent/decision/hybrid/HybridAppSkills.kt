package com.hopa.agent.decision.hybrid

import java.util.Locale

/**
 * Per-app operational guidance cards ported verbatim from
 * `hopa/integrations/androidworld/skills/` (`app_skills.py`).
 *
 * Pure Kotlin with zero filesystem/Android dependencies so host JVM tests,
 * Android APK builds, and CUDA-offloaded evaluation share identical cards.
 */
object HybridAppSkills {

    const val MAX_CARD_CHARS = 440

    private val IGNORED_PKG_TOKENS = listOf("launcher", "nexuslauncher", "inputmethod", "gboard")

    data class AppSkill(
        val name: String,
        val packages: List<String>,
        val appNames: List<String>,
        val keywords: List<String> = emptyList(),
        val multiItem: Boolean = false,
        val suppressEarlyCommit: Boolean = false,
        val cardText: String,
    )

    val ALL: List<AppSkill> = listOf(
        AppSkill(
            name = "audio_recorder",
            packages = listOf("com.dimowner.audiorecorder"),
            appNames = listOf("audio recorder"),
            keywords = listOf("record audio", "audio recording"),
            cardText = "Grant permission dialogs (`Apply`/`OK`), tap Record, wait/Stop, enter the requested filename if prompted, and tap `Save`.",
        ),
        AppSkill(
            name = "broccoli",
            packages = listOf("com.flauschcode.broccoli"),
            appNames = listOf("broccoli", "broccoli app"),
            keywords = listOf("recipe", "recipes"),
            cardText = "Create: tap `+` FAB, fill Title, Description, Servings, and Prep Time, then scroll down for Ingredients & Directions and tap top-right `SAVE`. Delete: open or long-press a recipe -> Delete -> confirm.",
        ),
        AppSkill(
            name = "camera",
            packages = listOf("com.android.camera2"),
            appNames = listOf("camera"),
            keywords = listOf("take one photo", "take one video"),
            cardText = "Dismiss any one-time prompt, choose `Photo` or `Video` mode, tap the round shutter once (for video, tap again to stop), and confirm the bottom-right preview thumbnail updated. The top-left MODE LIST button switches between Camera (Photo) and Video mode; the current mode is not labeled on the viewfinder.",
        ),
        AppSkill(
            name = "chrome",
            packages = listOf("com.android.chrome"),
            appNames = listOf("chrome"),
            keywords = listOf("browser", "chrome"),
            cardText = "Tap the address bar to type a URL or search. Use the tabs button to switch or open tabs, and the back/refresh buttons to navigate. Web pages and canvas content respond to visual taps/coordinates rather than accessibility labels.",
        ),
        AppSkill(
            name = "clock",
            packages = listOf("com.google.android.deskclock"),
            appNames = listOf("clock"),
            keywords = listOf("stopwatch", "timer", "alarm"),
            cardText = "Tabs switch between Alarm, Clock, Timer, and Stopwatch. The Stopwatch center button toggles Start/Pause. Timer: tap digits on the keypad (they append right-to-left); use backspace to clear mistakes.",
        ),
        AppSkill(
            name = "contacts",
            packages = listOf("com.google.android.contacts"),
            appNames = listOf("contacts"),
            keywords = listOf("contact", "phone label"),
            cardText = "Tap `+`, fill First name, Last name, and Phone; tap the Phone Label dropdown (`Mobile`/`Home`/`Work`/`Other`) if a specific label is needed; tap top-right Save when done.",
        ),
        AppSkill(
            name = "files",
            packages = listOf("com.google.android.documentsui"),
            appNames = listOf("files app"),
            keywords = listOf("open files", "in files", "delete file", "move file", "delete the file", "move the file"),
            cardText = "Open the drawer (`≡`) to choose a storage root, then browse into the source folder. Long-press a file to select it and reveal toolbar actions: Trash (confirm `OK`) to delete, or `⋮` -> `Move to...` -> choose a destination folder -> `MOVE`.",
        ),
        AppSkill(
            name = "joplin",
            packages = listOf("net.cozic.joplin"),
            appNames = listOf("joplin", "notes"),
            keywords = listOf("joplin"),
            cardText = "Open the drawer (`≡`) to list notebooks/folders, or use search to find a note. Open a note and read its checkboxes (`[ ]` unchecked, `[x]` checked) to count or read items.",
        ),
        AppSkill(
            name = "markor",
            packages = listOf("net.gsantner.markor"),
            appNames = listOf("markor"),
            keywords = listOf("markor note"),
            cardText = "Create a note: tap `+`, enter a name, `OK`, write in the editor, then Save (`#action_save`). Create a folder: `+` -> Folder -> enter a name -> `OK`. Delete: long-press an item (or `Select All` for many), then Trash -> `OK`.",
        ),
        AppSkill(
            name = "opentracks",
            packages = listOf("de.dennisguse.opentracks"),
            appNames = listOf("opentracks", "sports tracker"),
            keywords = listOf("opentracks", "sports tracker", "activity type"),
            cardText = "Scroll the track list to find a track; open it to view its full details and activity category (e.g. running, cycling, hiking).",
        ),
        AppSkill(
            name = "osmand",
            packages = listOf("net.osmand"),
            appNames = listOf("osmand", "osmand maps"),
            keywords = listOf("osmand", "location marker", "save a track with waypoints", "favorite"),
            cardText = "Search (top-left magnifying glass) -> type a place -> tap the result. Marker: on the bottom place sheet tap `Marker` (flag icon). Favorite: tap `Add`/star -> `Save`. Waypoint track: `≡` -> `Plan a route` -> `Create new route` -> add waypoints in order -> `Save`.",
        ),
        AppSkill(
            name = "pro_expense",
            packages = listOf("com.arduia.expense"),
            appNames = listOf("pro expense", "expense"),
            keywords = listOf("expenses", "pro expense"),
            multiItem = true,
            suppressEarlyCommit = true,
            cardText = "Tap `+` (or `Logs` -> `+`) to open the entry form, fill Name, Amount, and Note, pick a Category from the horizontally scrollable chip row (swipe it to reveal more), then `SAVE`. For multiple expenses, repeat `+` -> fill -> Category -> `SAVE` for each.",
        ),
        AppSkill(
            name = "retro_music",
            packages = listOf("code.name.monkey.retromusic"),
            appNames = listOf("retro music", "retro music player"),
            keywords = listOf("playlist"),
            multiItem = true,
            suppressEarlyCommit = true,
            cardText = "Open the Playlists tab -> `⋮` -> `New playlist` -> enter a name -> `Create`. Then open the Songs tab and add each requested song in order via `⋮` -> `Add to playlist` -> pick the playlist.",
        ),
        AppSkill(
            name = "settings_system",
            packages = listOf("com.android.settings"),
            appNames = listOf("settings"),
            keywords = listOf("brightness", "clipboard"),
            cardText = "System toggles (Wi-Fi, Bluetooth, etc.) flip on/off with a tap. For sliders (`SeekBar`) such as brightness, `drag` horizontally to the far left (minimum) or far right (maximum) rather than tapping the track.",
        ),
        AppSkill(
            name = "simple_calendar_pro",
            packages = listOf("com.simplemobiletools.calendar.pro"),
            appNames = listOf("simple calendar pro", "simple calendar", "calendar"),
            keywords = listOf("calendar event", "delete event"),
            cardText = "Tap `+` FAB to create an event: fill Title and Description, set the Date, and choose both Start and End times, then tap `✓` to save. Open an event and tap Trash to delete it.",
        ),
        AppSkill(
            name = "simple_draw_pro",
            packages = listOf("com.simplemobiletools.draw.pro"),
            appNames = listOf("simple draw pro", "simple draw"),
            keywords = listOf("simple draw pro", "new drawing"),
            cardText = "`swipe`/`drag` across the canvas to draw a stroke. Tap the Save icon (`⋮` or the floppy-disk icon) to open the storage picker, choose a destination folder, enter the filename, and confirm Save.",
        ),
        AppSkill(
            name = "simple_gallery_pro",
            packages = listOf("com.simplemobiletools.gallery.pro"),
            appNames = listOf("simple gallery pro", "simple gallery"),
            keywords = listOf("simple gallery pro", "save a copy"),
            cardText = "Open an album, then the image, and tap `⋮` to reveal `Copy to` or `Move to`; pick a destination folder and confirm. `Copy to` leaves the original in place, `Move to` relocates it.",
        ),
        AppSkill(
            name = "simple_sms_messenger",
            packages = listOf("com.simplemobiletools.smsmessenger"),
            appNames = listOf("simple sms messenger", "sms"),
            keywords = listOf("sms", "text message"),
            cardText = "Tap `+` (`Start a conversation`) to open compose: enter the recipient in one field and the message text in the other, then tap Send. Long-press a message to reveal `Copy` and other options.",
        ),
        AppSkill(
            name = "tasks",
            packages = listOf("org.tasks"),
            appNames = listOf("tasks"),
            keywords = listOf("high-priority", "task list"),
            cardText = "A red checkbox/marker flags high-priority tasks. To reorder, open `Sort`, choose an option, then press Back to dismiss the sort sheet before reading the task list.",
        ),
        AppSkill(
            name = "vlc",
            packages = listOf("org.videolan.vlc"),
            appNames = listOf("vlc", "vlc app", "vlc player"),
            keywords = listOf("vlc", "vlcvideos"),
            multiItem = true,
            suppressEarlyCommit = true,
            cardText = "Open `Browse` -> `Internal memory` to navigate local media folders. Tap `⋮` on a media file and choose `Add to playlist`, then select or create the playlist and confirm.",
        ),
    )

    private fun normalizePackage(foregroundPkg: String): String {
        val trimmed = foregroundPkg.trim()
        val slash = trimmed.indexOf('/')
        return (if (slash >= 0) trimmed.substring(0, slash) else trimmed).trim().lowercase(Locale.US)
    }

    private fun isIgnoredForeground(pkg: String, goal: String): Boolean {
        if (pkg.isEmpty()) return true
        if (IGNORED_PKG_TOKENS.any { pkg.contains(it) }) return true
        if (pkg.contains("chrome") && goal.lowercase(Locale.US).contains("clipboard")) return true
        return false
    }

    private fun wordMatchRank(textLower: String, phrase: String): Pair<Int, Int>? {
        val p = phrase.trim().lowercase(Locale.US)
        if (p.isEmpty()) return null
        val regex = Regex("(?<![a-z0-9_])" + Regex.escape(p) + "(?![a-z0-9_])")
        val match = regex.find(textLower) ?: return null
        return p.length to -match.range.first
    }

    private fun compareTriple(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>): Int {
        if (a.first != b.first) return a.first.compareTo(b.first)
        if (a.second != b.second) return a.second.compareTo(b.second)
        return a.third.compareTo(b.third)
    }

    /**
     * Resolve the active [AppSkill] by foreground package first (ignoring launchers,
     * IMEs, and Chrome on clipboard goals), then by word-boundary goal matching
     * (app names outrank keywords; longer phrases win).
     */
    fun resolve(goal: String = "", foregroundPkg: String = ""): AppSkill? {
        val pkg = normalizePackage(foregroundPkg)
        if (!isIgnoredForeground(pkg, goal)) {
            ALL.firstOrNull { s -> s.packages.any { it.equals(pkg, ignoreCase = true) } }?.let { return it }
        }

        val goalLower = goal.trim().lowercase(Locale.US)
        if (goalLower.isEmpty()) return null

        var bestRank: Triple<Int, Int, Int>? = null
        var bestSkill: AppSkill? = null
        for (skill in ALL) {
            for (name in skill.appNames) {
                val span = wordMatchRank(goalLower, name) ?: continue
                val rank = Triple(1, span.first, span.second)
                if (bestRank == null || compareTriple(rank, bestRank) > 0) {
                    bestRank = rank
                    bestSkill = skill
                }
            }
            for (kw in skill.keywords) {
                val span = wordMatchRank(goalLower, kw) ?: continue
                val rank = Triple(0, span.first, span.second)
                if (bestRank == null || compareTriple(rank, bestRank) > 0) {
                    bestRank = rank
                    bestSkill = skill
                }
            }
        }
        return bestSkill
    }

    /** Format an [AppSkill] card cleanly for injection into the VLM prompt context. */
    fun formatCard(skill: AppSkill?): String {
        val text = skill?.cardText?.trim().orEmpty()
        if (skill == null || text.isEmpty()) return ""
        val normalized = text.replace(Regex("\\s+"), " ")
        val clipped = if (normalized.length <= MAX_CARD_CHARS) {
            normalized
        } else {
            val rough = normalized.substring(0, MAX_CARD_CHARS - 3).trimEnd()
            val lastSpace = rough.lastIndexOf(' ')
            (if (lastSpace > 0) rough.substring(0, lastSpace) else rough).trimEnd() + "..."
        }
        return "App guide (${skill.name}): $clipped"
    }
}
