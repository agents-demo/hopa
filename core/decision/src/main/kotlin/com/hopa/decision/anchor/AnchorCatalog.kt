package com.hopa.decision.anchor

import com.hopa.decision.graph.GraphTarget
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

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
        "broccoli",
        "joplin",
        "markor",
        "instagram",
        "whatsapp",
        "files",
        "camera",
        "clock",
        "contacts",
        "gemini",
        "osmand",
        "messages",
        "pro_expense",
        "retro_music",
        "vlc",
        "system",
        "wifi",
        "bluetooth",
        "simplesms",
        "tasks",
        "chrome",
        "opentracks",
    )

    /**
     * Load the named anchors. When [deviceModel] matches an entry in a graph's
     * `models` map, that model's package, graph and rules are used (the camera
     * app is a different package and UI on MIUI and on the Pixel/AOSP
     * emulator); otherwise the graph's default variant is used.
     */
    fun load(names: List<String> = APPS, deviceModel: String? = null): List<AnchorApp> = names.mapNotNull { name ->
        runCatching {
            val appJson = read(name, "app.json")
            val defaultGraphJson = read(name, "graph.json")
            val variant = variant(defaultGraphJson, deviceModel)
            val graphJson = if (variant.graph == "graph.json") defaultGraphJson else read(name, variant.graph)
            val rulesJson = read(name, variant.rules)
            AnchorLoader.load(appJson, graphJson, rulesJson, packageName = variant.packageName)
                .copy(id = name)
        }.getOrNull()
    }

    /** Load the anchors for one phone model (Android passes `Build.MODEL`). */
    fun load(deviceModel: String): List<AnchorApp> = load(APPS, deviceModel)

    private data class Variant(val packageName: String?, val graph: String, val rules: String)

    private fun variant(graphJson: String, deviceModel: String?): Variant {
        val graph = Json.parseToJsonElement(graphJson).jsonObject
        val models = graph["models"] as? JsonObject
        val entry = deviceModel?.takeIf { it.isNotBlank() }?.let { wanted ->
            models?.entries
                ?.firstOrNull { (model, _) -> model.equals(wanted, ignoreCase = true) }
                ?.value as? JsonObject
        } ?: return Variant(null, "graph.json", "rules.json")
        return Variant(
            packageName = (entry["package"] as? JsonPrimitive)?.contentOrNull,
            graph = (entry["graph"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: "graph.json",
            rules = (entry["rules"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: "rules.json",
        )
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
