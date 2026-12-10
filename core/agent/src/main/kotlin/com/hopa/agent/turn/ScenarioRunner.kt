package com.hopa.agent.turn

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.decision.anchor.AnchorApprovalStore
import com.hopa.agent.decision.anchor.AnchorDecisionPolicy
import com.hopa.agent.loop.AgentLoop
import com.hopa.agent.loop.StepGate
import com.hopa.agent.plan.MissionPlan
import com.hopa.agent.plan.MissionResult
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.RunRecord
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.MissionParser
import com.hopa.runlog.store.RunRecorder
import java.time.LocalDate

/**
 * Runs an approved [MissionPlan]: one anchor mission per step, with the
 * step's filled mission string as the goal. The values a finished screen
 * carried (`collect_value`, e.g. maps' ETA) fill the next step's
 * `<result:<app>.<slot>>` placeholders; a step whose required value never
 * arrived stops the scenario honestly instead of inventing it. An outward
 * step (Gmail Send) still asks through the anchor's [AnchorApprovalStore] /
 * [Decision.Ask] and is proven by the Sent snapshot; every executed action
 * goes through [ActionExecutor], so the gate is unchanged.
 *
 * The model has NO role inside a step. Its only job in the scenario flow is
 * planning - choosing the apps and filling their mission templates (either a
 * known template's trigger, or one model call for the whole plan). The
 * anchors execute; an anchor that abstains or loses the screen fails the
 * step honestly (NEEDS_MODEL / FAILED), and the scenario stops instead of
 * handing screen-by-screen driving to a model.
 *
 * The person's answer to a question resumes the reviewed step through the
 * shared store, exactly like the single-turn flow: the step is re-run with
 * the chosen option text as its goal.
 */
