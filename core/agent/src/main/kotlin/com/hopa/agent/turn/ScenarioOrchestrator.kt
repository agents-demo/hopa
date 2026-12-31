package com.hopa.agent.turn

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.anchor.AnchorApprovalStore
import com.hopa.agent.decision.anchor.AnchorDecisionPolicy
import com.hopa.agent.loop.AgentLoop
import com.hopa.agent.loop.LoopConfig
import com.hopa.agent.loop.StepGate
import com.hopa.agent.plan.MissionPlan
import com.hopa.agent.plan.MissionResult
import com.hopa.agent.plan.PlannedStep
import com.hopa.agent.plan.StepPlanner
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.turn.TurnResult
import com.hopa.contracts.wire.RunRecord
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorIntents
import com.hopa.decision.anchor.MissionParser
import com.hopa.decision.anchor.ParsedMission
import com.hopa.decision.task.AppTaskTool
import com.hopa.runlog.store.RunRecorder
import java.time.LocalDate

/**
 * The scenario orchestrator (ADR-0037, revised): one loop that plans and runs
 * the steps of a goal, one app at a time.
 *
 *  1. The next step comes from the fixed [MissionPlan] when the caller
 *     supplied one, or from the [planner] - the model reads the goal
 *     and the steps already done, picks the next app, and, when the app is
 *     anchor-supported, formalizes the prompt into the app's own mission
 *     shape. The formalized mission is re-parsed with [MissionParser] before
 *     anything runs.
 *  2. An anchor-supported app runs through the normal step loop with the
 *     anchor as the step's ONLY decider ([AnchorDecisionPolicy] →
 *     [ActionExecutor]), unless the client wraps it with the decision-model
 *     fallback ([fallbackFor]): then an anchor error, timeout or ASK_MODEL
 *     hands that step and the rest of the step to the mmBert tree ranker.
 *     The gate is unchanged - anchors stay deciders, never executors. An
 *     outward Send tap reaches the executor's approval card (the single
 *     question) and is proven by the Sent snapshot; an unproven send is
 *     never reported as sent. If the anchor loses the screen without an
 *     approval/refusal or a latched tree fallback, the same step is handed
 *     to the general model loop.
 *  3. The anchor's result (the values a finished screen carried, e.g. maps'
 *     ETA) flows back: the planner formalizes the next app's mission from it,
 *     or a fixed plan's `<result:<app>.<slot>>` placeholders are filled from it.
 *  4. An app the anchors do not cover is handled completely by the general
 *     agent loop ([modelStep]): the model opens the app and acts through the
 *     device interface, and the chain continues afterwards.
 *  5. A failed step stops the scenario honestly; the orchestrator never
 *     guesses its way into the next app. A question nobody answered in the
 *     turn suspends the scenario ([ScenarioOutcome.pending]); the person's
 *     answer resumes the reviewed step through the shared store and the
 *     remaining steps continue.
 */
