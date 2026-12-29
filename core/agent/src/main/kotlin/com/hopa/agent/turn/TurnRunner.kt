package com.hopa.agent.turn

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.DecisionRuntime
import com.hopa.agent.decision.StepPolicy
import com.hopa.agent.decision.anchor.AnchorApprovalStore
import com.hopa.agent.decision.anchor.AnchorDecisionPolicy
import com.hopa.agent.decision.calendar.CalendarEventDecisionPolicy
import com.hopa.agent.decision.camera.CameraVideoDecisionPolicy
import com.hopa.agent.decision.canvas.ColorCanvasDecisionPolicy
import com.hopa.agent.decision.command.CommandDecisionPolicy
import com.hopa.agent.decision.credentials.CredentialLoginDecisionPolicy
import com.hopa.agent.decision.fallback.FallbackDecisionPolicy
import com.hopa.agent.decision.graph.ChainDecisionPolicy
import com.hopa.agent.decision.graph.HandGraphDecisionPolicy
import com.hopa.agent.decision.graph.SayDecisionPolicy
import com.hopa.agent.decision.list.ListDeleteDecisionPolicy
import com.hopa.agent.decision.model.ModelDecisionPolicy
import com.hopa.agent.decision.model.ModelReplyText
import com.hopa.agent.goal.GoalVerification
import com.hopa.agent.goal.GoalVerifier
import com.hopa.agent.loop.AgentLoop
import com.hopa.agent.loop.StepGate
import com.hopa.agent.plan.MissionPlan
import com.hopa.agent.plan.MissionPlanStep
import com.hopa.agent.plan.PlanSource
import com.hopa.agent.plan.SingleAppTaskBreaker
import com.hopa.agent.plan.StepPlanner
import com.hopa.agent.prompt.ContextBudget
import com.hopa.agent.prompt.DirectChatPrompt
import com.hopa.agent.recipe.RecipeDecisionPolicy
import com.hopa.agent.recipe.RecipeStore
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.turn.PlanStep
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.turn.TurnResult
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.MissionParser
import com.hopa.decision.classifier.IntentClassifier
import com.hopa.decision.graph.GraphStepSource
import com.hopa.decision.task.AppTaskTool
import com.hopa.runlog.store.RunRecorder
import com.hopa.runlog.trail.DecisionEntry
import com.hopa.runlog.trail.DecisionPoint
import com.hopa.runlog.trail.DecisionTrail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId

/**
 * One goal, one turn, one path - for every client.
 *
 * The order is the one the app has always used, now written once:
 *
 *  1. an unapproved goal under plan-first is answered with a plan, nothing runs;
 *  2. a surface that cannot see the screen stops the turn honestly;
 *  3. a stored recipe runs cheaply, and answers from its final screen;
 *  4. otherwise the step loop runs under one deadline for the whole turn;
 *  5. the final screen is checked against the person's checkpoints;
 *  6. a recipe is saved only when the turn was clean, verified and reachable.
 *
 * Clients supply the ports and then decide what to do with the outcome: bubbles,
 * receipts, notifications. This class touches no storage, no Android and no
 * conversation.
 */