class ScenarioRunner(
    private val anchors: List<AnchorApp>,
    private val executorFor: (DevicePort) -> ActionExecutor,
    private val recorder: RunRecorder,
    private val clock: Clock,
    /** The tables this client uses; read once per scenario. */
    private val knowledge: () -> CatalogSnapshot,
    private val now: LocalDate,
    /** Ask the person; returns the chosen option. Null = questions fail the scenario. */
    private val ask: suspend (String, List<String>) -> String? = { _, _ -> null },
) {
    private val approvals = AnchorApprovalStore()

    suspend fun run(
        request: TurnRequest,
        plan: MissionPlan,
        beforeStep: suspend () -> StepGate = { StepGate.Proceed },
        isCancelled: () -> Boolean = { false },
    ): ScenarioOutcome {
        val tables = knowledge()
        val results = mutableListOf<MissionResult>()
        val collected = LinkedHashMap<String, String>()
        val records = mutableListOf<RunRecord>()
        val narration = mutableListOf<String>()
        val stepSources = mutableMapOf<Int, String>()
        val handoffs = mutableMapOf<Int, List<String>>()
        var offset = 0

        for ((index, step) in plan.steps.withIndex()) {
            if (isCancelled()) {
                return ScenarioOutcome(
                    answer = "Stopped.",
                    records = records,
                    narration = narration,
                    collected = collected,
                    steps = results,
                    stepSources = stepSources,
                    handoffs = handoffs,
                )
            }
            val anchor = anchors.firstOrNull { it.id == step.app || it.name == step.app }
            if (anchor == null) {
                return finished(
                    results,
                    collected,
                    records,
                    narration,
                    stepSources,
                    handoffs,
                    MissionResult(
                        step = index + 1,
                        app = step.app,
                        status = "FAILED",
                        answer = "I do not know how to act in ${step.app}.",
                        error = HopaError(ErrorCodes.BLOCKED, "no anchor app '${step.app}'"),
                    ),
                )
            }
            val mission = resolve(step.mission, results)
            val unresolved = RESULT.findAll(mission).map { it.value }.toSortedSet()
            val missing = step.needs.filter { slot -> slotValue(slot, results).isNullOrBlank() }
            if (unresolved.isNotEmpty() || missing.isNotEmpty()) {
                val names = (missing + unresolved).distinct().joinToString(", ")
                return finished(
                    results,
                    collected,
                    records,
                    narration,
                    stepSources,
                    handoffs,
                    MissionResult(
                        step = index + 1,
                        app = step.app,
                        status = "NEEDS_USER",
                        answer = "The value for $names never arrived from the earlier step(s); nothing was done.",
                        error = HopaError(ErrorCodes.BLOCKED, "scenario slot(s) missing: $names"),
                    ),
                )
            }
            val parsed = MissionParser.parse(anchor, mission)
            if (parsed.status != "OK") {
                return finished(
                    results,
                    collected,
                    records,
                    narration,
                    stepSources,
                    handoffs,
                    MissionResult(
                        step = index + 1,
                        app = step.app,
                        status = "FAILED",
                        answer = "The filled mission did not parse (${parsed.reason}); nothing was done.",
                        error = HopaError(ErrorCodes.BLOCKED, "scenario mission did not parse"),
                    ),
                )
            }
            // One question-answer round at most per step: the outward step asks
            // once, and the person's option resumes the exact reviewed step.
            var goal = mission
            var outcome: MissionResult
            while (true) {
                val anchorPolicy = AnchorDecisionPolicy(
                    goal = goal,
                    apps = listOf(anchor),
                    now = now,
                    approvals = approvals,
                    mission = if (goal == mission) parsed else null,
                    // The scenario's plan card named this exact send and the
                    // person approved it; the Sent snapshot still proves it.
                    sendApproved = true,
                )
                // The anchors are the step's ONLY decider: the model plans,
                // it never drives. An abstaining anchor ends the step with an
                // honest failure (the loop reports the NoPath as an error).
                val loop = AgentLoop(
                    policy = anchorPolicy,
                    device = request.device,
                    executor = executorFor(request.device),
                    recorder = recorder,
                    clock = clock,
                    webAvailable = request.webAvailable,
                    visibleWeb = request.visibleWeb,
                    knowledge = tables,
                    maxTokensPerTurn = request.maxTokensPerTurn,
                    // One scenario step spans a whole mission: launches, route
                    // computation and settling screens need more than the
                    // single-app loop's 14 steps.
                    config = com.hopa.agent.loop.LoopConfig(maxSteps = 28),
                )
                val result = loop.run(
                    runId = "${request.runId}-step${index + 1}",
                    traceId = request.traceId,
                    context = TurnContext(
                        goal = goal,
                        history = request.history,
                        memory = request.memory,
                        skills = request.skills,
                        installedApps = request.installedApps,
                        platform = request.platform,
                        vision = request.vision,
                        appFunctions = request.appFunctions,
                        providers = request.providers,
                        phoneAccess = request.phoneAccess,
                        routePreferences = request.routePreferences,
                        stopOnAppFailure = plan.stopOnAppFailure,
                        planSteps = emptyList(),
                    ),
                    isCancelled = isCancelled,
                    onProgress = request.onProgress,
                    beforeStep = beforeStep,
                )
                records += result.records
                narration += result.narration
                result.stepSources.forEach { (k, v) -> stepSources[k + offset] = v }
                result.handoffs.forEach { (k, v) -> handoffs[k + offset] = v }
                offset += (result.stepSources.keys.maxOrNull() ?: -1) + 1
                if (result.options.isNotEmpty()) {
                    val choice = ask(result.answer, result.options)
                    if (choice == null || choice !in result.options) {
                        outcome = MissionResult(
                            step = index + 1,
                            app = step.app,
                            status = "NEEDS_USER",
                            answer = "The step asked (${result.answer}); without an answer nothing was done.",
                            error = HopaError(ErrorCodes.BLOCKED, "scenario question unanswered"),
                        )
                        break
                    }
                    goal = choice
                    continue
                }
                val ok = result.error == null
                collected.putAll(anchorPolicy.collectedValues)
                outcome = MissionResult(
                    step = index + 1,
                    app = step.app,
                    status = if (ok) "SUCCESS" else "FAILED",
                    answer = result.answer,
                    collected = anchorPolicy.collectedValues,
                    records = result.records,
                    error = result.error,
                )
                break
            }
            results += outcome
            if (outcome.status != "SUCCESS") {
                return finished(results, collected, records, narration, stepSources, handoffs, outcome)
            }
        }
        return finished(results, collected, records, narration, stepSources, handoffs, null)
    }

    /**
     * The answer of the whole scenario: one line per step plus the final
     * report, honest about which step failed and what was never done.
     */
    private fun finished(
        results: List<MissionResult>,
        collected: Map<String, String>,
        records: List<RunRecord>,
        narration: List<String>,
        stepSources: Map<Int, String>,
        handoffs: Map<Int, List<String>>,
        failure: MissionResult?,
    ): ScenarioOutcome {
        val lines = results.mapIndexed { index, result ->
            "Step ${index + 1} (${result.app}): ${result.answer}"
        }.toMutableList()
        val error: HopaError?
        if (failure != null) {
            // The failed step is already the last result: name it once.
            val alreadyReported = results.lastOrNull() == failure
            if (!alreadyReported) {
                lines += "Step ${failure.step} (${failure.app}): ${failure.answer}"
            }
            error = failure.error
        } else {
            lines += "Done: " + (
                collected.entries.joinToString(", ") { (key, value) ->
                    "$key=$value"
                }.ifBlank { "all steps finished" }
                ) + "."
            error = null
        }
        return ScenarioOutcome(
            answer = lines.joinToString("\n"),
            records = records,
            narration = narration,
            error = error,
            collected = collected,
            steps = results + (failure?.let { listOf(it) } ?: emptyList()),
            stepSources = stepSources,
            handoffs = handoffs,
        )
    }

    private fun resolve(mission: String, results: List<MissionResult>): String = RESULT.replace(mission) { match ->
        val slot = match.groupValues[1]
        slotValue(slot, results)?.let(::typable) ?: match.value
    }

    /**
     * A screen value can carry typographic dashes (Maps writes a time range
     * with an en dash); the mission contract only accepts text the phone can
     * type as ASCII, so make the dash plain before the next step parses it.
     */
    private fun typable(value: String): String = buildString(value.length) {
        for (char in value) {
            append(
                when (char) {
                    '\u2010', '\u2011', '\u2012', '\u2013', '\u2014', '\u2015', '\u2212' -> '-'
                    '\u00a0' -> ' '
                    else -> char
                },
            )
        }
    }

    private fun slotValue(slot: String, results: List<MissionResult>): String? {
        val app = slot.substringBefore(".")
        val key = slot.substringAfter(".", "")
        if (key.isEmpty()) return null
        for (result in results.asReversed()) {
            if (result.app.equals(app, ignoreCase = true)) {
                return result.collected[key]?.takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    private companion object {
        /** `<result:<app>.<slot>>`: a value a previous step's screen carried. */
        val RESULT = Regex("""<result:([A-Za-z0-9]+\.[A-Za-z0-9_]+)>""")
    }
}
