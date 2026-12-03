package com.hopa.decision.anchor

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Reads `app.json`, `graph.json` and `rules.json` of one app. The files are
 * written for the Python prototype too, so Python's `(?P<name>...)` groups are
 * turned into Java's `(?<name>...)`.
 */
object AnchorLoader {
    private val json = Json { ignoreUnknownKeys = true }

    // Shared with Python, so group names must be Java-legal: Java named
    // groups only allow [A-Za-z][A-Za-z0-9]* (no underscores). Keep that in
    // mind when extending app.json mission patterns.
    private val group = Regex("""\(\?P?<([A-Za-z][A-Za-z0-9_]*)>""")

    fun load(appJson: String, graphJson: String, rulesJson: String): AnchorApp {
        val app = json.parseToJsonElement(appJson).jsonObject
        val graph = graph(json.parseToJsonElement(graphJson).jsonObject)
        val rules = json.parseToJsonElement(rulesJson).jsonObject.array("rules").map { rule(it.jsonObject) }
        return AnchorApp(
            name = app.string("name"),
            packageName = app.string("package"),
            homeState = app.string("home_state"),
            missions = app.array("missions").map { mission(it.jsonObject) },
            finishStates = app.array("finish_states").map { it.text() }.toSet(),
            outcomes = app.obj("outcomes").mapValues { it.value.text() },
            labelCues = app.obj("label_cues").mapValues { (_, v) -> v.jsonArray.map { it.text() } },
            graph = graph,
            rules = rules,
            collect = (app["collect"] as? JsonObject)?.let { listSpec(it) },
            dateVars = app.bool("date_vars"),
            homeVia = (app["home_via"] as? JsonObject)?.let { home ->
                HomeVia(
                    drawerState = home.string("drawer_state", ""),
                    drawerButton = selector(home["drawer_button"] as? JsonObject) ?: error(
                        "anchor data: missing home_via.drawer_button",
                    ),
                    homeRow = selector(home["home_row"] as? JsonObject) ?: error(
                        "anchor data: missing home_via.home_row",
                    ),
                    todayButton = selector(home["today_button"] as? JsonObject),
                    backStates = home.array("back_states").map { it.text() }.toSet(),
                )
            },
            stripPrefix = app.array("strip_app_prefix").map { it.text() },
            stripSuffix = app.array("strip_app_suffix").map { it.text() },
        )
    }

    private fun listSpec(obj: JsonObject): ListSpec = ListSpec(
        states = obj.array("states").map { it.text() }.toSet(),
        key = obj.string("key", "subject"),
        fields = obj.obj("fields").mapValues { it.value.text() },
        max = (obj["max"] as? JsonPrimitive)?.intOrNull ?: 50,
        maxScrolls = (obj["max_scrolls"] as? JsonPrimitive)?.intOrNull ?: 10,
    )

    private fun mission(obj: JsonObject): MissionSpec {
        val raw = obj.string("pattern")
        return MissionSpec(
            kind = obj.string("kind", "mission"),
            pattern = Regex(raw.replace("(?P<", "(?<"), RegexOption.IGNORE_CASE),
            groups = group.findAll(raw).map { it.groupValues[1] }.toList(),
            uniqueWords = obj.array("unique_words").map { it.text() },
            fields = obj.obj("fields").mapValues { it.value.text() },
            choices = obj.obj("choices").mapValues { (_, v) ->
                (v as? JsonObject).orEmpty().mapKeys { it.key.lowercase() }.mapValues { it.value.text() }
            },
        )
    }

    private fun graph(obj: JsonObject): AnchorGraph {
        val states = obj.array("states").map { element ->
            val s = element.jsonObject
            val identify = s["identify"] as? JsonObject ?: JsonObject(emptyMap())
            AnchorState(
                id = s.string("id"),
                label = s.string("label"),
                final = s.bool("final"),
                priority = identify["priority"]?.let { (it as? JsonPrimitive)?.intOrNull } ?: 0,
                conditions = identify.array("conditions").map { c -> condition(c.jsonObject) },
                transitions = s.array("transitions").map { t -> transition(t.jsonObject) },
            )
        }
        return AnchorGraph(states.associateBy { it.id })
    }

    private fun condition(obj: JsonObject): Condition {
        val value = obj["value"]
        val values = if (value is JsonArray) value.map { it.text() } else listOf(value?.text().orEmpty())
        return Condition(kind = obj.string("kind"), values = values, id = obj["id"]?.text())
    }

    private fun selector(obj: JsonObject?): Selector? = obj?.let {
        Selector(
            by = it.string("by"),
            value = it.string("value"),
            match = it.string("match", "exact"),
            childIndex = (it["child_index"] as? JsonPrimitive)?.intOrNull,
            withinIds = it.array("within_ids").map { id -> id.text() },
            tapAncestor = it.string("tap", "") == "clickable_ancestor",
        )
    }

    private fun transition(obj: JsonObject): AnchorTransition {
        val find = obj["find"] as? JsonObject
        return AnchorTransition(
            to = obj.string("to"),
            op = obj.string("op"),
            target = obj.string("target", ""),
            find = selector(find),
            text = obj["text"]?.text(),
            key = obj["key"]?.text(),
            approval = obj.bool("approval"),
            outward = obj.bool("outward"),
            then = obj["then"]?.text(),
        )
    }

    private fun rule(obj: JsonObject): AnchorRule {
        val intent = obj["intent_value"]
        return AnchorRule(
            id = obj.string("id", ""),
            decision = obj.string("decision"),
            intentKind = obj.string("intent_kind"),
            intentValues = if (intent is JsonArray) intent.map { it.text() } else listOf(intent?.text().orEmpty()),
            progressKind = obj.string("progress_kind"),
            progressValue = obj["progress_value"]?.let { (it as? JsonPrimitive)?.contentOrNull },
            probability = (obj["probability"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            description = obj.string("description", ""),
            intentNone = obj.array("intent_none").map { it.text() },
            intentNoneBy = obj.array("intent_none_by").map { it.text() },
        )
    }

    private fun JsonElement.text(): String = (this as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.string(key: String, default: String? = null): String =
        this[key]?.text() ?: default ?: error("anchor data: missing '$key'")

    private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

    private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

    private fun JsonObject.obj(key: String): Map<String, JsonElement> = (this[key] as? JsonObject).orEmpty()
}
