package com.hopa.agent.plan

import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.model.ModelWithGrammar
import com.hopa.contracts.ports.InstalledApp
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.MissionParser

/**
 * The model-driven step planner (ADR-0037, revised): the model reads the goal
 * and the steps already done, picks the next app, and - when the app is
 * anchor-supported - formalizes the prompt into the app's own mission shape
 * (the catalogue and spec: `spec/anchors/<app>/app.json → missions[]`). The
 * formalized mission is re-parsed with [MissionParser] before anything runs;
 * a fill that does not parse hands the sub-goal to the general loop instead of
 * guessing. When no anchor app covers the step the model routes it to the
 * general loop (`model: ...`), which opens the app and acts through the
 * device interface. One step per call: the orchestrator feeds the anchor's
 * result back and asks for the next step.
 */
class AnchorPlanSource(
    private val model: ModelPort,
    /** The anchor apps in the build; read per call so an update applies next time. */
    private val anchors: suspend () -> List<AnchorApp>,
    /** Installed apps, so the planner does not route to an app the phone lacks. */
    private val installedApps: suspend () -> List<InstalledApp> = { emptyList() },
) : StepPlanner {
    override suspend fun next(
        goal: String,
        results: List<MissionResult>,
        collected: Map<String, String>,
    ): PlanDecision {
        val apps = runCatching { anchors() }.getOrDefault(emptyList())
        if (apps.isEmpty()) {
            // No anchors shipped: the general loop is the only path.
            return PlanDecision(PlannedStep.Model(goal))
        }
        val installed = runCatching { installedApps() }.getOrDefault(emptyList())
        val request = ModelRequest(
            messages = listOf(
                ModelMessage("system", system(apps)),
                ModelMessage("user", user(goal, results, collected, apps, installed)),
            ),
            // Reasoning models can spend the completion budget before the one
            // planning line, leaving an empty reply at 300 tokens.
            maxTokens = 1200,
            reasoningEffort = "low",
        )
        var usage = ModelUsage()
        var text = ""
        for (attempt in 1..MAX_ATTEMPTS) {
            val reply = runCatching {
                val grammar = model as? ModelWithGrammar
                if (grammar != null) {
                    grammar.complete(request, grammarFor(apps))
                } else {
                    model.complete(request)
                }
            }.getOrNull()
            if (reply != null) {
                usage = usage.plus(reply.usage)
                text = reply.text
            }
            if (text.isNotBlank()) break
        }
        return PlanDecision(
            // A failed or empty reply is no step, not "done": the caller must
            // not report a goal finished when nothing planned it.
            step = text.takeIf { it.isNotBlank() }?.let { parse(it, apps, goal) },
            usage = usage,
        )
    }

    /**
     * One reply line -> one step, or null when there is no usable line. The
     * target names the app ("maps"), the general loop ("model") or the end
     * ("done"). An anchor mission that does not parse against the app's
     * patterns falls back to the general loop with the formalized text as its
     * goal; the loop is the honest generalist, the anchor never runs a mission
     * it cannot read.
     */
    private fun parse(reply: String, apps: List<AnchorApp>, goal: String): PlannedStep? {
        val line = reply.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: return null
        val colon = line.indexOf(':')
        val target = if (colon > 0) line.substring(0, colon).trim() else line.trim()
        val text = if (colon > 0) line.substring(colon + 1).trim() else ""
        when (target) {
            "done" -> return PlannedStep.Done(text)
            "model" -> return PlannedStep.Model(text.ifBlank { goal })
        }
        val app = apps.firstOrNull { it.id.equals(target, ignoreCase = true) || it.name == target }
            ?: return PlannedStep.Model(goal)
        if (text.isBlank()) return PlannedStep.Model(goal)
        val probe = text.replace(RESULT_SLOT, "a value")
        val parsed = MissionParser.parse(app, probe)
        return if (parsed.status == "OK") {
            PlannedStep.Anchor(app = app.id.ifBlank { app.name }, mission = text)
        } else {
            PlannedStep.Model(text)
        }
    }

    private fun system(apps: List<AnchorApp>): String = buildString {
        append(
            "You plan one app step at a time for HOPA, an agent acting on an Android phone. " +
                "You never act and never tap: you only name the next step of the goal.\n",
        )
        append(
            "When one of the ANCHOR APPS below covers the next part of the goal, write its mission " +
                "in the app's own shape with the values filled in. Prefer the anchor: it runs the whole " +
                "app flow by itself, exactly and without tokens.\n",
        )
        append(
            "When no anchor app covers the next part, write \"model: <the step in plain words>\"; " +
                "the general loop opens the app and acts through the phone's screen.\n",
        )
        append(
            "A model step must be the whole app-level part of the goal with every name, date, " +
                "time, number and description, not one tap or one screen field; the general loop " +
                "plans the taps itself and can use system actions such as system.addEvent.\n",
        )
        append(
            "When the whole goal is already done, write \"done: <the answer the person reads>\".\n",
        )
        append("One step per reply. Use the results of the steps already done; never invent new values.\n")
        append(
            "Reply with exactly one line: <target>: <text>, where target is one of the app ids below, " +
                "\"model\" or \"done\".\n\n",
        )
        append(digest(apps))
    }

    /** The catalogue and spec the planner consults: each app's mission shapes. */
    /** The catalogue and spec the planner consults: each app's mission shapes. */
    private fun digest(apps: List<AnchorApp>): String = buildString {
        for (app in apps) {
            append("- ").append(app.id.ifBlank { app.name }).append(" — ").append(app.name)
            append(" (").append(app.packageName).append(")")
            if (app.verifySend != null) {
                append("; a send mission sends a real message, and HOPA asks the person before it runs")
            }
            append("\n")
            for (spec in app.missions.distinctBy { it.kind }) {
                append("  ").append(spec.kind).append(": ").append(hint(spec.pattern.pattern)).append("\n")
            }
        }
    }

    /**
     * The pattern with its regex noise stripped, so the model sees the mission
     * shape with the named slots: `send|write|compose ... to <to> subject
     * "<subject>" saying "<body>"`.
     */
    private fun hint(pattern: String): String = pattern
        .removePrefix("^.*?").removePrefix("^")
        .removeSuffix("$")
        .replace("\\b", "")
        .replace("(?P<", "<")
        .replace("(?:", "(")
        .replace("\\s+", " ")
        .replace("\\s", " ")
        .replace(Regex("""\(\?![^)]*\)"""), "")
        .replace(Regex("""\[\^"\]\+\??"""), "...")
        .replace(Regex("""\.\+\?"""), "...")
        .replace(Regex("""\.\*\?"""), "...")

    private fun user(
        goal: String,
        results: List<MissionResult>,
        collected: Map<String, String>,
        apps: List<AnchorApp>,
        installed: List<InstalledApp>,
    ): String = buildString {
        append("GOAL: ").append(goal).append("\n")
        append("STEPS ALREADY DONE:\n")
        if (results.isEmpty()) {
            append("- none\n")
        } else {
            for (result in results) {
                append("- step ").append(result.step).append(" (").append(result.app).append("): ")
                    .append(result.status).append(" — ").append(result.answer).append("\n")
            }
            if (collected.isNotEmpty()) {
                append("VALUES THE DONE STEPS CARRIED: ")
                append(collected.entries.joinToString(", ") { (key, value) -> "$key=$value" })
                append("\n")
            }
        }
        if (installed.isNotEmpty()) {
            append("APPS ON THIS PHONE: ")
            append(
                installed.map { it.label.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_INSTALLED)
                    .joinToString(", "),
            )
            append("\n")
        }
        append("PLAN THE NEXT STEP.")
    }

    /** The sampler constraint for on-device models that support one. */
    private fun grammarFor(apps: List<AnchorApp>): String {
        val targets = apps.map { it.id.ifBlank { it.name } }.distinct() + listOf("model", "done")
        return """
            root ::= ws target ": " text nl? ws
            target ::= ${targets.joinToString(" | ") { "\"$it\"" }}
            text ::= [^\n]{1,240}
            ws ::= [ \t]*
            nl ::= "\n"
        """.trimIndent()
    }

    private companion object {
        const val MAX_ATTEMPTS = 2
        const val MAX_INSTALLED = 40
        val RESULT_SLOT = Regex("""<result:[A-Za-z0-9]+\.[A-Za-z0-9_]+>""")
    }
}
