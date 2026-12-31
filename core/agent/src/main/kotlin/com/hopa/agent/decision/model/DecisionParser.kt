package com.hopa.agent.decision.model

import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.json.HopaJson
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.ActionKind
import com.hopa.contracts.wire.Decision
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

private val TOOL_INVOKE = Regex(
    """invoke\s+name=["']([^"']+)["'][^>]*>([\s\S]*?)</[^>]*invoke>""",
)
private val TOOL_PARAMETER = Regex(
    """parameter\s+name=["']([^"']+)["'][^>]*>([\s\S]*?)</[^>]*parameter>""",
)
private val TOOL_MARKUP = Regex("""<\|+\s*/?\s*DSML""")

class DecisionParser {
    fun parse(raw: String, repair: (Action) -> Action = { it }): ParseOutcome {
        val text = raw.trim()
        if (text.isEmpty()) {
            return ParseOutcome(text = raw)
        }
        direct(text, repair)?.let { return it }
        dsml(text)?.let { return it }
        val objects = BalancedObjectScanner.scan(text)
        for (candidate in objects.asReversed()) {
            direct(candidate, repair)?.let { return it }
        }
        if (TOOL_MARKUP.containsMatchIn(text) || text.contains("invoke name=")) {
            return ParseOutcome(
                error = HopaError(
                    ErrorCodes.SCHEMA,
                    "the model sent tool markup instead of one action",
                ),
            )
        }
        return ParseOutcome(text = raw)
    }

    private fun direct(value: String, repair: (Action) -> Action): ParseOutcome? {
        val payload = stripFence(value)
        if (!payload.startsWith("{")) {
            return null
        }
        val element = runCatching { HopaJson.element.parseToJsonElement(payload) }.getOrNull()
            ?: return null
        val obj = element as? JsonObject ?: return null
        return decode(obj, repair)
    }

    private fun decode(raw: JsonObject, repair: (Action) -> Action): ParseOutcome {
        val obj = if (raw.containsKey("isPayment")) JsonObject(raw.filterKeys { key -> key != "isPayment" }) else raw
        val rawKind = obj["kind"]?.asString()
        if (rawKind == "finish" || rawKind == "done") {
            return ParseOutcome(text = obj.toString())
        }
        if (rawKind != null) {
            val kind = KIND_ALIASES[rawKind] ?: rawKind
            if (ActionKind.fromWire(kind) == null) {
                return ParseOutcome(
                    error = HopaError(ErrorCodes.SCHEMA, "unknown action kind: $rawKind"),
                )
            }
            return actionDecision(obj, kind, repair)
        }
        // A payload-shaped object (`{"alarms": ...}`) is the model answering with
        // data, not an action. Treat it as text instead of a schema failure.
        val decisionKeys = listOf("action", "say", "done", "needUser")
        if (decisionKeys.none { obj.containsKey(it) }) {
            return ParseOutcome(text = raw.toString())
        }
        val decision = runCatching {
            HopaJson.element.decodeFromJsonElement(Decision.serializer(), obj)
        }.getOrElse {
            return ParseOutcome(
                error = HopaError(ErrorCodes.SCHEMA, "invalid decision: ${it.message}"),
            )
        }
        val repaired = decision.action?.let { decision.copy(action = repair(it)) } ?: decision
        val validation = DecisionRules.validate(repaired)
        if (!validation.valid) {
            return ParseOutcome(
                error = HopaError(
                    validation.errorCode ?: ErrorCodes.SCHEMA,
                    validation.message ?: "invalid decision",
                ),
            )
        }
        return ParseOutcome(decision = repaired)
    }

