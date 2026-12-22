package com.hopa.decision.anchor

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Reads the generated model-facing anchor capability manifest
 * (`spec/anchors/capabilities.v1.json`, copied to resources under
 * `anchors/`). The planner renders prompts and skills from this one document;
 * the regex patterns in `app.json` remain the execution gate only.
 */
object AnchorCapabilityCatalog {
    private val json = Json { ignoreUnknownKeys = true }

    private val shipped: List<AnchorCapability> by lazy { readShipped() }

    /** All shipped capabilities, or an empty list when the manifest is missing. */
    fun load(): List<AnchorCapability> = shipped

    private fun readShipped(): List<AnchorCapability> = runCatching {
        val text = AnchorCapabilityCatalog::class.java
            .getResourceAsStream("/anchors/capabilities.v1.json")
            ?.use { it.readBytes().decodeToString() }
            ?: error("missing anchors/capabilities.v1.json")
        parse(text)
    }.getOrDefault(emptyList())

    fun parse(text: String): List<AnchorCapability> {
        val root = json.parseToJsonElement(text).jsonObject
        return (root["apps"] as? JsonArray).orEmpty().map { element ->
            val app = element.jsonObject
            AnchorCapability(
                id = app.string("id"),
                name = app.string("name", app.string("id")),
                packageName = app.string("package", ""),
                sends = app.bool("sends"),
                values = app.array("values").map { it.text() },
                missions = app.array("missions").map { mission(it.jsonObject) },
                tasks = app.array("tasks").map { task(it.jsonObject) },
            )
        }
    }

    /** The compact index an external planner reads before asking for one app's detail. */
    fun compactDigest(capabilities: List<AnchorCapability>): String = buildString {
        for (app in capabilities) {
            append("- ").append(app.id).append(" — ").append(app.name)
            if (app.packageName.isNotBlank()) append(" (").append(app.packageName).append(")")
            if (app.sends) append(" [sends; HOPA asks before an outward send runs]")
            append("\n")
            val missions = app.missions.joinToString("; ") { mission ->
                mission.kind + if (mission.description.isNotBlank()) " — ${mission.description}" else ""
            }
            if (missions.isNotBlank()) append("  missions: ").append(missions).append("\n")
            if (app.tasks.isNotEmpty()) {
                val tasks = app.tasks.joinToString("; ") { task ->
                    task.id + if (task.description.isNotBlank()) " — ${task.description}" else ""
                }
                append("  tasks: ").append(tasks).append("\n")
            }
            if (app.values.isNotEmpty()) {
                append("  values it can carry back: ").append(app.values.joinToString(", ")).append("\n")
            }
        }
    }

    /** The detailed capability of one app: mission shapes, slots, templates and examples. */
    fun detail(app: AnchorCapability): String = buildString {
        append(app.id).append(" — ").append(app.name)
        if (app.packageName.isNotBlank()) append(" (").append(app.packageName).append(")")
        if (app.sends) append("\nThis app sends things out; HOPA asks the person before an outward send runs.")
        append("\nMISSIONS:\n")
        for (mission in app.missions) {
            append("- ").append(mission.kind)
            if (mission.description.isNotBlank()) append(" — ").append(mission.description)
            append("\n")
            if (mission.fields.isNotEmpty()) {
                append("  fields: ").append(
                    mission.fields.entries.joinToString(", ") { (name, type) -> "$name: $type" },
                ).append("\n")
            }
            for ((name, choices) in mission.choices) {
                append("  ").append(name).append(" must be one of: ")
                    .append(choices.joinToString(", ")).append("\n")
            }
            for ((name, value) in mission.defaults) {
                append("  ").append(name).append(" defaults to ").append(value).append("\n")
            }
            for (template in mission.templates) {
                append("  say like: ").append(template).append("\n")
            }
            for (example in mission.examples.take(1)) {
                append("  example: ").append(example).append("\n")
            }
        }
        if (app.tasks.isNotEmpty()) {
            append("TASKS:\n")
            for (task in app.tasks) {
                append("- ").append(task.id)
                if (task.description.isNotBlank()) append(" — ").append(task.description)
                append("\n")
                for ((name, param) in task.params) {
                    append("  ").append(name).append(": ").append(param.type)
                    if (!param.required) append("?")
                    if (param.values.isNotEmpty()) append(" (").append(param.values.joinToString("|")).append(")")
                    if (param.default.isNotBlank()) append(" default ").append(param.default)
                    if (param.description.isNotBlank()) append(" — ").append(param.description)
                    append("\n")
                }
            }
        }
        if (app.values.isNotEmpty()) {
            append("VALUES IT CAN CARRY BACK: ").append(app.values.joinToString(", ")).append("\n")
        }
    }

