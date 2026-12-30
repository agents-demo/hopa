package com.hopa.agent.plan

import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.model.ModelWithGrammar
import com.hopa.contracts.ports.InstalledApp
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorCapability
import com.hopa.decision.anchor.AnchorCapabilityCatalog
import com.hopa.decision.anchor.AnchorCapabilityMission
import com.hopa.decision.anchor.MissionParser
import kotlinx.coroutines.CancellationException

/**
 * The multi-app model orchestrator (ADR-0037, revised): the model reads the
 * goal and the steps already done, picks the next app, and formalizes that
 * single-app step in the app's mission shape. The capability manifest is
 * generated from the anchor data (`spec/anchors/capabilities.v1.json`); no
 * regex or hand-written app-specific prompt sentence reaches the model.
 *
 * External models get the compact capability index and may ask for one app's
 * detail with a `lookup: <app>` skill line before planning; on-device models
 * get the compact manifest inline and a sampler grammar. The orchestrator
 * hands each step to the one-app task tool, which tries the catalog's deep
 * links/intents/internal APIs and falls back to the anchor; an app without an
 * anchor runs in the general loop (`model: ...`). One step per call: the
 * orchestrator feeds the result back and asks for the next.
 */
class AnchorPlanSource(
    private val model: ModelPort,
    /** The anchor apps in the build; read per call so an update applies next time. */
    private val anchors: suspend () -> List<AnchorApp>,
    /**
     * True when the configured model is external (API/server); false for
     * on-device. Required on purpose: Android's settings-backed port wraps
     * both kinds, so the wiring boundary must say which one is active.
     */
    private val externalModel: suspend () -> Boolean,
    /** Installed apps, so the planner does not route to an app the phone lacks. */
    private val installedApps: suspend () -> List<InstalledApp> = { emptyList() },
    /** The generated capability manifest; read per call for the same reason. */
    private val capabilities: suspend () -> List<AnchorCapability> = {
        AnchorCapabilityCatalog.load()
    },
    /** How many `lookup: <app>` skill requests one planner step may make. */
    private val maxLookups: Int = 4,
) : StepPlanner {
    override suspend fun next(
        goal: String,
        results: List<MissionResult>,
        collected: Map<String, String>,
    ): PlanDecision {
        val apps = try {
            anchors()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        }
        if (apps.isEmpty()) {
            // No anchors shipped: the general loop is the only path.
            return PlanDecision(PlannedStep.Model(goal))
        }
        val installed = try {
            installedApps()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        }
        val manifest = try {
            capabilities()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        }
        // Only apps present in the build and (when known) installed on the
        // phone are offered. A missing manifest entry falls back to a clean
        // capability view built from the anchor app without its regexes.
        val available = apps.filter { app ->
            val capability = manifest.firstOrNull { matches(it, app) } ?: fallbackCapability(app)
            installed.isEmpty() || installed.any { matchesCapability(capability, it) }
        }.map { app -> manifest.firstOrNull { matches(it, app) } ?: fallbackCapability(app) }
        if (available.isEmpty()) {
            return PlanDecision(PlannedStep.Model(goal))
        }
        val external = try {
            externalModel()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            true
        }
        return if (external) {
            planExternal(goal, results, collected, apps, installed, available)
        } else {
            planLocal(goal, results, collected, apps, installed, available)
        }
    }

    private suspend fun planExternal(
        goal: String,
        results: List<MissionResult>,
        collected: Map<String, String>,
        apps: List<AnchorApp>,
        installed: List<InstalledApp>,
        available: List<AnchorCapability>,
    ): PlanDecision {
        val messages = mutableListOf(
            ModelMessage("system", systemExternal(available)),
            ModelMessage("user", user(goal, results, collected, installed)),
        )
        var usage = ModelUsage()
        var lookups = 0
        var corrections = 0
        while (true) {
            // Reasoning models can spend the completion budget before the one
            // planning line, leaving an empty reply at a smaller budget.
            val request = ModelRequest(
                messages = messages.toList(),
                maxTokens = 1200,
                reasoningEffort = "low",
            )
            var reply: ModelReply? = null
            for (attempt in 1..MAX_ATTEMPTS) {
                val result = try {
                    model.complete(request)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (result != null) {
                    usage = usage.plus(result.usage)
                    reply = result
                }
                if (!reply?.text.isNullOrBlank()) break
            }
            if (reply == null) {
                return PlanDecision(
                    step = null,
                    usage = usage,
                    error = HopaError(ErrorCodes.MODEL, "the planner model call failed"),
                )
            }
            val trimmed = reply.text.trim()
            val line = firstLine(trimmed)
                ?: return PlanDecision(
                    step = null,
                    usage = usage,
                    error = HopaError(ErrorCodes.MODEL, "the planner returned no step"),
                )
            val lookup = lookupTarget(line)
            if (lookup != null) {
                if (lookups >= maxLookups) {
                    return PlanDecision(
                        step = null,
                        usage = usage,
                        error = HopaError(ErrorCodes.MODEL, "the planner asked for too many app lookups"),
                    )
                }
                lookups += 1
                val found = available.firstOrNull {
                    it.id.equals(lookup, ignoreCase = true) || it.name.equals(lookup, ignoreCase = true)
                }
                val answer = if (found != null) {
                    "CAPABILITY FOR ${found.id}:\n" + AnchorCapabilityCatalog.detail(found)
                } else {
                    "No anchor app '$lookup' is supported. Supported anchor apps: " +
                        available.joinToString(", ") { it.id }
                }
                messages += ModelMessage("assistant", line)
                messages += ModelMessage(
                    "user",
                    answer + "\n\nPLAN THE NEXT STEP. Reply with one line: <target>: <text>,\n" +
                        "where target is an app id above, \"model\" or \"done\".",
                )
                continue
            }
            // A reply that names a supported app but writes a mission the
            // app's parser rejects gets one corrective round with that app's
            // clean capability detail, instead of silently dropping into the
            // general loop and burning tokens there.
            val target = line.substringBefore(':').trim()
            val text = line.substringAfter(':', "").trim()
            val continuation = trimmed.lineSequence()
                .dropWhile { it.trim().isEmpty() || it.trim() == line }
                .joinToString("\n") { it.trimEnd() }
                .trim()
            val joined = listOf(text, continuation).filter { it.isNotEmpty() }.joinToString("\n")
            val capability = available.firstOrNull {
                it.id.equals(target, ignoreCase = true) || it.name.equals(target, ignoreCase = true)
            }
            if (capability != null && corrections < MAX_CORRECTIONS) {
                val app = apps.firstOrNull { matches(capability, it) }
                val valid = app != null && listOf(joined, text).distinct().any { candidate ->
                    if (candidate.isBlank()) return@any false
                    val parsed = MissionParser.parse(app, candidate.replace(RESULT_SLOT, "a value"))
                    parsed.status == "OK" &&
                        parsed.kind?.let { kind -> capability.missions.any { it.kind == kind } } == true
                }
                if (!valid) {
                    corrections += 1
                    messages += ModelMessage("assistant", line)
                    messages += ModelMessage(
                        "user",
                        "That is not a valid ${capability.id} mission. CAPABILITY FOR ${capability.id}:\n" +
                            AnchorCapabilityCatalog.detail(capability) +
                            "\n\nReply with one line in the mission's own shape, or \"model: <text>\" " +
                            "only when no anchor app covers the step.",
                    )
                    continue
                }
            }
            val step = parse(reply.text, apps, available, goal)
            return if (step == null) {
                PlanDecision(
                    step = null,
                    usage = usage,
                    error = HopaError(ErrorCodes.MODEL, "the planner returned no step"),
                )
            } else {
                PlanDecision(step = step, usage = usage)
            }
        }
    }

    private suspend fun planLocal(
        goal: String,
        results: List<MissionResult>,
        collected: Map<String, String>,
        apps: List<AnchorApp>,
        installed: List<InstalledApp>,
        available: List<AnchorCapability>,
    ): PlanDecision {
        val messages = mutableListOf(
            ModelMessage("system", systemLocal(available)),
            ModelMessage("user", user(goal, results, collected, installed)),
        )
        var usage = ModelUsage()
        var lookups = 0
        var corrections = 0
        while (true) {
            val request = ModelRequest(
                messages = messages.toList(),
                // Reasoning models can spend the completion budget before the one
                // planning line, leaving an empty reply at a smaller budget.
                maxTokens = 1200,
                reasoningEffort = "low",
            )
            var text = ""
            for (attempt in 1..MAX_ATTEMPTS) {
                val reply = try {
                    val grammar = model as? ModelWithGrammar
                    if (grammar != null) {
                        grammar.complete(request, grammarFor(available))
                    } else {
                        model.complete(request)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (reply != null) {
                    usage = usage.plus(reply.usage)
                    text = reply.text
                }
                if (text.isNotBlank()) break
            }
            if (text.isBlank()) {
                return PlanDecision(
                    step = null,
                    usage = usage,
                    error = HopaError(ErrorCodes.MODEL, "the planner model call failed"),
                )
            }
            val line = firstLine(text)
                ?: return PlanDecision(
                    step = null,
                    usage = usage,
                    error = HopaError(ErrorCodes.MODEL, "the planner returned no step"),
                )
            val lookup = lookupTarget(line)
            if (lookup != null) {
                if (lookups >= maxLookups) {
                    return PlanDecision(
                        step = null,
                        usage = usage,
                        error = HopaError(ErrorCodes.MODEL, "the planner asked for too many app lookups"),
                    )
                }
                lookups += 1
                val found = available.firstOrNull {
                    it.id.equals(lookup, ignoreCase = true) || it.name.equals(lookup, ignoreCase = true)
                }
                val answer = if (found != null) {
                    "CAPABILITY FOR ${found.id}:\n" + AnchorCapabilityCatalog.detail(found)
                } else {
                    "No anchor app '$lookup' is supported. Supported anchor apps: " +
                        available.joinToString(", ") { it.id }
                }
                messages += ModelMessage("assistant", line)
                messages += ModelMessage(
                    "user",
                    answer + "\n\nPLAN THE NEXT STEP. Reply with one line: <target>: <text>.",
                )
                continue
            }
            val target = line.substringBefore(':').trim()
            val missionText = line.substringAfter(':', "").trim()
            val capability = available.firstOrNull {
                it.id.equals(target, ignoreCase = true) || it.name.equals(target, ignoreCase = true)
            }
            if (capability != null && corrections < MAX_CORRECTIONS) {
                val app = apps.firstOrNull { matches(capability, it) }
                val probe = missionText.replace(RESULT_SLOT, "a value")
                val parsed = if (app != null && missionText.isNotBlank()) {
                    MissionParser.parse(app, probe)
                } else {
                    null
                }
                val valid = parsed?.status == "OK" &&
                    parsed.kind?.let { kind -> capability.missions.any { it.kind == kind } } == true
                if (!valid) {
                    corrections += 1
                    messages += ModelMessage("assistant", line)
                    messages += ModelMessage(
                        "user",
                        "That is not a valid ${capability.id} mission. CAPABILITY FOR ${capability.id}:\n" +
                            AnchorCapabilityCatalog.detail(capability) +
                            "\n\nReply with one line in the mission's own shape, or \"model: <text>\" " +
                            "only when no anchor app covers the step.",
                    )
                    continue
                }
            }
            val step = parse(text, apps, available, goal)
            // A failed or empty reply is no step, not "done": the caller must not
            // report a goal finished when nothing planned it.
            return if (step == null) {
                PlanDecision(
                    step = null,
                    usage = usage,
                    error = HopaError(ErrorCodes.MODEL, "the planner returned no step"),
                )
            } else {
                PlanDecision(step = step, usage = usage)
            }
        }
    }

    /**
     * One reply line -> one step, or null when there is no usable line. The
     * target names the app ("maps"), the general loop ("model") or the end
     * ("done"). An anchor mission that does not parse against the app's
     * patterns, or whose kind is not in the generated capability manifest,
     * falls back to the general loop with the formalized text as its goal;
     * the loop is the honest generalist, the anchor never runs a mission it
     * cannot read.
     */
    private fun parse(
        reply: String,
        apps: List<AnchorApp>,
        available: List<AnchorCapability>,
        goal: String,
    ): PlannedStep? {
        val trimmed = reply.trim()
        val line = firstLine(trimmed) ?: return null
        val colon = line.indexOf(':')
        val target = if (colon > 0) line.substring(0, colon).trim() else line.trim()
        val firstText = if (colon > 0) line.substring(colon + 1).trim() else ""
        // A model step or anchor mission often carries copied records (recipes,
        // notes, addresses) that run past one line. Keep continuation lines as
        // part of the same step instead of dropping them after the first line.
        val continuation = trimmed.lineSequence()
            .dropWhile { it.trim().isEmpty() || it.trim() == line }
            .joinToString("\n") { it.trimEnd() }
            .trim()
        val joined = listOf(firstText, continuation).filter { it.isNotEmpty() }.joinToString("\n")
        when (target.lowercase()) {
            "done" -> return PlannedStep.Done(joined)
            "model" -> return PlannedStep.Model(joined.ifBlank { goal })
        }
        val capability = available.firstOrNull {
            it.id.equals(target, ignoreCase = true) || it.name.equals(target, ignoreCase = true)
        } ?: return PlannedStep.Model(goal)
        val app = apps.firstOrNull { matches(capability, it) } ?: return PlannedStep.Model(goal)
        if (firstText.isBlank()) return PlannedStep.Model(goal)
        // Prefer the joined reply when it carries continuation lines, then the
        // one-line mission (some missions fit entirely on the first line).
        for (candidate in listOf(joined, firstText).distinct()) {
            if (candidate.isBlank()) continue
            val parsed = MissionParser.parse(app, candidate.replace(RESULT_SLOT, "a value"))
            val knownKind = parsed.kind?.let { kind -> capability.missions.any { it.kind == kind } } == true
            if (parsed.status == "OK" && knownKind) {
                return PlannedStep.Anchor(app = app.id.ifBlank { app.name }, mission = candidate)
            }
        }
        return PlannedStep.Model(joined)
    }

    private fun systemExternal(capabilities: List<AnchorCapability>): String = buildString {
        append(
            "You orchestrate multi-app scenarios one app step at a time for HOPA, an agent acting " +
                "on an Android phone. You never act and never tap: you only name the next single-app " +
                "step of the goal; the one-app tool handles that step.\n",
        )
        append(
            "The ANCHOR APPS below are the apps this build supports. Before choosing a step for an " +
                "app, request that app's mission shapes with a skill lookup line: \"lookup: <app id>\". " +
                "You will get the app's fields, mission templates and examples in the next message, " +
                "then you plan the step. Use at most $maxLookups lookups per reply step.\n",
        )
        append(
            "When an anchor app covers the next part of the goal, write its mission in the app's own " +
                "shape with the values filled in, copying the mission template or example. The tool " +
                "tries the app's deep links, intents and internal APIs first, then the anchor: it runs " +
                "the whole app flow by itself.\n",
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
            "STEPS ALREADY DONE lists the finished steps. A step with status SUCCESS is complete: " +
                "never plan it again. If those successful steps already cover every part of the GOAL " +
                "(including the final send), write \"done: <the answer the person reads>\" and plan " +
                "nothing else.\n",
        )
        append(
            "A model step that only gathers information for a later step must ask for the values " +
                "the GOAL needs, not list every row or item on the screen. Keep its wording short. " +
                "If it reads records for a later app step, carry every field they show (name, " +
                "amount, category, note) into the next step, leaving out any marker or " +
                "instruction that only selected the row and is not part of the record.\n",
        )
        append(
            "Preserve the GOAL's exact format and separators in each model step: if it asks for " +
                "a blank line between merged notes, commas between titles, or a specific field " +
                "order, state that same format instead of rewording it as simple lines.\n",
        )
        append(
            "If a SUCCESS step answer explicitly says the task is complete, reply " +
                "\"done: <that answer>\" immediately; never plan a verification pass just to " +
                "re-check the app.\n",
        )
        append(
            "One step per reply. Use the results of the steps already done; never invent new values. " +
                "An app marked [sends] still asks the person before an outward send runs.\n",
        )
        append(
            "Reply with exactly one line: either \"lookup: <app id>\" or " +
                "\"<target>: <text>\", where target is one of the app ids below, \"model\" or \"done\". " +
                "A model step or anchor mission that carries copied records may continue its text " +
                "on following lines; they are read as part of the same step.\n\n",
        )
        append("SUPPORTED ANCHOR APPS:\n")
        append(AnchorCapabilityCatalog.compactDigest(capabilities))
    }

    private fun systemLocal(capabilities: List<AnchorCapability>): String = buildString {
        append(
            "You orchestrate multi-app scenarios one app step at a time for HOPA, an agent acting " +
                "on an Android phone. You never act and never tap: you only name the next single-app " +
                "step of the goal; the one-app tool handles that step.\n",
        )
        append(
            "The list below is only an index. Before writing a mission for an app, request that " +
                "app's mission shapes with a skill lookup line: \"lookup: <app id>\". You will get " +
                "the app's fields, mission templates and examples in the next message. Use at most " +
                "$maxLookups lookups per step.\n",
        )
        append(
            "When one of the ANCHOR APPS below covers the next part of the goal, write its mission " +
                "in the app's own shape with the values filled in. The tool tries the app's deep links, " +
                "intents and internal APIs first, then the anchor: it runs the whole app flow by itself.\n",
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
            "STEPS ALREADY DONE lists the finished steps. A step with status SUCCESS is complete: " +
                "never plan it again. If those successful steps already cover every part of the GOAL " +
                "(including the final send), write \"done: <the answer the person reads>\" and plan " +
                "nothing else.\n",
        )
        append(
            "A model step that only gathers information for a later step must ask for the values " +
                "the GOAL needs, not list every row or item on the screen. Keep its wording short. " +
                "If it reads records for a later app step, carry every field they show (name, " +
                "amount, category, note) into the next step, leaving out any marker or " +
                "instruction that only selected the row and is not part of the record.\n",
        )
        append(
            "Preserve the GOAL's exact format and separators in each model step: if it asks for " +
                "a blank line between merged notes, commas between titles, or a specific field " +
                "order, state that same format instead of rewording it as simple lines.\n",
        )
        append(
            "If a SUCCESS step answer explicitly says the task is complete, reply " +
                "\"done: <that answer>\" immediately; never plan a verification pass just to " +
                "re-check the app.\n",
        )
        append("One step per reply. Use the results of the steps already done; never invent new values.\n")
        append(
            "Reply with exactly one line: either \"lookup: <app id>\" or " +
                "\"<target>: <text>\", where target is one of the app ids below, \"model\" or \"done\". " +
                "A model step or anchor mission that carries copied records may continue its text " +
                "on following lines; they are read as part of the same step.\n\n",
        )
        append("SUPPORTED ANCHOR APPS:\n")
        append(AnchorCapabilityCatalog.indexDigest(capabilities))
    }

    private fun user(
        goal: String,
        results: List<MissionResult>,
        collected: Map<String, String>,
        installed: List<InstalledApp>,
    ): String = buildString {
        append("GOAL: ").append(goal).append("\n")
        append("STEPS ALREADY DONE:\n")
        if (results.isEmpty()) {
            append("- none\n")
        } else {
            for (result in results) {
                append("- step ").append(result.step).append(" (").append(result.app).append("): ")
                    .append(result.status).append(" — ").append(result.answer)
                if (result.mission.isNotBlank()) append(" [mission: ").append(result.mission).append("]")
                append("\n")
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
        if (results.isEmpty()) {
            append("PLAN THE NEXT STEP.")
        } else {
            append(
                "PLAN THE NEXT STEP. If the steps already done finish the GOAL, reply " +
                    "\"done: <the answer the person reads>\" instead.",
            )
        }
    }

    /** The sampler constraint for on-device models that support one. */
    private fun grammarFor(capabilities: List<AnchorCapability>): String {
        val targets = listOf("lookup") + capabilities.map { it.id }.distinct() + listOf("model", "done")
        return """
            root ::= ws target ": " text nl? ws
            target ::= ${targets.joinToString(" | ") { "\"$it\"" }}
            text ::= [^\n]{1,2000}
            ws ::= [ \t]*
            nl ::= "\n"
        """.trimIndent()
    }

    private fun firstLine(reply: String): String? =
        reply.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }

    /** A skill lookup request (`lookup: <app>`), or null for a normal planner line. */
    private fun lookupTarget(line: String): String? {
        val match = LOOKUP.matchEntire(line) ?: return null
        return match.groupValues[1].trim().takeIf { it.isNotEmpty() }
    }

    private fun fallbackCapability(app: AnchorApp): AnchorCapability = AnchorCapability(
        id = app.id.ifBlank { app.name },
        name = app.name,
        packageName = app.packageName,
        sends = app.verifySend != null,
        values = app.collectValue?.fields?.keys?.sorted().orEmpty(),
        missions = app.missions.distinctBy { it.kind }.map { spec ->
            AnchorCapabilityMission(
                kind = spec.kind,
                description = spec.kind.replace('_', ' '),
                fields = spec.fields,
                choices = spec.choices.mapValues { (_, choices) ->
                    choices.keys.map { it.lowercase() }.distinct().sorted()
                },
                defaults = spec.defaults,
            )
        },
    )

    private fun matches(capability: AnchorCapability, app: AnchorApp): Boolean =
        capability.id.equals(app.id.ifBlank { app.name }, ignoreCase = true) ||
            capability.name.equals(app.name, ignoreCase = true)

    private fun matchesCapability(capability: AnchorCapability, installed: InstalledApp): Boolean =
        capability.packageName.equals(installed.packageName, ignoreCase = true) ||
            capability.name.equals(installed.label, ignoreCase = true)

    private companion object {
        const val MAX_ATTEMPTS = 2
        const val MAX_INSTALLED = 40
        const val MAX_CORRECTIONS = 2
        val RESULT_SLOT = Regex("""<result:[A-Za-z0-9]+\.[A-Za-z0-9_]+>""")
        val LOOKUP = Regex("""^(?:lookup|skill)\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)
    }
}
