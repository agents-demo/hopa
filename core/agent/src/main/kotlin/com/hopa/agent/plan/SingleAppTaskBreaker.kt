package com.hopa.agent.plan

import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelRequest
import com.hopa.decision.task.AppTask
import com.hopa.decision.task.AppTaskTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The model break prompt for single-app tasks (ADR-0037, revised).
 *
 * One call turns the request into the tool's structured contract
 * `{app, task, arguments}` using the app-tasks catalog digest. The model never
 * writes URLs, intents or API payloads; the one-app [AppTaskTool] resolves the
 * channels and the anchor fallback from the single JSON catalog. A multi-app
 * request answers `{"multi":true}` so the multi-app orchestrator handles the
 * app chain. An invalid/unlisted task comes back as a miss, never guessed.
 */
class SingleAppTaskBreaker(
    private val model: ModelPort,
    private val tool: AppTaskTool = AppTaskTool(),
) {
    suspend fun breakTask(goal: String): TaskBreakResult {
        if (goal.isBlank()) return TaskBreakResult(reason = "empty goal")
        val request = ModelRequest(
            messages = listOf(
                ModelMessage("system", system()),
                ModelMessage("user", "REQUEST: $goal\n\nReturn the JSON task for this app."),
            ),
            maxTokens = 300,
        )
        val reply = runCatching { model.complete(request) }
            .getOrElse { error ->
                return TaskBreakResult(reason = "model failed: ${error.message ?: "unknown"}")
            }
        return parse(reply.text).copy(usage = reply.usage)
    }

    private fun system(): String = buildString {
        append(
            "You break one request into one structured app task for HOPA, an agent acting on an " +
                "Android phone. You never act.\n",
        )
        append(
            "Reply with exactly one JSON object: " +
                "{\"app\":\"<app id>\",\"task\":\"<task id>\",\"arguments\":{...}}.\n",
        )
        append(
            "Use only the app and task ids in the CATALOG below, and only the declared arguments. " +
                "Do not write URLs, intents, API payloads or steps; the tool builds them.\n",
        )
        append(
            "If no listed task matches but one app is clearly the target, use the app's " +
                "\"anchor\" task with the user's request for that app in the \"request\" argument.\n",
        )
        append(
            "If the request needs actions in more than one app, reply exactly {\"multi\":true}; " +
                "the multi-app orchestrator handles that case.\n",
        )
        append("Do not invent values; leave an optional argument out when it was not said.\n\n")
        append("CATALOG:\n")
        append(tool.catalog.promptDigest())
    }

    private fun parse(text: String): TaskBreakResult {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return TaskBreakResult(reason = "no JSON object in the reply")
        val root = runCatching {
            Json.parseToJsonElement(text.substring(start, end + 1)).jsonObject
        }.getOrNull() ?: return TaskBreakResult(reason = "the reply is not a JSON object")
        if ((root["multi"] as? JsonPrimitive)?.booleanOrNull == true) {
            return TaskBreakResult(multi = true)
        }
        val app = (root["app"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val task = (root["task"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        if (app.isEmpty() || task.isEmpty()) {
            return TaskBreakResult(reason = "the reply names no app and task")
        }
        val arguments = ((root["arguments"] as? JsonObject).orEmpty()).mapValues { (_, value) ->
            (value as? JsonPrimitive)?.contentOrNull.orEmpty()
        }
        val resolved = tool.resolve(AppTask(app, task, arguments))
            ?: return TaskBreakResult(reason = "app '$app' is not in the task catalog")
        if (!resolved.ok) {
            return TaskBreakResult(reason = resolved.problems.joinToString("; "))
        }
        val canonical = AppTask(
            app = resolved.app.id,
            task = resolved.spec?.id ?: task,
            arguments = resolved.args,
        )
        return TaskBreakResult(task = canonical)
    }
}