    private fun actionDecision(obj: JsonObject, kind: String, repair: (Action) -> Action): ParseOutcome {
        val action = repair(
            Action(
                schemaVersion = obj["schemaVersion"]?.asString() ?: "1",
                kind = kind,
                ref = obj["ref"]?.asString() ?: obj["target"]?.asString(),
                text = obj["text"]?.asString(),
                x = obj["x"]?.asInt(),
                y = obj["y"]?.asInt(),
                toX = obj["toX"]?.asInt(),
                toY = obj["toY"]?.asInt(),
                app = obj["app"]?.asString(),
                url = obj["url"]?.asString(),
                direction = obj["direction"]?.asString(),
                frames = obj["frames"]?.asInt(),
                intervalMs = obj["intervalMs"]?.asInt(),
                waitForChange = obj["waitForChange"]?.asBoolean(),
                timeoutMs = obj["timeoutMs"]?.asInt() ?: 3000,
            ),
        )
        val decision = Decision(
            action = action,
            say = obj["say"]?.asString() ?: "",
            done = false,
            needUser = false,
        )
        // The flat `{"kind": ...}` shape skips the Decision decoder, so it must
        // be checked against the same table as the nested shape. Otherwise a
        // targetless tap would reach the executor and fail there instead.
        val validation = DecisionRules.validate(decision)
        if (!validation.valid) {
            return ParseOutcome(
                error = HopaError(
                    validation.errorCode ?: ErrorCodes.SCHEMA,
                    validation.message ?: "invalid action",
                ),
            )
        }
        return ParseOutcome(decision = decision)
    }

    /**
     * Some OpenAI-compatible models answer with their tool-call syntax instead of
     * the JSON this loop asks for, for example DeepSeek's
     * ``<||DSML||invoke name="ui.launch">``. The action is the same; read it.
     */
    private fun dsml(value: String): ParseOutcome? {
        if (!value.contains("invoke name=") && !value.contains("DSML")) {
            return null
        }
        val invoke = TOOL_INVOKE.find(value) ?: return null
        val kind = invoke.groupValues[1].trim()
        if (ActionKind.fromWire(kind) == null) {
            return ParseOutcome(
                error = HopaError(ErrorCodes.SCHEMA, "unknown action kind: $kind"),
            )
        }
        val params = mutableMapOf<String, String>()
        for (parameter in TOOL_PARAMETER.findAll(invoke.groupValues[2])) {
            params[parameter.groupValues[1].trim()] = parameter.groupValues[2].trim()
        }
        val action = Action(
            schemaVersion = "1",
            kind = kind,
            ref = params["ref"] ?: params["target"],
            text = params["text"],
            x = params["x"]?.toIntOrNull(),
            y = params["y"]?.toIntOrNull(),
            toX = params["toX"]?.toIntOrNull(),
            toY = params["toY"]?.toIntOrNull(),
            app = params["app"],
            url = params["url"],
            direction = params["direction"],
            frames = params["frames"]?.toIntOrNull(),
            intervalMs = params["intervalMs"]?.toIntOrNull(),
            waitForChange = params["waitForChange"]?.toBooleanStrictOrNull(),
            timeoutMs = params["timeoutMs"]?.toIntOrNull() ?: 3000,
        )
        return ParseOutcome(
            decision = Decision(
                action = action,
                say = "",
                done = false,
                needUser = false,
            ),
        )
    }

    private fun stripFence(value: String): String {
        var text = value.trim()
        if (text.startsWith("```")) {
            text = text.replaceFirst(Regex("^```[a-zA-Z]*\\s*"), "")
            text = text.replace(Regex("```\\s*$"), "")
        }
        return text.trim()
    }

    private fun JsonElement.asString(): String? = runCatching {
        jsonPrimitive.contentOrNull
    }.getOrNull()

    private fun JsonElement.asInt(): Int? = runCatching {
        jsonPrimitive.intOrNull
    }.getOrNull()

    private fun JsonElement.asBoolean(): Boolean? = runCatching {
        when (val value = jsonPrimitive.contentOrNull?.trim()?.lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }.getOrNull()

    private companion object {
        /** Common short spellings a provider may invent for the same screen action. */
        val KIND_ALIASES = mapOf(
            "tap" to "ui.tap",
            "click" to "ui.tap",
            "doubleTap" to "ui.doubleTap",
            "longPress" to "ui.longPress",
            "type" to "ui.type",
            "input" to "ui.type",
            "swipe" to "ui.swipe",
            "scroll" to "ui.scroll",
            "back" to "ui.back",
            "home" to "ui.home",
            "launch" to "ui.launch",
            "openApp" to "ui.launch",
            "wait" to "ui.wait",
            "observe" to "ui.observe",
            "readScreen" to "ui.readScreen",
            "screenshot" to "ui.readScreen",
        )
    }
}