class ScenarioOrchestrator(
    private val anchors: List<AnchorApp>,
    private val executorFor: (DevicePort) -> ActionExecutor,
    private val recorder: RunRecorder,
    private val clock: Clock,
    /** The tables this client uses; read once per scenario. */
    private val knowledge: () -> CatalogSnapshot,
    private val now: LocalDate,
    /** The person answers a question in the turn; null suspends the scenario instead. */
    private val ask: suspend (String, List<String>) -> String? = { _, _ -> null },
    /** The shared approval store: a suspended question resumes in a later turn through it. */
    private val approvals: AnchorApprovalStore = AnchorApprovalStore(),
    /** Plans the steps a fixed plan does not cover; null runs the fixed plan only. */
    private val planner: StepPlanner? = null,
    /** The general loop for an app the anchors do not cover; null fails the step honestly. */
    private val modelStep: ModelStepRunner? = null,
    /** Same, without the list-delete rung (anchor fallback must not also delete lists). */
    private val modelStepNoListDelete: ModelStepRunner? = null,
    /**
     * Same as [modelStep], but skips Tier 2 Hybrid — used when an anchor step
     * already escalated out of Hybrid so Hybrid does not run a second time
     * before the remote model. Falls back to [modelStep] when null.
     */
    private val modelStepNoHybrid: ModelStepRunner? = null,
    /** Same as [modelStepNoHybrid], without the list-delete rung. */
    private val modelStepNoHybridNoListDelete: ModelStepRunner? = null,
    /**
     * Wraps an anchor step's policy with the on-device decision-model fallback
     * (anchor error, timeout or ASK_MODEL latches to the tree ranker); the
     * identity keeps the anchor as the step's only decider, as before.
     */
    private val fallbackFor: (AnchorDecisionPolicy) -> DecisionPolicy = { policy -> policy },
    /** The one-app expert tool: resolves each step's deeplink/intent/api channels from the catalog. */
    private val taskTool: AppTaskTool? = null,
) {
    /** The tokens the planner calls spent; one orchestrator instance serves one run. */
    private var usage = com.hopa.contracts.model.ModelUsage()

    suspend fun run(
        request: TurnRequest,
        plan: MissionPlan,
        resume: PendingScenario? = null,
        beforeStep: suspend () -> StepGate = { StepGate.Proceed },
        isCancelled: () -> Boolean = { false },
    ): ScenarioOutcome {
        val tables = knowledge()
        val results = (resume?.results.orEmpty()).toMutableList()
        val collected = LinkedHashMap<String, String>().apply { resume?.collected?.let(::putAll) }
        val records = mutableListOf<RunRecord>()
        val narration = mutableListOf<String>()
        val stepSources = mutableMapOf<Int, String>()
        val handoffs = mutableMapOf<Int, List<String>>()
        // Steps that already finished, so a planner repeating one is stopped
        // instead of running the same work again in a fresh loop.
        val succeeded = mutableSetOf<String>()
        var offset = 0
        var index = resume?.stepIndex ?: 0

        // The person answered a suspended question: the reviewed step resumes
        // with the answer as its goal (the shared store replays exactly the
        // reviewed screen), then the remaining steps continue.
        if (resume != null) {
            val anchor = anchors.firstOrNull { it.id == resume.app || it.name == resume.app }
            if (anchor == null) {
                return finished(
                    results,
                    collected,
                    records,
                    narration,
                    stepSources,
                    handoffs,
                    MissionResult(
                        step = resume.stepIndex + 1,
                        app = resume.app,
                        status = "FAILED",
                        answer = "I do not know how to act in ${resume.app}.",
                        error = HopaError(ErrorCodes.BLOCKED, "no anchor app '${resume.app}'"),
                    ),
                )
            }
            // The person's answer is the turn's goal: the exact option text the
            // question offered, which the shared store matches.
            val stepOut =
                anchorStep(request, tables, anchor, request.goal, null, resume.stepIndex, beforeStep, isCancelled)
            offset = merge(stepOut, records, narration, stepSources, handoffs, offset)
            usage = usage.plus(stepOut.result.usage)
            if (stepOut.pending) {
                return pending(
                    plan,
                    index,
                    resume.app,
                    resume.mission,
                    results,
                    collected,
                    records,
                    narration,
                    stepSources,
                    handoffs,
                    stepOut,
                )
            }
            collected.putAll(stepOut.collected)
            val resumed = result(index, resume.app, stepOut, resume.mission)
            results += resumed
            if (resumed.status != "SUCCESS") {
                return finished(results, collected, records, narration, stepSources, handoffs, resumed)
            }
            index++
        }

        while (true) {
            if (isCancelled()) {
                return ScenarioOutcome(
                    answer = "Stopped.",
                    records = records,
                    narration = narration,
                    collected = collected,
                    steps = results,
                    stepSources = stepSources,
                    handoffs = handoffs,
                    usage = usage,
                )
            }
            // The next step: the fixed plan first, then the planner.
            val step = plan.steps.getOrNull(index)
            var plannerFailed = false
            val planned: PlannedStep? = if (step == null && planner != null && index < MAX_FREE_STEPS) {
                val decision = planner.next(plan.goal, results, collected)
                usage = usage.plus(decision.usage)
                decision.step.also { if (it == null) plannerFailed = true }
            } else {
                null
            }
            if (plannerFailed) {
                // No step from the planner is a failure, not "done". Hand the
                // remaining goal to the general loop on the current screen; the
                // completed steps are passed as progress so it continues
                // instead of redoing them. Without a general loop, stop honestly.
                val progress = results.joinToString("\n") { done ->
                    "- Step ${done.step} (${done.app}): ${done.answer}"
                }
                val fallbackGoal = if (results.isEmpty()) {
                    request.goal
                } else {
                    request.goal +
                        "\n\nWork already completed in this task " +
                        "(do not repeat it; continue from the current screen):\n" + progress
                }
                val fallback = modelStepOrNull(request, fallbackGoal, index, beforeStep, isCancelled)
                if (fallback != null) {
                    offset = merge(fallback, records, narration, stepSources, handoffs, offset)
                    usage = usage.plus(fallback.result.usage)
                    collected.putAll(fallback.collected)
                    val fallbackOutcome = result(index, "model", fallback)
                    val allResults = results + fallbackOutcome
                    if (fallbackOutcome.status != "SUCCESS") {
                        return finished(
                            allResults,
                            collected,
                            records,
                            narration,
                            stepSources,
                            handoffs,
                            fallbackOutcome,
                        )
                    }
                    return finished(
                        allResults,
                        collected,
                        records,
                        narration,
                        stepSources,
                        handoffs,
                        null,
                    )
                }
                return finished(
                    results,
                    collected,
                    records,
                    narration,
                    stepSources,
                    handoffs,
                    MissionResult(
                        step = index + 1,
                        app = "planner",
                        status = "FAILED",
                        answer = "I could not plan the next step, so I stopped. " +
                            "Nothing more was done after the steps above.",
                        error = HopaError(ErrorCodes.BLOCKED, "planner gave no next step"),
                    ),
                )
            }
            if (step == null && planned == null) {
                if (planner != null && plan.steps.isEmpty() && index >= MAX_FREE_STEPS) {
                    // The planner-driven chain hit the step cap without saying
                    // "done": the goal may be incomplete, so do not claim it.
                    return finished(
                        results,
                        collected,
                        records,
                        narration,
                        stepSources,
                        handoffs,
                        MissionResult(
                            step = index + 1,
                            app = "planner",
                            status = "FAILED",
                            answer = "I stopped after $MAX_FREE_STEPS planned steps; the goal may be incomplete.",
                            error = HopaError(ErrorCodes.BLOCKED, "planned step limit"),
                        ),
                    )
                }
                // The fixed plan is exhausted: done.
                return finished(results, collected, records, narration, stepSources, handoffs, null)
            }
            val appName: String
            var stepMission = ""
            var stepKey: String? = null
            val stepOut: StepOut = when {
                planned is PlannedStep.Done -> {
                    if (results.isEmpty()) {
                        // "done" with nothing done is not proof the goal was
                        // reached: the general loop sees the screen and the
                        // whole goal, and its answer is the turn's answer.
                        val fallback = modelStepOrNull(request, request.goal, 0, beforeStep, isCancelled)
                        if (fallback != null) {
                            offset = merge(fallback, records, narration, stepSources, handoffs, offset)
                            usage = usage.plus(fallback.result.usage)
                            val fallbackOutcome = result(0, "model", fallback)
                            if (fallbackOutcome.status != "SUCCESS") {
                                return finished(
                                    results,
                                    collected,
                                    records,
                                    narration,
                                    stepSources,
                                    handoffs,
                                    fallbackOutcome,
                                )
                            }
                            return finished(
                                results,
                                collected,
                                records,
                                narration,
                                stepSources,
                                handoffs,
                                null,
                                finalAnswer = fallback.result.answer,
                            )
                        }
                        return finished(
                            results,
                            collected,
                            records,
                            narration,
                            stepSources,
                            handoffs,
                            MissionResult(
                                step = index + 1,
                                app = "planner",
                                status = "FAILED",
                                answer = "The planner finished without doing anything, so I stopped.",
                                error = HopaError(ErrorCodes.BLOCKED, "planner finished without a step"),
                            ),
                        )
                    }
                    return finished(
                        results,
                        collected,
                        records,
                        narration,
                        stepSources,
                        handoffs,
                        null,
                        finalAnswer = planned.answer,
                    )
                }
                planned != null -> {
                    // A planner step: validate and route the same way a fixed
                    // step is routed - an anchor mission, or the general loop.
                    val plannedAnchor = planned as? PlannedStep.Anchor
                    val anchor = plannedAnchor?.let { named ->
                        anchors.firstOrNull { it.id == named.app || it.name == named.app }
                    }
                    // A repeated model step is a planner loop; repeating an
                    // anchor mission can be legitimate (for example "do it
                    // twice"), so only model steps are deduplicated here.
                    stepKey = if (plannedAnchor != null && anchor != null) {
                        null
                    } else {
                        val plannedGoal = when (planned) {
                            is PlannedStep.Model -> planned.goal
                            is PlannedStep.Anchor -> planned.mission
                            else -> request.goal
                        }
                        "model|${plannedGoal.trim()}"
                    }
                    if (stepKey in succeeded) {
                        return finished(
                            results,
                            collected,
                            records,
                            narration,
                            stepSources,
                            handoffs,
                            MissionResult(
                                step = index + 1,
                                app = "planner",
                                status = "FAILED",
                                answer = "The planner repeated a step that already finished, " +
                                    "so I stopped instead of running it again. " +
                                    "Nothing more was done after the steps above.",
                                error = HopaError(ErrorCodes.BLOCKED, "planner repeated a finished step"),
                            ),
                        )
                    }
                    if (plannedAnchor != null && anchor != null) {
                        appName = anchor.id.ifBlank { anchor.name }
                        stepMission = plannedAnchor.mission
                        val parsed = MissionParser.parse(anchor, probe(plannedAnchor.mission))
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
                                    app = appName,
                                    status = "FAILED",
                                    answer = "The planned mission did not parse (${parsed.reason}); nothing was done.",
                                    error = HopaError(ErrorCodes.BLOCKED, "scenario mission did not parse"),
                                ),
                            )
                        }
                        anchorOrModelStep(
                            request,
                            tables,
                            anchor,
                            plannedAnchor.mission,
                            parsed,
                            index,
                            beforeStep,
                            isCancelled,
                        )
                    } else {
                        appName = "model"
                        val goal = when (planned) {
                            is PlannedStep.Model -> planned.goal
                            is PlannedStep.Anchor -> planned.mission
                            is PlannedStep.Done -> plan.goal
                        }
                        stepMission = goal
                        modelStepOrNull(request, goal, index, beforeStep, isCancelled)
                            ?: return finished(
                                results,
                                collected,
                                records,
                                narration,
                                stepSources,
                                handoffs,
                                MissionResult(
                                    step = index + 1,
                                    app = appName,
                                    status = "FAILED",
                                    answer = "The client has no general loop for a step " +
                                        "without an anchor; nothing was done.",
                                    error = HopaError(ErrorCodes.BLOCKED, "no model step runner"),
                                ),
                            )
                    }
                }
                else -> {
                    // A fixed-plan step: an anchor app runs its mission; an app
                    // the anchors do not cover is handed to the general loop
                    // completely (the filled mission is its goal).
                    val fixed = checkNotNull(step)
                    val anchor = anchors.firstOrNull { it.id == fixed.app || it.name == fixed.app }
                    if (anchor == null) {
                        appName = fixed.app
                        stepMission = fixed.mission
                        modelStepOrNull(request, fixed.mission, index, beforeStep, isCancelled)
                            ?: return finished(
                                results,
                                collected,
                                records,
                                narration,
                                stepSources,
                                handoffs,
                                MissionResult(
                                    step = index + 1,
                                    app = fixed.app,
                                    status = "FAILED",
                                    answer = "I do not know how to act in ${fixed.app}.",
                                    error = HopaError(ErrorCodes.BLOCKED, "no anchor app '${fixed.app}'"),
                                ),
                            )
                    } else {
                        appName = anchor.id.ifBlank { anchor.name }
                        val mission = resolve(fixed.mission, results)
                        stepMission = mission
                        val unresolved = RESULT.findAll(mission).map { it.value }.toSortedSet()
                        val missing = fixed.needs.filter { slot -> slotValue(slot, results).isNullOrBlank() }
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
                                    app = appName,
                                    status = "NEEDS_USER",
                                    answer = "The value for $names never arrived from " +
                                        "the earlier step(s); nothing was done.",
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
                                    app = appName,
                                    status = "FAILED",
                                    answer = "The filled mission did not parse (${parsed.reason}); nothing was done.",
                                    error = HopaError(ErrorCodes.BLOCKED, "scenario mission did not parse"),
                                ),
                            )
                        }
                        anchorOrModelStep(request, tables, anchor, mission, parsed, index, beforeStep, isCancelled)
                    }
                }
            }
            offset = merge(stepOut, records, narration, stepSources, handoffs, offset)
            usage = usage.plus(stepOut.result.usage)
            if (stepOut.pending) {
                return pending(
                    plan,
                    index,
                    appName,
                    stepMission,
                    results,
                    collected,
                    records,
                    narration,
                    stepSources,
                    handoffs,
                    stepOut,
                )
            }
            collected.putAll(stepOut.collected)
            val outcome = result(index, appName, stepOut, stepMission)
            results += outcome
            if (outcome.status != "SUCCESS") {
                return finished(results, collected, records, narration, stepSources, handoffs, outcome)
            }
            stepKey?.let { succeeded += it }
            index++
        }
    }

    /**
     * One anchor mission through the normal step loop, with the anchor as the
     * step's ONLY decider: the model plans, it never drives. An abstaining
     * anchor ends the step with an honest failure (the loop reports the NoPath
     * as an error). A question answered in the turn resumes the reviewed step
     * with the chosen option as its goal; a question nobody answered suspends
     * the scenario ([StepOut.pending]).
     */
    private suspend fun anchorStep(
        request: TurnRequest,
        tables: CatalogSnapshot,
        anchor: AnchorApp,
        goal: String,
        mission: com.hopa.decision.anchor.ParsedMission?,
        index: Int,
        beforeStep: suspend () -> StepGate,
        isCancelled: () -> Boolean,
    ): StepOut {
        var stepGoal = goal
        var parsed = mission
        while (true) {
            val anchorPolicy = AnchorDecisionPolicy(
                goal = stepGoal,
                apps = listOf(anchor),
                now = now,
                approvals = approvals,
                mission = parsed,
                entriesFor = { candidate, mission, vars, mode, date ->
                    taskTool?.resolveForAnchor(
                        anchorId = candidate.id.ifBlank { candidate.name },
                        kind = mission.kind.orEmpty(),
                        variables = vars,
                        mode = mode,
                        now = date,
                    )?.channels ?: if (taskTool == null) {
                        AnchorIntents.allForMission(candidate, mission.kind.orEmpty(), vars, mode, date)
                    } else {
                        emptyList()
                    }
                },
            )
            val loop = AgentLoop(
                policy = fallbackFor(anchorPolicy),
                device = request.device,
                executor = executorFor(request.device),
                recorder = recorder,
                clock = clock,
                webAvailable = request.webAvailable,
                visibleWeb = request.visibleWeb,
                knowledge = tables,
                maxTokensPerTurn = request.maxTokensPerTurn,
                config = if (request.maxSteps > 0) {
                    LoopConfig(maxSteps = request.maxSteps)
                } else {
                    LoopConfig()
                },
            )
            val result = loop.run(
                runId = "${request.runId}-step${index + 1}",
                traceId = request.traceId,
                context = context(request, stepGoal, plan = emptyList(), stopOnAppFailure = true),
                isCancelled = isCancelled,
                onProgress = request.onProgress,
                beforeStep = beforeStep,
            )
            if (result.options.isNotEmpty()) {
                val choice = ask(result.answer, result.options)
                if (choice != null && choice in result.options) {
                    // The reviewed step resumes with the chosen option as the
                    // goal; the shared store makes it run exactly once.
                    stepGoal = choice
                    parsed = null
                    continue
                }
                // Nobody answered in the turn: suspend; the answer resumes the
                // scenario in a new turn through the shared store.
                return StepOut(result, anchorPolicy.collectedValues, pending = true)
            }
            return StepOut(result, anchorPolicy.collectedValues, pending = false)
        }
    }

    /**
     * Run an anchor mission, and when the anchor cannot find a safe path hand
     * the same goal to the general model loop instead of failing the task.
     * A denial is final: a refused approval is never retried through the
     * model or another path.
     */
    private suspend fun anchorOrModelStep(
        request: TurnRequest,
        tables: CatalogSnapshot,
        anchor: AnchorApp,
        goal: String,
        mission: com.hopa.decision.anchor.ParsedMission?,
        index: Int,
        beforeStep: suspend () -> StepGate,
        isCancelled: () -> Boolean,
    ): StepOut {
        val anchorOut = anchorStep(request, tables, anchor, goal, mission, index, beforeStep, isCancelled)
        if (anchorOut.pending || anchorOut.result.error == null) return anchorOut
        // A latched on-device tree-only fallback must end the turn honestly, not
        // fall through to the general model loop (ADR-0037, decision 8).
        // A Hybrid (mmBERT + VLM) escalation explicitly releases the latch so
        // Tier 3 remote can recover when Hybrid hits a Tier A/B/C failure.
        val hybridNames = com.hopa.agent.decision.hybrid.HybridVlmDecisionPolicy.POLICY_NAMES
        val hybridRan = anchorOut.result.sources.any { it in hybridNames } ||
            anchorOut.result.stepSources.values.any { it in hybridNames }
        val treeOnlyFallback = ("tree" in anchorOut.result.sources ||
            anchorOut.result.stepSources.values.any { it == "tree" }) && !hybridRan
        if (treeOnlyFallback) return anchorOut
        val approvalInvolved = anchorOut.result.error?.code == ErrorCodes.REFUSED ||
            anchorOut.result.records.any { it.error == ErrorCodes.REFUSED || it.approved != null }
        if (approvalInvolved) return anchorOut
        val fallback = modelStepOrNull(
            request,
            goal,
            index,
            beforeStep,
            isCancelled,
            skipHybrid = hybridRan,
            allowListDelete = false,
        ) ?: return anchorOut
        val first = anchorOut.result
        val second = fallback.result
        val base = (first.stepSources.keys + first.handoffs.keys).maxOrNull()?.plus(1) ?: 0
        val merged = second.copy(
            records = first.records + second.records,
            narration = first.narration + second.narration,
            usage = first.usage.plus(second.usage),
            sources = first.sources + second.sources,
            stepSources = first.stepSources + second.stepSources.mapKeys { it.key + base },
            handoffs = first.handoffs + second.handoffs.mapKeys { it.key + base },
            functionResults = first.functionResults + second.functionResults,
        )
        return StepOut(merged, fallback.collected, pending = false)
    }

    /** One general-loop step for an app the anchors do not cover. */
    private suspend fun modelStepOrNull(
        request: TurnRequest,
        goal: String,
        index: Int,
        beforeStep: suspend () -> StepGate,
        isCancelled: () -> Boolean,
        skipHybrid: Boolean = false,
        allowListDelete: Boolean = true,
    ): StepOut? {
        val runner = when {
            skipHybrid && !allowListDelete ->
                modelStepNoHybridNoListDelete ?: modelStepNoListDelete ?: modelStepNoHybrid ?: modelStep
            skipHybrid -> modelStepNoHybrid ?: modelStep
            !allowListDelete -> modelStepNoListDelete ?: modelStep
            else -> modelStep
        } ?: return null
        val result = runner.run(request, goal, beforeStep, isCancelled) ?: return null
        return StepOut(result, emptyMap(), pending = false)
    }

    private suspend fun context(
        request: TurnRequest,
        goal: String,
        plan: List<com.hopa.contracts.turn.PlanStep>,
        stopOnAppFailure: Boolean,
    ): TurnContext = TurnContext(
        goal = goal,
        taskGoal = request.goal.takeIf { it.isNotBlank() && it != goal }.orEmpty(),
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
        stopOnAppFailure = stopOnAppFailure,
        planSteps = plan,
    )

    private fun merge(
        stepOut: StepOut,
        records: MutableList<RunRecord>,
        narration: MutableList<String>,
        stepSources: MutableMap<Int, String>,
        handoffs: MutableMap<Int, List<String>>,
        offset: Int,
    ): Int {
        records += stepOut.result.records
        narration += stepOut.result.narration
        stepOut.result.stepSources.forEach { (k, v) -> stepSources[k + offset] = v }
        stepOut.result.handoffs.forEach { (k, v) -> handoffs[k + offset] = v }
        return offset + (stepOut.result.stepSources.keys.maxOrNull() ?: -1) + 1
    }

    /** One finished step's report; a model question nobody answered is honest, not a success. */
    private fun result(index: Int, app: String, stepOut: StepOut, mission: String = ""): MissionResult {
        val status = when {
            stepOut.result.error != null -> "FAILED"
            stepOut.result.options.isNotEmpty() -> "NEEDS_USER"
            else -> "SUCCESS"
        }
        return MissionResult(
            step = index + 1,
            app = app,
            status = status,
            answer = stepOut.result.answer,
            mission = mission,
            collected = stepOut.collected,
            records = stepOut.result.records,
            error = stepOut.result.error
                ?: if (stepOut.result.options.isNotEmpty()) {
                    HopaError(ErrorCodes.BLOCKED, "the step asked a question that cannot resume here")
                } else {
                    null
                },
        )
    }

    /** The scenario suspended on the step's question: the turn ends with it, the answer resumes. */
    private fun pending(
        plan: MissionPlan,
        index: Int,
        app: String,
        mission: String,
        results: List<MissionResult>,
        collected: Map<String, String>,
        records: List<RunRecord>,
        narration: List<String>,
        stepSources: Map<Int, String>,
        handoffs: Map<Int, List<String>>,
        stepOut: StepOut,
    ): ScenarioOutcome = ScenarioOutcome(
        answer = stepOut.result.answer,
        records = records,
        narration = narration,
        options = stepOut.result.options,
        collected = collected,
        steps = results,
        stepSources = stepSources,
        handoffs = handoffs,
        usage = usage,
        pending = PendingScenario(
            plan = plan,
            stepIndex = index,
            app = app,
            mission = mission,
            results = results.toList(),
            collected = collected.toMap(),
            question = stepOut.result.answer,
            approvals = approvals,
            planned = plan.steps.isEmpty(),
        ),
        needsApproval = stepOut.result.needsApproval,
    )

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
        finalAnswer: String? = null,
    ): ScenarioOutcome {
        val lines = results.mapIndexed { i, result ->
            "Step ${i + 1} (${result.app}): ${result.answer}"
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
            lines += finalAnswer?.takeIf { it.isNotBlank() } ?: "Done: " + (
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
            steps = if (failure != null && results.lastOrNull() != failure) results + failure else results,
            stepSources = stepSources,
            handoffs = handoffs,
            usage = usage,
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

    /** A `<result:...>` slot is probed with a neutral value so a parse check sees the shape. */
    private fun probe(mission: String): String = mission.replace(RESULT, "a value")

    /** What one step produced, plus whether it suspended on a question. */
    private data class StepOut(
        val result: TurnResult,
        val collected: Map<String, String>,
        val pending: Boolean,
    )

    private companion object {
        /** `<result:<app>.<slot>>`: a value a previous step's screen carried. */
        val RESULT = Regex("""<result:([A-Za-z0-9]+\.[A-Za-z0-9_]+)>""")

        /** A planner-driven scenario runs at most this many steps. */
        const val MAX_FREE_STEPS = 8
    }
}
