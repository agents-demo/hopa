package com.hopa.embed

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.action.PathSelector
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.DecisionRuntime
import com.hopa.agent.decision.anchor.AnchorDecisionPolicy
import com.hopa.agent.decision.model.ModelStepPolicy
import com.hopa.agent.decision.tree.TreeRankerDecisionPolicy
import com.hopa.agent.plan.AnchorPlanSource
import com.hopa.agent.plan.PlanSource
import com.hopa.agent.plan.StepPlanner
import com.hopa.agent.recipe.RecipeStore
import com.hopa.agent.turn.TurnRequest
import com.hopa.agent.turn.TurnRunner
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.model.ActionScorer
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.ports.BrowserPort
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.ports.ScreenReaderPort
import com.hopa.contracts.ports.SystemPort
import com.hopa.contracts.turn.ComparisonPort
import com.hopa.contracts.turn.ProviderCallPort
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.classifier.IntentClassifier
import com.hopa.decision.graph.GraphStepSource
import com.hopa.decision.task.AppTaskTool
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.RunRecorder
import com.hopa.runlog.trail.DecisionTrail
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The subset of the app container a single turn needs (FR-007).
 *
 * It holds the turn wiring and constructs the [TurnRunner] and the base
 * [TurnRequest] from it, so HOPA's app and the embedded engine cannot drift.
 * Everything app-only (prompt memory, provider prompt, chat sync) stays in the
 * caller and is added to the request it returns.
 */
class EngineContainer(
    private val model: ModelPort,
    private val fallbackModel: ModelPort? = null,
    private val browser: BrowserPort? = null,
    private val system: SystemPort? = null,
    private val comparisons: ComparisonPort? = null,
    private val policy: () -> ApprovalPolicy,
    private val approval: ApprovalGateway,
    private val recorder: RunRecorder,
    private val factory: RunRecordFactory,
    private val clock: Clock,
    private val providerCalls: ProviderCallPort? = null,
    private val selector: PathSelector? = null,
    private val recipes: RecipeStore? = null,
    private val knowledge: () -> CatalogSnapshot,
    private val decisions: DecisionRuntime? = null,
    private val commands: IntentClassifier? = null,
    private val graphs: GraphStepSource? = null,
    private val treeScorer: suspend () -> ActionScorer? = { null },
    private val treeRankerEnabled: suspend () -> Boolean = { false },
    private val onTreeOutcome: (String) -> Unit = {},
    private val hybridChain: (() -> DecisionPolicy?)? = null,
    private val trail: DecisionTrail = DecisionTrail.NONE,
    private val installedApps: suspend () -> List<InstalledApp> = { emptyList() },
    private val anchors: suspend () -> List<AnchorApp> = { emptyList() },
    private val planner: suspend () -> StepPlanner? = { null },
    private val anchorFallback: ((AnchorDecisionPolicy) -> DecisionPolicy)? = null,
    private val taskTool: AppTaskTool? = null,
    private val screenReader: ScreenReaderPort? = null,
) {
    private val runnerLock = Mutex()

    @Volatile
    private var cachedRunner: TurnRunner? = null

    /**
     * One runner for a turn. [plans] stays the caller's because the plan prompt
     * carries client-specific facts about the device. The runner is cached for
     * the container's lifetime so an approval asked in one turn can be resumed
     * by the next (the approval store and pending scenario live on the runner).
     */
    suspend fun runner(plans: PlanSource? = null): TurnRunner = cachedRunner ?: runnerLock.withLock {
        cachedRunner ?: TurnRunner(
            steps = ModelStepPolicy(model),
            fallbackSteps = fallbackModel?.let { ModelStepPolicy(it) },
            executorFor = ::executorFor,
            recorder = recorder,
            clock = clock,
            recipes = recipes,
            plans = plans,
            knowledge = knowledge,
            decisions = decisions,
            commands = commands,
            graphs = graphs,
            anchors = anchors(),
            planner = planner(),
            tree = TreeRankerDecisionPolicy(
                scorer = treeScorer,
                enabled = treeRankerEnabled,
                onOutcome = onTreeOutcome,
            ),
            hybridChain = hybridChain,
            anchorFallback = anchorFallback,
            taskTool = taskTool,
            trail = trail,
        ).also { cachedRunner = it }
    }

    /** One executor per device path, sharing the gate snapshot, approval and recorder. */
    fun executorFor(device: DevicePort): ActionExecutor = ActionExecutor(
        device = device,
        browser = browser,
        system = system,
        sandbox = null,
        comparisons = comparisons,
        policy = policy,
        approval = approval,
        recorder = recorder,
        factory = factory,
        clock = clock,
        selector = selector,
        providerCalls = providerCalls,
        screenReader = screenReader,
    )

    /**
     * The parts of a request that come from the phone: the screen, the apps it
     * can open, the platform and the conversation history.
     */
    suspend fun request(
        goal: String,
        device: DevicePort,
        runId: String,
        traceId: String,
        history: List<ModelMessage> = emptyList(),
    ): TurnRequest = TurnRequest(
        goal = goal,
        device = device,
        runId = runId,
        traceId = traceId,
        history = history,
        installedApps = runCatching { installedApps() }.getOrDefault(emptyList()),
        platform = PLATFORM,
    )

    private companion object {
        const val PLATFORM = "android"
    }
}
