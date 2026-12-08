package com.hopa.decision.anchor

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * One known multi-app anchor chain, from `spec/scenarios/<name>.json`
 * (ADR-0037). The trigger's named groups feed the steps' mission templates;
 * a `<result:<app>.<slot>>` placeholder in a mission is filled at run time
 * from the earlier step's collected value.
 */
data class ScenarioTemplate(
    val name: String,
    val description: String,
    val trigger: Regex,
    val steps: List<ScenarioTemplateStep>,
)

data class ScenarioTemplateStep(
    /** The anchor app id the step runs in ("maps", "gmail", ...). */
    val app: String,
    /** The mission kind of the app's template the step fills ("navigate"). */
    val kind: String,
    /** The mission template: `${vars}` from the trigger, `<result:...>` from earlier steps. */
    val mission: String,
    /** Extra variables the step supplies itself (a fixed subject, a forwarded body). */
    val vars: Map<String, String> = emptyMap(),
    /** `<app>.<slot>` values the step requires from earlier steps. */
    val needs: List<String> = emptyList(),
    /** The step sends something out (Gmail Send): the person is asked first. */
    val outward: Boolean = false,
)

/**
 * Reads the scenario templates shipped in the build, from
 * `spec/scenarios/<name>.json` copied into the resources under
 * `scenarios/` by the build. Python's `(?P<name>...)` trigger groups are
 * turned into Java's `(?<name>...)`, like the anchor mission patterns.
 * A missing or broken template is left out, not a crash.
 */
object ScenarioCatalog {
    /** The scenario names shipped in the build, like [AnchorCatalog.APPS]. */
    val NAMES = listOf("maps-transit-to-gmail-eta")

    fun load(names: List<String> = NAMES): List<ScenarioTemplate> = names.mapNotNull { name ->
        runCatching { template(name) }.getOrNull()
    }

    fun load(name: String): ScenarioTemplate? = runCatching { template(name) }.getOrNull()

    private val json = Json { ignoreUnknownKeys = true }

    private fun template(name: String): ScenarioTemplate {
        val root = json.parseToJsonElement(read(name)).jsonObject
        val steps = root.array("steps").map { element ->
            val step = element.jsonObject
            ScenarioTemplateStep(
                app = step.string("app"),
                kind = step.string("kind", "mission"),
                mission = step.string("mission"),
                vars = step.obj("vars").mapValues { it.value.text() },
                needs = step.array("needs").map { it.text() },
                outward = step.bool("outward"),
            )
        }
        return ScenarioTemplate(
            name = root.string("name", name),
            description = root.string("description", ""),
            trigger = Regex(
                root.string("trigger").replace("(?P<", "(?<"),
                RegexOption.IGNORE_CASE,
            ),
            steps = steps,
        )
    }

    private fun read(name: String): String {
        val stream = ScenarioCatalog::class.java.getResourceAsStream("/scenarios/$name.json")
            ?: error("missing scenarios/$name.json")
        return stream.use { it.readBytes().decodeToString() }
    }

    private fun kotlinx.serialization.json.JsonElement.text(): String =
        (this as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.string(key: String, default: String? = null): String =
        this[key]?.text() ?: default ?: error("scenario data: missing '$key'")

    private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

    private fun JsonObject.array(key: String): List<kotlinx.serialization.json.JsonElement> =
        (this[key] as? JsonArray).orEmpty()

    private fun JsonObject.obj(key: String): Map<String, kotlinx.serialization.json.JsonElement> =
        (this[key] as? JsonObject).orEmpty()
}
