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
    private val groupPattern = Regex("""\(\?P?<([A-Za-z][A-Za-z0-9_]*)>""")
    private val JAVA_GROUP = Regex("""^[A-Za-z][A-Za-z0-9]*$""")

    fun load(appJson: String, graphJson: String, rulesJson: String, packageName: String? = null): AnchorApp {
        val app = json.parseToJsonElement(appJson).jsonObject
        val graphObject = json.parseToJsonElement(graphJson).jsonObject
        val graph = graph(graphObject)
        val meta = graphObject["meta"] as? JsonObject
        val rules = json.parseToJsonElement(rulesJson).jsonObject.array("rules").map { rule(it.jsonObject) }
        return AnchorApp(
            name = app.string("name"),
            packageName = packageName?.takeIf { it.isNotBlank() } ?: app.string("package"),
            uiPackages = app.array("ui_packages").map { it.text() }.toSet(),
            homeState = app.string("home_state"),
            homeStates = app.array("home_states").map { it.text() }.toSet(),
            missions = app.array("missions").map { mission(it.jsonObject) },
            finishStates = app.array("finish_states").map { it.text() }.toSet(),
            outcomes = app.obj("outcomes").mapValues { it.value.text() },
            labelCues = app.obj("label_cues").mapValues { (_, v) -> v.jsonArray.map { it.text() } },
            graph = graph,
            rules = rules,
            collect = (app["collect"] as? JsonObject)?.let { listSpec(it) },
            collectValue = (app["collect_value"] as? JsonObject)?.let { valueSpec(it) },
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
            missionLaunch = app.obj("mission_launch").mapValues { (_, v) -> v.text() },
            model = (meta?.get("model") as? JsonPrimitive)?.contentOrNull.orEmpty(),
            kindTerminals = app.obj("kind_terminals").mapValues { (_, v) ->
                v.jsonArray.map { it.text() }.toSet()
            },
            requiresTyped = app.obj("requires_typed").mapValues { it.value.text() },
            requireFinalKinds = app.array("require_final_kinds").map { it.text() }.toSet(),
            modeTerminals = app.obj("mode_terminals").mapValues { (_, v) ->
                v.jsonArray.map { it.text() }.toSet()
            },
            modeTerminalKinds = app.array("mode_terminal_kinds").map { it.text() }.toSet()
                .ifEmpty { setOf("navigate") },
            modeCues = app.obj("mode_cues").mapValues { (_, v) -> v.jsonArray.map { it.text() } },
            timeWords = app.array("time_words").map { it.text() }.toSet(),
            maskVars = app.array("mask_vars").map { it.text() },
            dates = (app["dates"] as? JsonObject)?.let { DatesSpec(fields = it.array("fields").map { f -> f.text() }) },
            dateLabels = (app["date_labels"] as? JsonObject)?.let { spec ->
                DateLabelsSpec(
                    today = spec.string("today", "Today"),
                    yesterday = spec.string("yesterday", "Yesterday"),
                    tomorrow = spec.string("tomorrow", ""),
                    relativeDays = (spec["relative_days"] as? JsonPrimitive)?.intOrNull ?: 7,
                    futureDays = (spec["future_days"] as? JsonPrimitive)?.intOrNull,
                    weekday = spec.string("weekday", "{weekday}"),
                    sameYear = spec.string("same_year", "{d} {mon}"),
                    otherYear = spec.string("other_year", "{d} {mon} {yyyy}"),
                    header = (spec["header"] as? JsonObject)?.let { h ->
                        DateHeaderSpec(
                            today = h.string("today", "Today"),
                            yesterday = h.string("yesterday", "Yesterday"),
                            tomorrow = h.string("tomorrow", "Tomorrow"),
                            weekday = h.string("weekday", "{weekday}"),
                            sameYear = h.string("same_year", "{weekday}, {month} {d}"),
                            otherYear = h.string("other_year", "{weekday}, {month} {d}, {yyyy}"),
                        )
                    },
                    fields = spec.obj("fields").mapValues { it.value.text() },
                    ranges = spec.obj("ranges").mapValues { (_, v) ->
                        val o = v as? JsonObject ?: error("anchor data: bad date_labels.ranges entry")
                        DateRangeSpec(start = o.string("start"), end = o.string("end"))
                    },
                    weeks = spec.obj("weeks").mapValues { (_, v) ->
                        val o = v as? JsonObject ?: error("anchor data: bad date_labels.weeks entry")
                        WeekLabelSpec(
                            start = o.string("start", "monday"),
                            offset = (o["offset"] as? JsonPrimitive)?.intOrNull ?: 0,
                            header = o.bool("header"),
                        )
                    },
                )
            },
            verifySend = (app["verify_send"] as? JsonObject)?.let { verify ->
                val folder = verify["folder"]?.text()?.takeIf { it.isNotBlank() }
                SendVerify(
                    mode = verify["mode"]?.text()?.takeIf { it.isNotBlank() } ?: "list",
                    state = verify["state"]?.text()?.takeIf { it.isNotBlank() },
                    query = verify["query"]?.text()?.takeIf { it.isNotBlank() },
                    folder = folder,
                    rowTextId = verify["row_text_id"]?.text()?.takeIf { it.isNotBlank() },
                    rowText = verify.string("row_text", ""),
                    rowTextContains = verify["row_text_contains"]?.text()?.takeIf { it.isNotBlank() },
                    timeoutS = (verify["timeout_s"] as? JsonPrimitive)?.intOrNull ?: 30,
                    // The folder flow walks drawer -> folder row; the folder
                    // list itself is the results screen.
                    path = verify.array("path").map { it.text() }
                        .ifEmpty { if (folder != null) listOf("s1", "s15", "s16") else listOf("s1", "s10", "s11") },
                    results = verify.string("results", if (folder != null) "s16" else "s12"),
                    empty = verify.string("empty", if (folder != null) "s17" else "s14"),
                )
            },
        )
    }

    private fun listSpec(obj: JsonObject): ListSpec = ListSpec(
        states = obj.array("states").map { it.text() }.toSet(),
        key = obj.string("key", "subject"),
        fields = obj.obj("fields").mapValues { it.value.text() },
        max = (obj["max"] as? JsonPrimitive)?.intOrNull ?: 50,
        maxScrolls = (obj["max_scrolls"] as? JsonPrimitive)?.intOrNull ?: 10,
    )

    private fun valueSpec(obj: JsonObject): ValueSpec = ValueSpec(
        states = obj.array("states").map { it.text() }.toSet(),
        fields = obj.obj("fields").mapValues { (name, v) ->
            // One selector or a list of them (tried in order, the first that
            // resolves wins): the same slot can read both interface
            // generations of an app.
            val selectors = when (v) {
                is JsonArray -> v.map { element ->
                    selector(element as? JsonObject)
                        ?: error("anchor data: bad collect_value selector for '$name'")
                }
                else -> listOf(
                    selector(v as? JsonObject)
                        ?: error("anchor data: bad collect_value selector for '$name'"),
                )
            }
            selectors
        },
    )

    private fun mission(obj: JsonObject): MissionSpec {
        val raw = obj.string("pattern")
        val originalGroups = group.findAll(raw).map { it.groupValues[1] }.toList()
        // Java named groups only allow [A-Za-z][A-Za-z0-9]*; app.json keeps
        // Python-style names (e.g. start_date) and the loader maps them to
        // Java-safe names while MissionParser restores the original keys.
        val used = originalGroups.filter { JAVA_GROUP.matches(it) }.toMutableSet()
        val groupMap = LinkedHashMap<String, String>()
        var nextSafe = 0
        val javaPattern = groupPattern.replace(raw) { match ->
            val original = match.groupValues[1]
            val safe = if (JAVA_GROUP.matches(original)) {
                original
            } else {
                var candidate = "g${nextSafe++}"
                while (candidate in used) candidate = "g${nextSafe++}"
                used += candidate
                groupMap[original] = candidate
                candidate
            }
            "(?<$safe>"
        }
        return MissionSpec(
            kind = obj.string("kind", "mission"),
            pattern = Regex(javaPattern, RegexOption.IGNORE_CASE),
            groups = originalGroups,
            groupMap = groupMap,
            uniqueWords = obj.array("unique_words").map { it.text() },
            fields = obj.obj("fields").mapValues { it.value.text() },
            choices = obj.obj("choices").mapValues { (_, v) ->
                (v as? JsonObject).orEmpty().mapKeys { it.key.lowercase() }.mapValues { it.value.text() }
            },
            fill = obj.obj("fill").mapValues { it.value.text() },
            defaults = obj.obj("defaults").mapValues { it.value.text() },
            pad = obj.obj("pad").mapValues { (_, v) -> (v as? JsonPrimitive)?.intOrNull ?: 0 }
                .filterValues { it > 0 },
            splitDigits = obj.obj("split_digits").mapValues { it.value.text() },
            splitLists = obj.obj("split_lists").mapValues { it.value.text() },
            rangeRegex = obj.obj("range_regex").mapValues { (_, v) ->
                val o = v as? JsonObject ?: error("anchor data: bad range_regex entry")
                RangeRegexSpec(
                    start = o.string("start"),
                    end = o.string("end"),
                    labels = o.obj("labels").mapValues { it.value.text() },
                )
            },
            keepLines = obj.bool("keep_lines"),
            allowLatin = obj.bool("allow_latin"),
            derive = obj.obj("derive").mapValues { (_, v) ->
                val d = v as? JsonObject ?: error("anchor data: bad derive entry")
                DeriveSpec(
                    source = d.string("source"),
                    values = d.obj("values").mapValues { it.value.text().lowercase() },
                )
            },
            engineTask = obj["engine_task"]?.text()?.takeIf { it.isNotBlank() },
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
                capture = (s["capture"] as? JsonObject).orEmpty().mapValues { (_, v) ->
                    selector(v as? JsonObject) ?: error("anchor data: bad capture selector")
                },
                kinds = when (val raw = s["kinds"]) {
                    is JsonArray -> raw.map { it.text() }.toSet()
                    is JsonPrimitive -> setOf(raw.text())
                    else -> emptySet()
                },
            )
        }
        return AnchorGraph(states.associateBy { it.id })
    }

    private fun condition(obj: JsonObject): Condition {
        val value = obj["value"]
        val values = if (value is JsonArray) value.map { it.text() } else listOf(value?.text().orEmpty())
        return Condition(
            kind = obj.string("kind"),
            values = values,
            id = obj["id"]?.text(),
            count = (obj["count"] as? JsonPrimitive)?.intOrNull ?: 1,
        )
    }

    private fun selector(obj: JsonObject?): Selector? = obj?.let {
        val valueElement = it["value"]
        val value = (valueElement as? JsonPrimitive)?.contentOrNull.orEmpty()
        val point = (valueElement as? JsonArray)?.takeIf { a -> a.size == 2 }?.let { a ->
            Pair((a[0] as? JsonPrimitive)?.intOrNull ?: 0, (a[1] as? JsonPrimitive)?.intOrNull ?: 0)
        }
        val tapPoint = (it["tap_point"] as? JsonArray)?.takeIf { a -> a.size == 2 }?.let { a ->
            Pair(
                (a[0] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 0.5f,
                (a[1] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 0.5f,
            )
        }
        Selector(
            by = it.string("by"),
            value = value,
            match = it.string("match", "exact"),
            childIndex = (it["child_index"] as? JsonPrimitive)?.intOrNull,
            childIndexTemplate = it["child_index_template"]?.text()?.takeIf { t -> t.isNotBlank() },
            withinIds = it.array("within_ids").map { id -> id.text() },
            tapAncestor = it.string("tap", "") == "clickable_ancestor",
            widgetClass = it["class"]?.text(),
            ancestorText = it["ancestor_text"]?.text(),
            rowText = it["row_text"]?.text(),
            rowTextId = it["row_text_id"]?.text()?.takeIf { t -> t.isNotBlank() },
            rowTextPrefix = it["row_text_prefix"]?.text(),
            rowTextRegex = it["row_text_regex"]?.text(),
            clickableOnly = it["clickable_only"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            subtreeText = it["subtree_text"]?.text(),
            duplicateRow = it["duplicate_row"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            duplicateRowId = it["duplicate_row_id"]?.text()?.takeIf { t -> t.isNotBlank() },
            duplicateRowMin = (it["duplicate_row_min"] as? JsonPrimitive)?.intOrNull ?: 2,
            last = it["last"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            first = it["first"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            limit = (it["limit"] as? JsonPrimitive)?.intOrNull,
            append = it["append"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            appendUnique = it["append_unique"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            appendSeparator = it["append_separator"]?.text()?.takeIf { t -> t.isNotEmpty() },
            minY = (it["min_y"] as? JsonPrimitive)?.intOrNull,
            maxY = (it["max_y"] as? JsonPrimitive)?.intOrNull,
            point = point,
            tapPoint = tapPoint,
            all = it["all"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            count = it["count"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            overwrite = it["overwrite"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            unique = it["unique"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            durationMinutes = it["duration_minutes"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            maxDistanceMeters = it["max_distance_meters"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            sumDurationMinutes = it["sum_duration_minutes"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            sumDistanceMeters = it["sum_distance_meters"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            productOf = it.array("product_of").map { v -> v.text() },
            precedingId = it["preceding_id"]?.text()?.takeIf { t -> t.isNotBlank() },
            precedingTextRegex = it["preceding_text_regex"]?.text()?.takeIf { t -> t.isNotBlank() },
            pattern = it["pattern"]?.text()?.takeIf { t -> t.isNotBlank() },
            patternAny = it["pattern_any"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            occurrence = (it["occurrence"] as? JsonPrimitive)?.intOrNull ?: 1,
            mapValues = stringMap(it["map_values"]),
            collapseWhitespace = it["collapse_whitespace"]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull } ?: false,
            prefix = it["prefix"]?.text().orEmpty(),
            nearestColorTarget = it["nearest_color"]?.text()?.takeIf { t -> t.isNotBlank() },
            scroll = when (val raw = it["scroll"]) {
                null -> null
                is JsonPrimitive -> if (raw.booleanOrNull == true) "both" else raw.text().takeIf { d -> d.isNotBlank() }
                else -> null
            },
            scrollMax = (it["scroll_max"] as? JsonPrimitive)?.intOrNull ?: 6,
        )
    }

    private fun transition(obj: JsonObject): AnchorTransition {
        val find = obj["find"] as? JsonObject
        val rawWait = obj["wait_ms"] as? JsonPrimitive
        val waitTemplate = rawWait?.contentOrNull?.takeIf { it.contains("\${") }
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
            move = (obj["move"] as? JsonObject)?.let { move(it) },
            waitMs = if (waitTemplate == null) rawWait?.intOrNull ?: 0 else 0,
            waitMsTemplate = waitTemplate,
            range = (obj["range"] as? JsonPrimitive)?.intOrNull,
            proofState = obj["proof"]?.text()?.takeIf { it.isNotBlank() },
            mode = obj["mode"]?.text()?.takeIf { it.isNotBlank() },
            capture = (obj["capture"] as? JsonObject)?.mapValues { (name, value) ->
                selector(value as? JsonObject)
                    ?: error("anchor data: bad capture selector for '$name'")
            }.orEmpty(),
        )
    }

    private fun move(obj: JsonObject): Move {
        fun pair(key: String): Pair<Int?, Int?> {
            val list = (obj[key] as? JsonArray).orEmpty()
            val x = list.getOrNull(0)?.let { (it as? JsonPrimitive)?.intOrNull }
            val y = list.getOrNull(1)?.let { (it as? JsonPrimitive)?.intOrNull }
            return x to y
        }
        val from = pair("from")
        val to = pair("to")
        val delta = pair("delta")
        return Move(
            fromX = from.first,
            fromY = from.second,
            toX = to.first,
            toY = to.second,
            deltaX = delta.first ?: 0,
            deltaY = delta.second ?: 0,
            durationMs = (obj["duration_ms"] as? JsonPrimitive)?.intOrNull ?: 0,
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
            variable = obj["variable"]?.text()?.takeIf { it.isNotBlank() },
        )
    }

    private fun JsonElement.text(): String = (this as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.string(key: String, default: String? = null): String =
        this[key]?.text() ?: default ?: error("anchor data: missing '$key'")

    private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

    private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

    private fun JsonObject.obj(key: String): Map<String, JsonElement> = (this[key] as? JsonObject).orEmpty()

    private fun stringMap(element: JsonElement?): Map<String, String> =
        (element as? JsonObject)?.map { (key, value) -> key.lowercase() to value.text() }?.toMap().orEmpty()
}