class TurnRunner(
    private val steps: StepPolicy,
    /** The API model, used only when the request allows cloud fallback. */
    private val fallbackSteps: StepPolicy? = null,
    private val executorFor: (DevicePort) -> ActionExecutor,
    private val recorder: RunRecorder,
    private val clock: Clock,
    private val recipes: RecipeStore? = null,
    private val plans: PlanSource? = null,
    private val verifier: GoalVerifier = GoalVerifier(),
    /** The tables this client uses; read per turn, so an update applies next time. */
    private val knowledge: () -> CatalogSnapshot,
    /** Decision layers; null in a client that has none registered. */
    private val decisions: DecisionRuntime? = null,
    /** Canonical commands that need no model; null disables the fast path. */
    private val commands: IntentClassifier? = null,
    /** Hand-written known-app graphs; null disables the path. */
    private val graphs: GraphStepSource? = null,
    /** Decision-anchor apps (ADR-0037): the graph slot, after the hand-written graph; empty disables it. */
    private val anchors: List<AnchorApp> = emptyList(),
    /** The tree ranker rung, between commands and the model; null disables it. */
    private val tree: DecisionPolicy? = null,
    /**
     * Wraps an anchor rung with the on-device decision-model fallback (anchor
     * error, timeout or ASK_MODEL latches to the tree ranker); null keeps the
     * anchor alone, exactly as before.
     */
    private val anchorFallback: ((AnchorDecisionPolicy) -> DecisionPolicy)? = null,
    /**
     * The model-driven step planner (ADR-0037, revised): reads the goal and the
     * steps already done, picks the next app and formalizes an anchor mission
     * for it (or routes the step to the general loop). Null keeps the classic
     * path: the step loop runs with the anchor rung, and a chained plan comes
     * only from a carried plan; no regex-triggered scenario template exists.
     */
    private val planner: StepPlanner? = null,
    /**
     * The model break prompt and the one-app expert tool (ADR-0037, revised):
     * on the classic path without a [planner], a single-app request becomes
     * `{app, task, arguments}` and is handed to [taskTool], which tries
     * deeplink/intent/internal API then the app's anchor. When a planner is
     * wired it owns every goal instead, so a multi-app request can never be
     * collapsed into one app task here.
     */
    private val taskBreaker: SingleAppTaskBreaker? = null,
    private val taskTool: AppTaskTool? = null,
    /** Ask the person a scenario question; null means the scenario stops honestly. */
    private val ask: suspend (String, List<String>) -> String? = { _, _ -> null },
    /** Where the turn's decisions are noted; the run history shows them per run. */
    private val trail: DecisionTrail = DecisionTrail.NONE,
) {
    /**
     * Pending anchor questions and their answers, across turns (ADR-0037),
     * scoped by conversation so an answer in one chat never resumes a scenario
     * from another. An empty scope is the old single-slot behaviour.
     */
    private val approvalsByScope = java.util.concurrent.ConcurrentHashMap<String, AnchorApprovalStore>()

    /** A scenario suspended on a question, per conversation (ADR-0037). */
    private val pendingScenarios = java.util.concurrent.ConcurrentHashMap<String, PendingScenario>()

    private fun approvalsFor(scope: String): AnchorApprovalStore =
        approvalsByScope.computeIfAbsent(scope) { AnchorApprovalStore() }

    suspend fun run(
        request: TurnRequest,
        beforeStep: suspend () -> StepGate = { StepGate.Proceed },
        isCancelled: () -> Boolean = { false },
    ): TurnOutcome {
        val outcome = answer(request, beforeStep, isCancelled).copy(runId = request.runId)
        noteTurn(request, outcome)
        return outcome
    }

    /** The turn-level decisions: which source answered, or why nothing ran. */
    private suspend fun noteTurn(request: TurnRequest, outcome: TurnOutcome) {
        try {
            // Built inside the try: a blank runId or an unknown source must not
            // throw after the turn has already been answered.
            val entry = when (outcome.source) {
                TurnSource.PLAN -> DecisionEntry.of(
                    request.runId,
                    DecisionEntry.TURN_LEVEL,
                    DecisionPoint.PLAN,
                    "turn",
                    "plan first",
                    "plan_first",
                    "Plan-first is on, so the steps were written for you to approve before anything ran.",
                    listOf("run now: waits for your approval"),
                )
                TurnSource.UNAVAILABLE -> DecisionEntry.of(
                    request.runId,
                    DecisionEntry.TURN_LEVEL,
                    DecisionPoint.END,
                    "turn",
                    "stop",
                    "no_surface",
                    "No screen answered, so the turn did not start: " +
                        request.surfaceError.ifBlank { "the surface was unavailable" },
                )
                TurnSource.BUDGET -> DecisionEntry.of(
                    request.runId,
                    DecisionEntry.TURN_LEVEL,
                    DecisionPoint.END,
                    "turn",
                    "stop",
                    "daily_budget",
                    "The daily token budget is used, so the turn did not start.",
                )
                else -> {
                    val source = outcome.source.name.lowercase()
                    val timedOut = outcome.error?.code == ErrorCodes.TIMEOUT
                    DecisionEntry.of(
                        request.runId,
                        DecisionEntry.TURN_LEVEL,
                        DecisionPoint.SOURCE,
                        "turn",
                        source,
                        if (timedOut) "timed_out" else "source_$source",
                        SOURCE_WHY.getValue(outcome.source) + if (timedOut) " The turn ran out of time." else "",
                    )
                }
            }
            trail.note(entry)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // The trail never fails a turn.
        }
    }

    private suspend fun answer(
        request: TurnRequest,
        beforeStep: suspend () -> StepGate,
        isCancelled: () -> Boolean,
    ): TurnOutcome {
        val started = clock.nowMillis()
        // Read once per turn: an accepted bundle applies to the next turn, and the
        // receipt must name the one this turn actually routed with.
        val tables = knowledge()

        if (request.directChat) {
            return directAnswer(request, started, tables.version)
        }
        if (!request.surfaceAvailable) {
            return TurnOutcome(
                source = TurnSource.UNAVAILABLE,
                error = HopaError(
                    ErrorCodes.DEVICE,
                    request.surfaceError.ifBlank { "no screen answered" },
                ),
                surfaceName = request.surfaceName,
                surfaceError = request.surfaceError,
                millis = clock.nowMillis() - started,
            )
        }
        // The person answered a suspended scenario question (ADR-0037): the
        // answer resumes the reviewed step through the shared approval store,
        // then the remaining steps continue. The check comes first, before any
        // planner or pattern: the answer text ("Yes, send it") matches no goal.
        val scope = request.conversationId
        val approvals = approvalsFor(scope)
        val pending = pendingScenarios[scope]
        if (pending != null && pending.approvals.peek(request.goal) != null) {
            pendingScenarios.remove(scope, pending)
            return scenario(
                request,
                pending.plan,
                tables,
                started,
                beforeStep,
                isCancelled,
                approvals = pending.approvals,
                resume = pending,
                freePlanner = if (pending.planned) planner else null,
            )
        }
        // A carried multi-app anchor chain (ADR-0037): the caller already has
        // a fixed plan (for example a resumed reviewed chain). A plan that
        // sends something out asks first - the send is sensitive, so the plan
        // is the question regardless of planFirst; a benign chain runs
        // directly. Goal routing is never template-based: a configured planner
        // owns the goal below.
        val scenarioPlan = request.scenarioPlan
        if (scenarioPlan != null) {
            val planWasApproved = request.planApproved ||
                request.appPlan?.state == com.hopa.agent.plan.PlanState.APPROVED
            if (scenarioPlan.hasOutward && !planWasApproved) {
                return scenarioPlan(request, scenarioPlan, tables, started)
            }
            return scenario(
                request,
                scenarioPlan,
                tables,
                started,
                beforeStep,
                isCancelled,
                approvals = approvals,
            )
        }
        val graphOnly = request.useGraphs && graphs != null && !request.graphFallback
        val known = if (request.useGraphs) {
            runCatching { graphs?.target(request.goal) }.getOrNull()
        } else {
            null
        }

        // The loop decides every step. These only choose which rungs it gets:
        // the graph, a canonical command, the model, and the API last when the
        // person allowed it. A graph-only turn ends with the refusal.
        val cloud = fallbackSteps
            ?.takeIf { request.cloudFallback }
            ?.let { ModelDecisionPolicy(steps = it, knowledge = { tables }) }
        val model = FallbackDecisionPolicy(
            primary = ModelDecisionPolicy(
                steps = steps,
                knowledge = { tables },
                screenLimit = request.screenCharLimit,
                compact = request.compactPrompt,
            ),
            hasFallback = cloud != null,
            primaryBudgetMillis = if (cloud != null) LOCAL_STEP_BUDGET_MS else 0,
        )
        val graph = if (request.useGraphs && graphs != null) {
            HandGraphDecisionPolicy(graphs)
        } else {
            null
        }
        // The anchors share the graph slot: the hand-written graph first, then
        // the anchor apps. They take the steps they are sure of; NoPath hands a
        // step to the next rung, so an unsure anchor never answers for the model.
        // A "Yes"/"No" answer to a pending anchor question resumes the reviewed
        // step through the store even though it matches no mission pattern.
        // An anchor claims a goal only while its app is already in front:
        // which app to launch is the model's decision (the loop's ui.launch),
        // so a greedy pattern can never hijack another app's goal.
        // With a planner the anchors are routed by the orchestrator instead, so
        // the classic chain drops the anchor rung: the model never drives a
        // step of an app the planner already handed to its anchor.
        // The model planner adds a second model call per step. On-device models
        // stay on the classic one-call-per-action ladder instead.
        val plannerActive = planner != null && !request.compactPrompt
        val anchor =
            if ((!plannerActive || graphOnly) && request.useGraphs &&
                (coveredByAnchors(request.goal) || approvals.peek(request.goal) != null)
            ) {
                AnchorDecisionPolicy(
                    request.goal,
                    anchors,
                    // The calendar's selectors are relative to the DEVICE date, not
                    // the host's: the clock reads the phone. atZone().toLocalDate()
                    // works from API 26; LocalDate.ofInstant needs API 34 and
                    // crashed the turn on Android 12 devices.
                    now = Instant.ofEpochMilli(clock.nowMillis())
                        .atZone(ZoneId.systemDefault())
                        .toLocalDate(),
                    approvals = approvals,
                    // Graph-only has no model rung to open the app; the anchor
                    // the goal belongs to launches it itself.
                    allowLaunch = graphOnly,
                )
            } else {
                null
            }
        // The anchor keeps the step it is sure of; a trigger the fallback
        // factory wrapped around it hands the failing step to the decision
        // model and latches for the rest of the turn.
        val anchorRung = anchor?.let { policy -> anchorFallback?.invoke(policy) ?: policy }
        val command = commands
            ?.takeIf { request.instantCommands }
            ?.let { CommandDecisionPolicy(it) }
        // The plan gate comes before any of this: it needs no screen.
        // A canonical command needs no plan: asking a model to write steps for
        // "open settings" is slower and less predictable than opening it. The
        // policy runs it inside the loop; this only skips the plan gate.
        val commandCanAnswer = commands?.let { classifier ->
            request.instantCommands &&
                runCatching { classifier.classify(request.goal, request.installedApps) }
                    .getOrNull() != null
        } == true
        val planApproved = request.planApproved ||
            request.appPlan?.state == com.hopa.agent.plan.PlanState.APPROVED
        // Calendar event creation has one deterministic system flow on-device:
        // open the prefilled editor with system.addEvent, tap Save and finish.
        // A stored recipe from an older failed attempt must not shadow it.
        val calendarEvent = if (request.compactPrompt) calendarEventGoal(request) else null
        // A goal a graph covers needs no plan: its steps are written already.
        if (!graphOnly && request.planFirst && !planApproved && known == null && !commandCanAnswer &&
            anchor == null && calendarEvent == null
        ) {
            return plan(request, started)
        }

        // A stored recipe is the first rung: its steps already worked once. It
        // asks the same loop for one recorded action per pass and gives up
        // quietly when an anchor is gone. A report/question goal ("describe
        // what you see") needs the answer from the final screen, so replaying
        // taps alone would replace the answer with a canned sentence; keep it
        // on the model path.
        val recipe = if (
            !graphOnly && request.replay && calendarEvent == null && !asksForReport(request.goal)
        ) {
            runCatching { recipes?.find(request.goal) }.getOrNull()
                ?.takeIf { it.replayable }
                ?.takeIf { it.supports(request.installedApps) }
                ?.takeIf { stored ->
                    stored.app.isBlank() ||
                        request.installedApps.any { it.packageName.equals(stored.app, ignoreCase = true) }
                }
                ?.let { RecipeDecisionPolicy(it) }
        } else {
            null
        }
        var preUsage = com.hopa.contracts.model.ModelUsage()
        // Single-app tasks (ADR-0037, revised): the model break prompt turns the
        // request into `{app, task, arguments}`; the one-app expert tool reads
        // the task catalog, tries deeplink/intent/internal API and falls back
        // to the app's anchor. A multi-app request answers `multi` and goes to
        // the model orchestrator below.
        if (planner == null && !request.compactPrompt && taskBreaker != null && taskTool != null &&
            request.scenarioPlans && request.useGraphs && !graphOnly
        ) {
            val now = Instant.ofEpochMilli(clock.nowMillis())
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
            val broken = taskBreaker.breakTask(request.goal)
            preUsage = broken.usage
            val appTask = broken.task
            if (appTask != null) {
                val resolved = taskTool.resolve(appTask, now)
                val anchor = resolved?.let { result ->
                    anchors.firstOrNull { candidate ->
                        candidate.id.equals(result.app.anchor, ignoreCase = true) ||
                            candidate.name.equals(result.app.name, ignoreCase = true)
                    }
                }
                val missionText = resolved?.anchorMission.orEmpty()
                val parsed = if (anchor != null && missionText.isNotBlank()) {
                    MissionParser.parse(anchor, missionText)
                } else {
                    null
                }
                if (resolved != null && resolved.ok && anchor != null && parsed?.status == "OK") {
                    val plan = MissionPlan(
                        goal = request.goal,
                        steps = listOf(
                            MissionPlanStep(
                                app = anchor.id.ifBlank { anchor.name },
                                kind = resolved.anchorKind.ifBlank { parsed.kind.orEmpty() },
                                mission = missionText,
                                outward = resolved.anchorKind == "send",
                            ),
                        ),
                    )
                    val outcome = scenario(request, plan, tables, started, beforeStep, isCancelled)
                    return outcome.copy(usage = outcome.usage.plus(preUsage))
                }
            }
        }
        // The planner-orchestrated path (ADR-0037, revised): the model reads
        // the goal, picks the next app and formalizes an anchor mission for it
        // - or routes the step to the general loop when no anchor covers it.
        // Commands, graphs and the plan gate ran ahead of it; the anchors do
        // not double-route inside the loop (the planner is the only router).
        // The deterministic rungs go first: a stored recipe, a hand-written
        // graph or a canonical command already knows the path, so the planner
        // is not asked at all (no extra model call on "open settings" or a
        // replayed recipe). The planner routes the remaining goals.
        val deterministic = recipe != null || known != null || commandCanAnswer
        if (plannerActive && request.scenarioPlans && request.useGraphs && !graphOnly && !deterministic) {
            // An approved plan is the plan: run its steps as written instead
            // of asking the planner to write the same plan again.
            val approved = if (planApproved) approvedScenarioPlan(request) else null
            if (approved != null) {
                val outcome = scenario(
                    request,
                    approved,
                    tables,
                    started,
                    beforeStep,
                    isCancelled,
                    approvals = approvals,
                )
                return outcome.copy(usage = outcome.usage.plus(preUsage))
            }
            val outcome = scenario(
                request,
                MissionPlan(
                    goal = request.goal,
                    steps = emptyList(),
                    stopOnAppFailure = true,
                ),
                tables,
                started,
                beforeStep,
                isCancelled,
                approvals = approvals,
                freePlanner = planner,
            )
            return outcome.copy(usage = outcome.usage.plus(preUsage))
        }
        val policy = when {
            graphOnly -> ChainDecisionPolicy(
                listOfNotNull(
                    graph,
                    anchor,
                    SayDecisionPolicy(
                        answer = GRAPH_ONLY_ANSWER,
                        error = HopaError(ErrorCodes.BLOCKED, "no graph for this goal"),
                    ),
                ),
            )
            else -> ChainDecisionPolicy(
                listOfNotNull(
                    recipe,
                    calendarEvent,
                    graph,
                    anchorRung,
                    command,
                    CameraVideoDecisionPolicy(),
                    ColorCanvasDecisionPolicy(),
                    ListDeleteDecisionPolicy(),
                    CredentialLoginDecisionPolicy(),
                    tree?.takeIf { !request.compactPrompt },
                    model,
                    cloud,
                ),
            )
        }
        val outcome = fromModel(
            request,
            started,
            isCancelled,
            tables,
            policy,
            graph != null || anchor != null,
            beforeStep,
        )
        return outcome.copy(usage = outcome.usage.plus(preUsage))
    }

    /** A goal whose answer comes from the final screen, not from its taps. */
    private fun asksForReport(goal: String): Boolean = REPORT_GOAL.containsMatchIn(goal)

    private fun calendarEventGoal(request: TurnRequest): CalendarEventDecisionPolicy? {
        val zone = ZoneId.systemDefault()
        val nowLocal = Instant.ofEpochMilli(clock.nowMillis())
            .atZone(zone)
            .toLocalDateTime()
        return CalendarEventDecisionPolicy.create(request.goal, request.installedApps, nowLocal, zone)
    }

    /** True when some anchor app has a pattern this goal fully matches. */
    private fun coveredByAnchors(goal: String): Boolean = anchors.any { app ->
        runCatching { MissionParser.parse(app, goal).status == "OK" }.getOrDefault(false)
    }

    /**
     * A text-only message is one model call with no screen and no loop. It can
     * never act, so no approval gate is skipped by it.
     */
    private suspend fun directAnswer(request: TurnRequest, started: Long, knowledgeVersion: String): TurnOutcome {
        val history = ContextBudget().fit(request.history)
        val last = history.lastOrNull()
        val messages = buildList {
            add(ModelMessage("system", DirectChatPrompt.withMemory(request.memory)))
            addAll(history)
            if (last == null || last.role != "user" || last.content != request.goal) {
                add(ModelMessage("user", request.goal))
            }
        }
        suspend fun ask(policy: StepPolicy): com.hopa.contracts.model.ModelReply? =
            withTimeoutOrNull(request.timeoutMillis) {
                policy.next(ModelRequest(messages))
            }
        suspend fun attempt(policy: StepPolicy): Result<com.hopa.contracts.model.ModelReply?> = try {
            Result.success(ask(policy))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
        var lastError: Throwable? = null
        var reply = attempt(steps).onFailure { error -> lastError = error }.getOrNull()
        val fallback = fallbackSteps
        if (reply == null && request.cloudFallback && fallback != null) {
            reply = attempt(fallback).onFailure { error -> lastError = error }.getOrNull()
        }
        if (reply == null) {
            val failure = lastError
            val timedOut = failure == null
            val message = failure?.message ?: "no model answer"
            return TurnOutcome(
                source = TurnSource.MODEL,
                answer = if (timedOut) {
                    stoppedAfter(request.timeoutMillis)
                } else {
                    "I could not answer: $message"
                },
                error = if (timedOut) {
                    HopaError(ErrorCodes.TIMEOUT, "the turn ran out of time")
                } else {
                    HopaError(ErrorCodes.MODEL, message)
                },
                knowledgeVersion = knowledgeVersion,
                surfaceName = request.surfaceName,
                millis = clock.nowMillis() - started,
            )
        }
        val answer = ModelReplyText.clean(reply.text).trim().ifBlank { "Done." }
        return TurnOutcome(
            source = TurnSource.MODEL,
            answer = answer,
            usage = reply.usage,
            knowledgeVersion = knowledgeVersion,
            surfaceName = request.surfaceName,
            millis = clock.nowMillis() - started,
            stepSources = mapOf(0 to "model"),
        )
    }

    /** Answers with the steps to approve; the person's yes sends a new request. */
    private suspend fun plan(request: TurnRequest, started: Long): TurnOutcome {
        val steps = plans
            ?.let { source -> runCatching { source.plan(request.goal) }.getOrDefault(emptyList()) }
            .orEmpty()
        return TurnOutcome(
            source = TurnSource.PLAN,
            pendingPlan = steps,
            appPlan = com.hopa.agent.plan.AppPlan.of(
                goal = request.goal,
                lines = steps,
                installed = request.installedApps,
            ),
            error = if (steps.isEmpty()) HopaError(ErrorCodes.MODEL, "No plan came back") else null,
            surfaceName = request.surfaceName,
            millis = clock.nowMillis() - started,
        )
    }

    /** The scenario plan as the approval question: nothing runs until approved. */
    private fun scenarioPlan(
        request: TurnRequest,
        plan: com.hopa.agent.plan.MissionPlan,
        tables: CatalogSnapshot,
        started: Long,
    ): TurnOutcome {
        val lines = plan.steps.map { "${it.app}: ${it.mission}" }
        return TurnOutcome(
            source = TurnSource.PLAN,
            pendingPlan = lines,
            appPlan = com.hopa.agent.plan.AppPlan.of(
                goal = request.goal,
                lines = lines,
                installed = request.installedApps,
            ),
            surfaceName = request.surfaceName,
            knowledgeVersion = tables.version,
            millis = clock.nowMillis() - started,
        )
    }

    /**
     * One approved scenario through the orchestrator: its missions run one at
     * a time - anchors execute their formalized missions, apps without an
     * anchor run in the general loop, and a suspended question waits for the
     * person's answer.
     */
    private suspend fun scenario(
        request: TurnRequest,
        plan: com.hopa.agent.plan.MissionPlan,
        tables: CatalogSnapshot,
        started: Long,
        beforeStep: suspend () -> StepGate,
        isCancelled: () -> Boolean,
        approvals: AnchorApprovalStore = approvalsFor(request.conversationId),
        resume: PendingScenario? = null,
        freePlanner: StepPlanner? = null,
    ): TurnOutcome {
        val runner = ScenarioOrchestrator(
            anchors = anchors,
            executorFor = executorFor,
            recorder = recorder,
            clock = clock,
            knowledge = { tables },
            now = Instant.ofEpochMilli(clock.nowMillis())
                .atZone(ZoneId.systemDefault())
                .toLocalDate(),
            ask = ask,
            // The conversation's own store: a suspended question resumes in a
            // later turn through the same instance, exactly once.
            approvals = approvals,
            planner = freePlanner,
            // An app the anchors do not cover runs completely in the general
            // loop: the model opens it and acts through the device interface.
            modelStep = ModelStepRunner { sub, goal, gate, cancelled ->
                modelStep(sub, goal, tables, gate, cancelled)
            },
            fallbackFor = anchorFallback ?: { policy -> policy },
            taskTool = taskTool,
        )
        // The scenario gets the same one deadline as a normal turn: a hung
        // observation or a wedged app must not hang the turn forever.
        val result = withTimeoutOrNull(request.timeoutMillis) {
            runner.run(request, plan, resume, beforeStep, isCancelled)
        }
        if (result == null) {
            return TurnOutcome(
                source = TurnSource.SCENARIO,
                answer = stoppedAfter(request.timeoutMillis),
                error = HopaError(ErrorCodes.TIMEOUT, "the turn ran out of time"),
                surfaceName = request.surfaceName,
                knowledgeVersion = tables.version,
                millis = clock.nowMillis() - started,
            )
        }
        // A step asked and nobody answered in the turn: the question ends the
        // turn, and the person's answer resumes the reviewed step next turn.
        if (result.pending != null) {
            pendingScenarios[request.conversationId] = result.pending
        }
        // A clean scenario turn is worth replaying next time, like any other
        // turn: the same goal then hits the recipe rung before the planner.
        val saved = if (result.pending == null) {
            saveRecipe(
                request,
                result.records,
                result.error,
                result.options,
                result.answer,
                null,
            )
        } else {
            false
        }
        return TurnOutcome(
            source = TurnSource.SCENARIO,
            answer = result.answer,
            records = result.records,
            narration = result.narration,
            options = result.options,
            error = result.error,
            usage = result.usage,
            collected = result.collected,
            stepSources = result.stepSources,
            handoffs = result.handoffs,
            recipeSaved = saved,
            surfaceName = request.surfaceName,
            knowledgeVersion = tables.version,
            millis = clock.nowMillis() - started,
            needsApproval = result.needsApproval,
        )
    }

    /**
     * The approved client plan as scenario steps: each line runs as written.
     * A line that fills an anchor mission runs in that anchor; anything else
     * runs in the general loop with the line as its goal.
     */
    private fun approvedScenarioPlan(request: TurnRequest): com.hopa.agent.plan.MissionPlan? {
        val plan = request.appPlan ?: return null
        if (plan.state != com.hopa.agent.plan.PlanState.APPROVED) return null
        val steps = plan.steps.mapNotNull { step ->
            val line = step.goal.trim()
            if (line.isEmpty()) return@mapNotNull null
            val anchor = anchors.firstOrNull { app ->
                app.id.equals(step.app, ignoreCase = true) ||
                    app.name.equals(step.app, ignoreCase = true) ||
                    app.packageName.equals(step.app, ignoreCase = true)
            }
            if (anchor != null && MissionParser.parse(anchor, line).status == "OK") {
                com.hopa.agent.plan.MissionPlanStep(
                    app = anchor.id.ifBlank { anchor.name },
                    kind = "planned",
                    mission = line,
                )
            } else {
                com.hopa.agent.plan.MissionPlanStep(
                    app = "model",
                    kind = "planned",
                    mission = line,
                )
            }
        }
        if (steps.isEmpty()) return null
        return com.hopa.agent.plan.MissionPlan(
            goal = plan.goal.ifBlank { request.goal },
            steps = steps,
            state = com.hopa.agent.plan.PlanState.APPROVED,
        )
    }

    /**
     * One general-loop step for an app the anchors do not cover: the same
     * rungs as a normal turn (recipe, command, tree, model, cloud), without
     * the anchor rung and without the hand-written graph - the planner already
     * chose the step, and graph_v1 must not re-plan or hijack it.
     */
    private suspend fun modelStep(
        request: TurnRequest,
        goal: String,
        tables: CatalogSnapshot,
        beforeStep: suspend () -> StepGate,
        isCancelled: () -> Boolean,
    ): com.hopa.contracts.turn.TurnResult? {
        val cloud = fallbackSteps
            ?.takeIf { request.cloudFallback }
            ?.let { ModelDecisionPolicy(steps = it, knowledge = { tables }) }
        val model = FallbackDecisionPolicy(
            primary = ModelDecisionPolicy(
                steps = steps,
                knowledge = { tables },
                screenLimit = request.screenCharLimit,
                compact = request.compactPrompt,
            ),
            hasFallback = cloud != null,
            primaryBudgetMillis = if (cloud != null) LOCAL_STEP_BUDGET_MS else 0,
        )
        val command = commands
            ?.takeIf { request.instantCommands }
            ?.let { CommandDecisionPolicy(it) }
        val recipe = if (request.replay) {
            runCatching { recipes?.find(goal) }.getOrNull()
                ?.takeIf { it.replayable }
                ?.takeIf { it.supports(request.installedApps) }
                ?.takeIf { stored ->
                    stored.app.isBlank() ||
                        request.installedApps.any { it.packageName.equals(stored.app, ignoreCase = true) }
                }
                ?.let { RecipeDecisionPolicy(it) }
        } else {
            null
        }
        val policy = ChainDecisionPolicy(
            listOfNotNull(
                recipe,
                command,
                CameraVideoDecisionPolicy(),
                ColorCanvasDecisionPolicy(),
                ListDeleteDecisionPolicy(),
                CredentialLoginDecisionPolicy(),
                tree,
                model,
                cloud,
            ),
        )
        val loop = AgentLoop(
            policy = policy,
            device = request.device,
            executor = executorFor(request.device),
            recorder = recorder,
            clock = clock,
            webAvailable = request.webAvailable,
            visibleWeb = request.visibleWeb,
            knowledge = tables,
            decisions = decisions,
            maxTokensPerTurn = request.maxTokensPerTurn,
            config = com.hopa.agent.loop.LoopConfig(
                maxSteps = if (request.maxSteps > 0) request.maxSteps else 14,
            ),
            trail = trail,
        )
        return loop.run(
            runId = "${request.runId}-model",
            traceId = request.traceId,
            context = TurnContext(
                goal = goal,
                // The planner's step names one app, but the model must still
                // know the whole task so it gathers only what later steps need.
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
                stopOnAppFailure = false,
                planSteps = emptyList(),
            ),
            isCancelled = isCancelled,
            onProgress = request.onProgress,
            beforeStep = beforeStep,
        )
    }

    private suspend fun fromModel(
        request: TurnRequest,
        started: Long,
        isCancelled: () -> Boolean,
        tables: CatalogSnapshot,
        policy: DecisionPolicy,
        graphInChain: Boolean = false,
        beforeStep: suspend () -> StepGate = { StepGate.Proceed },
    ): TurnOutcome {
        // An anchor mission spans a launch, the settle re-observations and a
        // whole app flow (maps: home -> search -> place -> route); the
        // single-app loop's 14 steps run out right after the destination
        // commit. The scenario runner already gives its steps 28; the
        // graph/anchor chain gets the same budget here.
        val config = if (request.maxSteps > 0) {
            com.hopa.agent.loop.LoopConfig(maxSteps = request.maxSteps)
        } else if (graphInChain) {
            com.hopa.agent.loop.LoopConfig(maxSteps = 28)
        } else {
            com.hopa.agent.loop.LoopConfig()
        }
        val loop = AgentLoop(
            policy = policy,
            device = request.device,
            executor = executorFor(request.device),
            recorder = recorder,
            clock = clock,
            webAvailable = request.webAvailable,
            visibleWeb = request.visibleWeb,
            knowledge = tables,
            decisions = decisions,
            maxTokensPerTurn = request.maxTokensPerTurn,
            config = config,
            trail = trail,
        )
        val result = withTimeoutOrNull(request.timeoutMillis) {
            loop.run(
                runId = request.runId,
                traceId = request.traceId,
                context = TurnContext(
                    goal = request.goal,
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
                    stopOnAppFailure = (request.appPlan?.steps?.count { it.app.isNotBlank() } ?: 0) > 1,
                    planSteps = request.appPlan?.steps
                        ?.map { PlanStep(goal = it.goal, app = it.app) }
                        .orEmpty(),
                ),
                isCancelled = isCancelled,
                onProgress = request.onProgress,
                beforeStep = beforeStep,
            )
        }

        if (result == null) {
            return TurnOutcome(
                source = sourceOf(graphInChain, emptySet()),
                knowledgeVersion = tables.version,
                answer = stoppedAfter(request.timeoutMillis),
                error = HopaError(ErrorCodes.TIMEOUT, "the turn ran out of time"),
                surfaceName = request.surfaceName,
                millis = clock.nowMillis() - started,
            )
        }

        // The loop returns no screen, so a turn with checkpoints reads the final
        // one itself. That is the only extra observation, and only when asked.
        val screen = if (request.checkpoints.isEmpty()) {
            null
        } else {
            runCatching { request.device.observe() }.getOrNull()
        }
        val verification = if (request.checkpoints.isEmpty()) {
            null
        } else {
            verifier.verify(screen, request.checkpoints)
        }

        val source = sourceOf(graphInChain, result.sources)
        return TurnOutcome(
            source = source,
            modelInput = if (MODEL_INPUT in result.sources) MODEL_INPUT_TREE else "",
            knowledgeVersion = tables.version,
            answer = result.answer,
            records = result.records,
            narration = result.narration,
            options = result.options,
            error = result.error,
            usage = result.usage,
            stepSources = result.stepSources,
            handoffs = result.handoffs,
            functionResults = result.functionResults,
            surfaceName = request.surfaceName,
            needsApproval = result.needsApproval,
            checkpoints = verification,
            finalScreen = screen,
            // The recipe is a policy now, but its receipt still lists the steps
            // it replayed, exactly as the old fast path did.
            replaySteps = if (source == TurnSource.RECIPE) {
                result.records.mapIndexed { index, record -> "${index + 1}. ${record.action.kind}" }
            } else {
                emptyList()
            },
            recipeSaved = saveRecipe(
                request,
                result.records,
                result.error,
                result.options,
                result.answer,
                verification,
            ),
            millis = clock.nowMillis() - started,
        )
    }

    /**
     * A recipe is worth storing only when the next replay could trust it: the
     * turn finished cleanly, something verified, the person's checkpoints hold,
     * and every step that names a ref recorded what that ref pointed at.
     */
    private suspend fun saveRecipe(
        request: TurnRequest,
        records: List<com.hopa.contracts.wire.RunRecord>,
        error: HopaError?,
        options: List<String>,
        answer: String,
        verification: GoalVerification?,
    ): Boolean {
        val store = recipes ?: return false
        if (error != null || options.isNotEmpty() || asksForReport(request.goal)) {
            return false
        }
        // Event creation changes external state; replaying an old recording is
        // both unnecessary (the system editor is deterministic) and creates
        // duplicates. Keep these goals out of the recipe store.
        if (request.compactPrompt && calendarEventGoal(request) != null) {
            return false
        }
        // A turn that ended on a refusal is not a working recipe: replaying it
        // would put the same question to the person again. A recipe also never
        // bakes a person's approval in: the gate has to ask again on replay,
        // and a send (no proof replay) stays out of the store.
        if (records.any { it.error == ErrorCodes.REFUSED }) {
            return false
        }
        // A recipe must replay cleanly; do not bake a failed or unexecuted
        // step from a recovered anchor/model fallback into the stored path.
        if (records.any { !it.executed || it.error != null }) {
            return false
        }
        if (records.any { it.approved == true || it.classification == "sensitive" }) {
            return false
        }
        if (records.isEmpty() || records.none { it.verified }) {
            return false
        }
        if (verification?.complete == false) {
            return false
        }
        if (records.any { !it.action.ref.isNullOrBlank() && it.targetKey.isNullOrBlank() }) {
            return false
        }
        // A record with a redacted credential is not a replayable recipe.
        if (records.any { it.action.text == "[redacted]" }) {
            return false
        }
        return runCatching {
            val versions = records
                .mapNotNull { record -> record.action.app?.takeIf { it.isNotBlank() } }
                .distinct()
                .associateWith { packageName ->
                    request.installedApps
                        .firstOrNull { it.packageName.equals(packageName, ignoreCase = true) }
                        ?.version
                        .orEmpty()
                }
            store.save(
                goal = request.goal,
                steps = records.map { it.action },
                anchors = records.map { it.targetKey.orEmpty() },
                screenHash = records.first().beforeHash.orEmpty(),
                endHash = records.last().afterHash.orEmpty(),
                summary = answer,
                results = records.map { record ->
                    if (record.executed) "done" else "failed: ${record.error.orEmpty()}"
                },
                versions = versions,
            )
        }.isSuccess
    }

    private fun stoppedAfter(timeoutMillis: Long): String = if (timeoutMillis >= 60_000) {
        // Ceiling division: a 170 s overlay budget must say three minutes, not two.
        "I stopped after ${(timeoutMillis + 59_999) / 60_000} minutes."
    } else {
        "I stopped after ${timeoutMillis / 1_000} seconds."
    }

    private companion object {
        /** One sentence per source, for the turn-level trail entry. */
        val SOURCE_WHY = mapOf(
            TurnSource.RECIPE to "A recipe that worked before matched this request, so it was replayed.",
            TurnSource.MODEL to "The model chose the steps, one screen at a time.",
            TurnSource.PLAN to "Plan-first is on, so a plan was written first.",
            TurnSource.COMMAND to "This is a known command, so it ran without a model.",
            TurnSource.GRAPH to "A known path for this app ran the steps.",
            TurnSource.SCENARIO to "A planned chain of anchor and app steps ran; each step reported what it did.",
            TurnSource.TREE to "The on-device ranker chose at least one step.",
            TurnSource.UNAVAILABLE to "No screen answered.",
            TurnSource.BUDGET to "The daily budget is used.",
        )

        /**
         * A graph step spends no tokens, so a turn that never asked a model is a
         * graph turn: the receipt can say Graph without a per-step source.
         */
        /**
         * The path the receipt may name: a model rung outranks a command, a
         * command outranks anchors, and anchors outranks the refusal sentence.
         */
        fun sourceOf(graphInChain: Boolean, sources: Set<String>): TurnSource = when {
            "tree" in sources -> TurnSource.TREE
            "model" in sources -> TurnSource.MODEL
            "command" in sources -> TurnSource.COMMAND
            "calendar" in sources -> TurnSource.COMMAND
            "anchors" in sources -> TurnSource.GRAPH
            "recipe" in sources -> TurnSource.RECIPE
            sources.isEmpty() && graphInChain -> TurnSource.GRAPH
            sources.isEmpty() -> TurnSource.MODEL
            else -> TurnSource.GRAPH
        }

        /** The policy name `ModelDecisionPolicy` reports; the receipt names its input. */
        const val MODEL_INPUT = "model"
        const val MODEL_INPUT_TREE = "uia-tree"

        val REPORT_GOAL = Regex(
            """(?i)\b(describe|explain|tell me|what|which|how many|how much|where|when|who|""" +
                """read|report|summarize)\b|опиши|расскажи|что|какой|сколько|где|когда|кто|объясни""",
        )

        /**
         * How long one local step may run when the API is waiting behind it.
         * The turn has a ten-minute deadline; this leaves half of it for the
         * fallback instead of letting the local model spend all of it.
         */
        const val LOCAL_STEP_BUDGET_MS = 300_000L

        const val GRAPH_ONLY_ANSWER =
            "I only have graphs for a few apps. Switch Steps to Auto or Model for this goal."
    }
}