    /** The inline capability text for an on-device planner (no lookup round trip). */
    fun inlineDigest(capabilities: List<AnchorCapability>): String = buildString {
        for (app in capabilities) {
            append("- ").append(app.id).append(" — ").append(app.name)
            if (app.packageName.isNotBlank()) append(" (").append(app.packageName).append(")")
            if (app.sends) append(" [sends; HOPA asks before an outward send runs]")
            append("\n")
            for (mission in app.missions) {
                append("  ").append(mission.kind)
                if (mission.description.isNotBlank()) append(" — ").append(mission.description)
                append("\n")
                if (mission.fields.isNotEmpty()) {
                    append("    fields: ").append(
                        mission.fields.entries.joinToString(", ") { (name, type) -> "$name: $type" },
                    ).append("\n")
                }
                for ((name, choices) in mission.choices) {
                    append("    ").append(name).append(" must be one of: ")
                        .append(choices.joinToString(", ")).append("\n")
                }
                for ((name, value) in mission.defaults) {
                    append("    ").append(name).append(" defaults to ").append(value).append("\n")
                }
                if (mission.templates.isNotEmpty()) {
                    append("    say like: ").append(mission.templates.first()).append("\n")
                } else if (mission.examples.isNotEmpty()) {
                    append("    example: ").append(mission.examples.first()).append("\n")
                }
            }
            if (app.tasks.isNotEmpty()) {
                append("  tasks:\n")
                for (task in app.tasks) {
                    append("    ").append(task.id)
                    if (task.description.isNotBlank()) append(" — ").append(task.description)
                    append("\n")
                    for ((name, param) in task.params) {
                        append("      ").append(name).append(": ").append(param.type)
                        if (!param.required) append("?")
                        if (param.values.isNotEmpty()) {
                            append(" (").append(param.values.joinToString("|")).append(")")
                        }
                        if (param.default.isNotBlank()) append(" default ").append(param.default)
                        append("\n")
                    }
                }
            }
            if (app.values.isNotEmpty()) {
                append("  values it can carry back: ").append(app.values.joinToString(", ")).append("\n")
            }
        }
    }

    private fun mission(obj: JsonObject): AnchorCapabilityMission = AnchorCapabilityMission(
        kind = obj.string("kind"),
        description = obj.string("description", ""),
        fields = obj.obj("fields").mapValues { (_, value) -> value.text() },
        choices = obj.obj("choices").mapValues { (_, value) ->
            (value as? JsonArray).orEmpty().map { it.text() }
        },
        defaults = obj.obj("defaults").mapValues { (_, value) -> value.text() },
        templates = obj.array("templates").map { it.text() },
        examples = obj.array("examples").map { it.text() },
    )

    private fun task(obj: JsonObject): AnchorCapabilityTask = AnchorCapabilityTask(
        id = obj.string("id"),
        description = obj.string("description", ""),
        params = obj.obj("params").mapValues { (_, value) ->
            val param = value.jsonObject
            AnchorCapabilityParam(
                type = param.string("type", "text"),
                required = param.bool("required", true),
                description = param.string("description", ""),
                values = param.array("values").map { it.text() },
                default = param.string("default", ""),
                example = param.string("example", ""),
            )
        },
    )

    private fun JsonElement.text(): String = (this as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.string(key: String, default: String? = null): String {
        val value = this[key]?.text()
        return if (value.isNullOrEmpty() && default != null) default else value.orEmpty()
    }

    private fun JsonObject.bool(key: String, default: Boolean = false): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: default

    private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty().toList()

    private fun JsonObject.obj(key: String): Map<String, JsonElement> = (this[key] as? JsonObject).orEmpty()
}
