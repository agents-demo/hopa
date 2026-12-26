package com.hopa.decision.anchor

import com.hopa.decision.graph.GraphTarget

/**
 * The anchor apps shipped in the build: `spec/anchors/<app>/{app,graph,rules}.json`,
 * copied into the module resources under `anchors/<app>/` by the build.
 *
 * A missing or broken app is left out, not a crash: the turn then uses the
 * model exactly as before.
 */
object AnchorCatalog {
    val APPS = listOf(
        "maps",
        "gmail",
        "calendar",
        "agoda",
        "instagram",
        "whatsapp",
        "files",
        "camera",
        "gemini",
        "contacts",
        "markor",
        "clock",
        "audiorecorder",
        "simpledrawpro",
        "simplegallerypro",
        "simplecalendarpro",
        "simplesms",
        "broccoli",
        "expense",
        "osmand",
        "settings",
        "dialer",
        "chrome",
        "joplin",
        "vlc",
        "retro",
        "opentracks",
        "tasks",
        "browser",
    )

    fun load(names: List<String> = APPS): List<AnchorApp> = names.mapNotNull { name ->
        runCatching {
            AnchorLoader.load(read(name, "app.json"), read(name, "graph.json"), read(name, "rules.json"))
                .copy(id = name)
        }.getOrNull()
    }

    /**
     * The anchor app a goal would run in, for the chat's "Anchors · Gmail" line
     * and the plan gate; null when no anchor app has a pattern for it, or when
     * several do (the planner decides between them - a greedy pattern must
     * never hijack another app's goal).
     */
    fun target(apps: List<AnchorApp>, goal: String): GraphTarget? {
        val matches = apps.filter { app ->
            runCatching { MissionParser.parse(app, goal).status == "OK" }.getOrDefault(false)
        }
        val app = matches.singleOrNull() ?: return null
        return GraphTarget(app = app.packageName, name = app.name, completes = true)
    }

    private fun read(app: String, file: String): String {
        val stream = AnchorCatalog::class.java.getResourceAsStream("/anchors/$app/$file")
            ?: error("missing anchors/$app/$file")
        return stream.use { it.readBytes().decodeToString() }
    }
}
