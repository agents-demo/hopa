package com.hopa.decision.task

import com.hopa.decision.anchor.AnchorDates
import com.hopa.decision.anchor.AnchorIntent
import com.hopa.decision.anchor.MissionParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The single JSON catalog of single-app tasks (spec/app-tasks/app-tasks.v1.json),
 * copied into resources by the build. The one-app [com.hopa.decision.task.AppTaskTool]
 * reads it; neither the model nor the executor hardcodes a link or intent.
 *
 * [resolve] takes the model break prompt's structured task `{app, task, arguments}`
 * and returns the validated arguments, rendered channels in priority order, and
 * the anchor fallback mission. [resolveForAnchor] does the same when the
 * multi-app orchestrator already has a parsed anchor mission. Both are pure and
 * deterministic; no action runs here.
 */
class AppTaskCatalog(
    val apps: List<AppTaskApp>,
) {
    fun app(idOrName: String): AppTaskApp? = apps.firstOrNull { app ->
        app.id.equals(idOrName, ignoreCase = true) ||
            app.name.equals(idOrName, ignoreCase = true) ||
            app.packageName.equals(idOrName, ignoreCase = true) ||
            app.anchor.equals(idOrName, ignoreCase = true)
    }

    fun resolve(task: AppTask, now: LocalDate = LocalDate.now()): ResolvedAppTask? {
        val app = app(task.app) ?: return null
        val spec = app.tasks.firstOrNull { it.id.equals(task.task, ignoreCase = true) }
            ?: return ResolvedAppTask(
                app = app,
                spec = null,
                args = task.arguments,
                channels = emptyList(),
                anchorMission = "",
                problems = listOf("task '${task.task}' is not in the ${app.id} catalog"),
            )
        val prepared = prepare(app, spec, task.arguments, now, requireMission = true)
        return prepared
    }

    /**
     * Resolve the catalog task for an already parsed anchor mission (the
     * multi-app orchestrator and the anchor's pending-question resume). Only
     * specs that declare at least one channel qualify; a task with no channel
     * stays on the plain UI anchor. Values come from the parsed mission
     * variables and the derived travel mode.
     */
    fun resolveForAnchor(
        anchorId: String,
        kind: String,
        variables: Map<String, String>,
        mode: String?,
        now: LocalDate = LocalDate.now(),
    ): ResolvedAppTask? {
        val app = app(anchorId) ?: return null
        val candidates = app.tasks.filter { spec ->
            spec.anchor.kind == kind && spec.channels.isNotEmpty()
        }
        for (spec in candidates) {
            val args = LinkedHashMap<String, String>()
            for ((name, param) in spec.params) {
                val value = when {
                    name == "mode" && !mode.isNullOrBlank() -> mode
                    variables.containsKey(name) -> variables[name].orEmpty()
                    param.default.isNotEmpty() -> param.default
                    !param.required -> ""
                    else -> null
                } ?: continue
                args[name] = value
            }
            // A mode variant that the catalog does not support has no entry
            // channel (Maps: `by helicopter` must abstain, never guess a URL).
            if (spec.params.containsKey("mode") && mode != null && mode.isNotBlank() &&
                !spec.params.getValue("mode").values.contains(mode)
            ) {
                return null
            }
            val prepared = prepare(app, spec, args, now, requireMission = false)
            if (prepared.ok && prepared.channels.isNotEmpty()) return prepared
        }
        return null
    }

    /** A compact digest the model break prompt reads; it never contains actions or URLs. */
    fun promptDigest(): String = buildString {
        for (app in apps) {
            append("- ").append(app.id).append(" — ").append(app.name)
            append(" (").append(app.packageName).append(")\n")
            for (spec in app.tasks) {
                if (spec.id == ANCHOR_TASK) continue
                append("  ").append(spec.id).append("(")
                append(
                    spec.params.entries.joinToString(", ") { (name, param) ->
                        val type = if (param.values.isEmpty()) param.type else param.values.joinToString("|")
                        val optional = if (param.required) "" else "?"
                        "$name: $type$optional"
                    },
                )
                append(") — ").append(spec.description).append("\n")
                for (param in spec.params.values) {
                    if (param.description.isNotEmpty()) {
                        append("    ").append(param.description).append("\n")
                    }
                }
            }
            val generic = app.tasks.firstOrNull { it.id == ANCHOR_TASK }
            if (generic != null) {
                append("  ").append(ANCHOR_TASK)
                append("(request: text) — ").append(generic.description).append("\n")
            }
        }
    }

    private fun prepare(
        app: AppTaskApp,
        spec: AppTaskSpec,
        given: Map<String, String>,
        now: LocalDate,
        requireMission: Boolean,
    ): ResolvedAppTask {
        val problems = ArrayList<String>()
        val args = LinkedHashMap<String, String>()
        for ((name, param) in spec.params) {
            var value = given[name]?.trim().orEmpty()
            if (value.isEmpty() && param.default.isNotEmpty()) value = param.default
            if (value.isEmpty()) {
                if (param.required) problems += "$name is required for ${app.id}.${spec.id}"
                continue
            }
            if (param.type == "enum") {
                val matched = param.values.firstOrNull { it.equals(value, ignoreCase = true) }
                if (matched == null) {
                    problems += "$name '$value' is not one of ${param.values.joinToString(", ")}"
                    continue
                }
                value = matched
            } else if (param.type == "date") {
                if (AnchorDates.parseMissionDate(value) == null) {
                    problems += "$name '$value' is not a recognizable date"
                    continue
                }
            } else {
                MissionParser.checkField(name, value, param.type)?.let { problems += it }
            }
            args[name] = value
        }
        for (name in given.keys) {
            if (name !in spec.params) problems += "$name is not a parameter of ${app.id}.${spec.id}"
        }
        val builtins = builtins(args, now, problems)
        val derived = LinkedHashMap<String, String>()
        for ((name, rule) in spec.derived) {
            val source = args[rule.source].orEmpty()
            val value = rule.values[source]
            if (value == null) {
                problems += "$name has no mapping for ${rule.source} '$source'"
            } else {
                derived[name] = value
            }
        }
        if (problems.isNotEmpty()) {
            return ResolvedAppTask(
                app = app,
                spec = spec,
                args = args,
                channels = emptyList(),
                anchorMission = "",
                anchorKind = spec.anchor.kind,
                problems = problems,
            )
        }
        val values = LinkedHashMap<String, String>()
        values.putAll(args)
        values.putAll(builtins)
        values.putAll(derived)
        val mission = render(spec.anchor.mission, values, encode = false).also { rendered ->
            if (rendered == null) problems += "anchor mission has an unknown placeholder"
        }.orEmpty()
        val channels = ArrayList<AnchorIntent>()
        for (channel in spec.channels) {
            val landing = channelLanding(channel, args)
            if (landing == null) {
                // The selected mode has no entry channel (unsupported Maps mode).
                continue
            }
            val blocked = channel.requires.any { (name, type) ->
                val value = args[name].orEmpty()
                when (type) {
                    "date" -> AnchorDates.parseMissionDate(value) == null
                    else -> value.isBlank() || MissionParser.checkField(name, value, type) != null
                }
            }
            if (blocked) continue
            val intent = channelIntent(app, channel, values, landing, problems)
            if (intent != null) channels += intent
        }
        if (requireMission && mission.isBlank() && spec.anchor.mission.isNotBlank()) {
            problems += "anchor mission is empty"
        }
        return ResolvedAppTask(
            app = app,
            spec = spec,
            args = args,
            channels = channels,
            anchorMission = mission,
            anchorKind = spec.anchor.kind,
            problems = problems,
        )
    }

    private fun builtins(
        args: Map<String, String>,
        now: LocalDate,
        problems: MutableList<String>,
    ): Map<String, String> {
        val slash = DateTimeFormatter.ofPattern("yyyy/M/d")
        val compact = DateTimeFormatter.ofPattern("yyyyMMdd")
        val isoTime = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
        val out = LinkedHashMap<String, String>()
        val isoDate = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val weekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        out["today_slash"] = now.format(slash)
        out["tomorrow_slash"] = now.plusDays(1).format(slash)
        out["today_ymd"] = now.format(compact)
        out["tomorrow_ymd"] = now.plusDays(1).format(compact)
        out["two_weeks_date"] = now.plusDays(14).format(isoDate)
        val askedDay = args["dayofweek"]?.trim()?.lowercase()
        if (!askedDay.isNullOrEmpty()) {
            val target = weekdays.indexOfFirst { it.lowercase() == askedDay }
            if (target < 0) {
                problems += "day_of_week '${args["dayofweek"]}' is not a weekday name"
            } else {
                var days = target + 1 - now.dayOfWeek.value
                if (days <= 0) days += 7
                out["day_date"] = now.plusDays(days.toLong()).format(isoDate)
            }
        }
        val date = args["date"]?.takeIf { it.isNotBlank() }?.let { AnchorDates.parseMissionDate(it) }
        if (date != null) {
            out["date_ymd"] = date.format(compact)
            out["date_input"] = "%02d/%02d/%04d".format(date.monthValue, date.dayOfMonth, date.year)
            out["event_start"] = date.atTime(9, 0).format(isoTime)
        } else if (args.containsKey("date")) {
            problems += "date '${args["date"]}' is not a recognizable date"
        }
        return out
    }

    private fun channelLanding(channel: TaskChannel, args: Map<String, String>): Set<String>? {
        if (channel.landingByMode.isEmpty()) return channel.landing
        val mode = args["mode"] ?: "default"
        return channel.landingByMode[mode] ?: return null
    }

    private fun channelIntent(
        app: AppTaskApp,
        channel: TaskChannel,
        values: Map<String, String>,
        landing: Set<String>,
        problems: MutableList<String>,
    ): AnchorIntent? {
        val url = if (channel.url.isNotBlank()) {
            render(channel.url, values, encode = true, rawArgs = channel.rawArgs)?.also { rendered ->
                if (channel.urlPrefixes.isNotEmpty() &&
                    channel.urlPrefixes.none { rendered.startsWith(it) }
                ) {
                    return null
                }
            } ?: run {
                problems += "channel url has an unknown placeholder"
                null
            }
        } else {
            null
        }
        val text = if (channel.text.isNotBlank()) {
            render(channel.text, values, encode = false)?.also {
                if (it.isBlank()) return null
            } ?: run {
                problems += "channel text has an unknown placeholder"
                null
            }
        } else {
            null
        }
        val parameters = if (channel.parameters.isNotEmpty()) {
            val fields = LinkedHashMap<String, String>()
            for ((name, template) in channel.parameters) {
                val rendered = render(template, values, encode = false) ?: run {
                    problems += "channel parameter $name has an unknown placeholder"
                    null
                } ?: return null
                fields[name] = rendered
            }
            JsonObject(fields.mapValues { JsonPrimitive(it.value) }).toString()
        } else {
            "{}"
        }
        val base = when (channel.actionKind) {
            "system.openLink" -> AnchorIntent(
                packageName = app.packageName,
                androidAction = channel.androidAction,
                url = url.orEmpty(),
                landing = landing,
                satisfiesTyped = channel.satisfiesTyped,
                progress = channel.progress,
                actionKind = channel.actionKind,
                app = app.packageName,
                channelType = channel.type,
            )
            "system.share" -> AnchorIntent(
                packageName = app.packageName,
                androidAction = channel.androidAction,
                landing = landing,
                satisfiesTyped = channel.satisfiesTyped,
                progress = channel.progress,
                actionKind = channel.actionKind,
                text = text.orEmpty(),
                app = app.packageName,
                channelType = channel.type,
            )
            "api.call" -> AnchorIntent(
                packageName = app.packageName,
                landing = landing,
                satisfiesTyped = channel.satisfiesTyped,
                progress = channel.progress,
                actionKind = channel.actionKind,
                text = if (channel.parameters.isEmpty()) (text ?: "{}") else parameters,
                app = channel.provider.ifBlank { app.packageName },
                ref = channel.operation,
                channelType = channel.type,
            )
            "app.function" -> AnchorIntent(
                packageName = app.packageName,
                landing = landing,
                satisfiesTyped = channel.satisfiesTyped,
                progress = channel.progress,
                actionKind = channel.actionKind,
                text = if (channel.parameters.isEmpty()) (text ?: "{}") else parameters,
                app = app.packageName,
                ref = channel.function,
                channelType = channel.type,
            )
            else -> AnchorIntent(
                packageName = app.packageName,
                androidAction = channel.androidAction,
                url = url.orEmpty(),
                landing = landing,
                satisfiesTyped = channel.satisfiesTyped,
                progress = channel.progress,
                actionKind = channel.actionKind,
                text = text,
                app = app.packageName,
                channelType = channel.type,
            )
        }
        return base
    }

    private fun render(
        template: String,
        values: Map<String, String>,
        encode: Boolean,
        rawArgs: List<String> = emptyList(),
    ): String? {
        val out = StringBuilder()
        var index = 0
        while (index < template.length) {
            val open = template.indexOf('{', index)
            if (open < 0) {
                out.append(template, index, template.length)
                break
            }
            out.append(template, index, open)
            val close = template.indexOf('}', open + 1)
            if (close < 0) return null
            val name = template.substring(open + 1, close)
            if (!name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                out.append(template, open, close + 1)
            } else {
                val value = values[name] ?: return null
                val raw = name in rawArgs || name in BUILTINS
                out.append(if (encode && !raw) encode(value) else value)
            }
            index = close + 1
        }
        return out.toString()
    }

    private fun encode(value: String): String = buildString {
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "-._~") {
                append(ch)
            } else {
                append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
            }
        }
    }

    companion object {
        const val ANCHOR_TASK = "anchor"
        private val BUILTINS =
            setOf("today_slash", "tomorrow_slash", "today_ymd", "tomorrow_ymd", "date_ymd", "date_input", "event_start")
        private const val RESOURCE = "/app-tasks/app-tasks.v1.json"
        private const val HEX = "0123456789ABCDEF"
        private val json = Json { ignoreUnknownKeys = true }
        private val bundled: AppTaskCatalog by lazy {
            val stream = AppTaskCatalog::class.java.getResourceAsStream(RESOURCE)
                ?: error("missing $RESOURCE")
            parse(stream.use { it.readBytes().decodeToString() })
        }

        fun load(): AppTaskCatalog = bundled

        fun parse(jsonText: String): AppTaskCatalog {
            val root = json.parseToJsonElement(jsonText).jsonObject
            val apps = root.array("apps").map { element ->
                val app = element.jsonObject
                AppTaskApp(
                    id = app.string("id"),
                    name = app.string("name"),
                    packageName = app.string("package"),
                    anchor = app.string("anchor"),
                    tasks = app.array("tasks").map { taskElement ->
                        val task = taskElement.jsonObject
                        val anchor = (task["anchor"] as? JsonObject) ?: JsonObject(emptyMap())
                        AppTaskSpec(
                            id = task.string("id"),
                            description = task.string("description", ""),
                            params = (task["params"] as? JsonObject).orEmpty().mapValues { (_, v) ->
                                val p = v.jsonObject
                                TaskParam(
                                    type = p.string("type", "text"),
                                    required = p.bool("required") ?: true,
                                    values = p.array("values").map { it.text() },
                                    default = p.string("default", ""),
                                    description = p.string("description", ""),
                                    example = p.string("example", ""),
                                )
                            },
                            derived = (task["derived"] as? JsonObject).orEmpty().mapValues { (_, v) ->
                                val d = v.jsonObject
                                TaskDerived(
                                    source = d.string("source"),
                                    values = (d["values"] as? JsonObject).orEmpty()
                                        .mapValues { (_, value) -> value.text() },
                                )
                            },
                            channels = task.array("channels").map { c ->
                                val channel = c.jsonObject
                                TaskChannel(
                                    type = channel.string("type"),
                                    actionKind = channel.string("action"),
                                    androidAction = channel.string("android_action", ""),
                                    url = channel.string("url", ""),
                                    text = channel.string("text", ""),
                                    urlPrefixes = channel.array("url_prefixes").map { it.text() },
                                    rawArgs = channel.array("raw_args").map { it.text() },
                                    requires = (channel["requires"] as? JsonObject).orEmpty()
                                        .mapValues { (_, value) -> value.text() },
                                    provider = channel.string("provider", ""),
                                    operation = channel.string("operation", ""),
                                    function = channel.string("function", ""),
                                    parameters = (channel["parameters"] as? JsonObject).orEmpty()
                                        .mapValues { (_, value) -> value.text() },
                                    landing = channel.array("landing").map { it.text() }.toSet(),
                                    landingByMode = (channel["landing_by_mode"] as? JsonObject).orEmpty()
                                        .mapValues { (_, value) ->
                                            (value as? JsonArray).orEmpty().map { it.text() }.toSet()
                                        },
                                    progress = channel.array("progress").map { it.text() }.toSet(),
                                    satisfiesTyped = channel.bool("satisfies_typed") ?: false,
                                )
                            },
                            anchor = AnchorFallback(
                                kind = anchor.string("kind", ""),
                                mission = anchor.string("mission", ""),
                            ),
                        )
                    },
                )
            }
            return AppTaskCatalog(apps)
        }

        private fun JsonObject.array(key: String): List<kotlinx.serialization.json.JsonElement> =
            (this[key] as? JsonArray).orEmpty()

        private fun JsonObject.string(key: String, default: String? = null): String =
            this[key]?.text() ?: default ?: error("app-tasks: missing '$key'")

        private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

        private fun kotlinx.serialization.json.JsonElement.text(): String =
            (this as? JsonPrimitive)?.contentOrNull.orEmpty()

        private fun JsonObject?.orEmpty(): Map<String, kotlinx.serialization.json.JsonElement> = this ?: emptyMap()
    }
}
