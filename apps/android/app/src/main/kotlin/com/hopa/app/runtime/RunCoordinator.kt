package com.hopa.app.runtime

import com.hopa.app.di.AppContainer
import com.hopa.capabilities.device.UnavailableDevicePort
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.routing.RoutePreference
import com.hopa.agent.decision.model.ModelStepPolicy
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.stores.AppSettings
import com.hopa.stores.DiagnosticsLog
import com.hopa.agent.goal.Checkpoint
import com.hopa.agent.plan.ModelPlanSource
import com.hopa.agent.plan.SingleAppTaskBreaker
import com.hopa.agent.recipe.ReplayAnswer
import com.hopa.agent.turn.TurnOutcome
import com.hopa.agent.turn.TurnRequest
import com.hopa.agent.turn.TurnRunner
import com.hopa.agent.turn.TurnSource
import com.hopa.runlog.trail.DecisionEntry
import com.hopa.runlog.trail.DecisionPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * The app's one way into a turn: it knows where the ports are, what the person
 * set, and how to describe this phone. [TurnRunner] knows what a turn is, so the
 * chat screen, a parallel run and a delivered task stop carrying their own copy
 * of plan-first, replay and recipe saving.
 */
class RunCoordinator(
    private val container: AppContainer,
) {
    /**
     * The one turn runner for the app, built on first use. The anchor graphs
     * are awaited here inside the run's context (they parse on the IO pool),
     * so the first turn never parses them on its own thread.
     */
    @Volatile
    private var runner: TurnRunner? = null

    /** The single JSON catalog and the one-app tool that reads it for this app build. */
    private val taskTool: com.hopa.decision.task.AppTaskTool by lazy {
        com.hopa.decision.task.AppTaskTool(
            catalog = com.hopa.decision.task.AppTaskCatalog.load(),
            apiAvailable = { entry ->
                entry.channelType != "api" || when (entry.actionKind) {
                    "system.setTimer", "system.setAlarm", "system.addEvent",
                    "system.openLink", "system.share", "system.sendMessage" -> true
                    "api.call" -> container.oauthProviders.byId(entry.app.orEmpty())
                        ?.operations
                        ?.any { it.id.equals(entry.ref.orEmpty(), ignoreCase = true) } == true
                    "app.function" -> true
                    else -> false
                }
            },
        )
    }

    private suspend fun runner(): TurnRunner = runner ?: TurnRunner(
        steps = ModelStepPolicy(container.model),
        fallbackSteps = ModelStepPolicy(container.cloudModel),
        executorFor = container::executorFor,
        recorder = container.recorder,
        clock = container.clock,
        recipes = container.recipes,
        plans = ModelPlanSource(container.model) { planEnvironment() },
        knowledge = { container.knowledge },
        decisions = container.decisions,
        commands = container.commands,
        graphs = container.graphs,
        anchors = container.anchorsReady(),
        scenarios = container.scenariosReady(),
        // The planner-orchestrated flow (ADR-0037, revised): the model reads
        // the goal, picks the next app and formalizes an anchor mission for it
        // from the catalogue; apps without an anchor run in the general loop.
        planner = com.hopa.agent.plan.AnchorPlanSource(
            model = container.model,
            anchors = { container.anchorsReady() },
            installedApps = {
                withContext(Dispatchers.IO) {
                    runCatching { container.packages.installed() }.getOrDefault(emptyList())
                }
            },
        ),
        // Single-app tasks: the model break prompt selects `{app, task, arguments}` and
        // hands it to the one-app tool; multi-app goals continue through the planner.
        taskBreaker = SingleAppTaskBreaker(model = container.model, tool = taskTool),
        taskTool = taskTool,
        tree = com.hopa.agent.decision.tree.TreeRankerDecisionPolicy(
            scorer = { container.treeScorer() },
            enabled = { container.settings.settings.first().treeRanker },
            onOutcome = { line -> android.util.Log.i("HopaTree", line) },
        ),
        // A failing anchor (error, timeout or ASK_MODEL) hands the turn to the
        // on-device decision model and stays there; the same download toggle
        // enables both the standalone tree rung and the anchor fallback.
        anchorFallback = { anchor ->
            com.hopa.agent.decision.anchor.AnchorWithTreeFallbackPolicy(
                anchor = anchor,
                fallback = com.hopa.agent.decision.tree.TreeRankerDecisionPolicy(
                    scorer = { container.treeScorer() },
                    enabled = { container.settings.settings.first().treeRanker },
                    firstStep = 0,
                    lastStep = Int.MAX_VALUE,
                    onOutcome = { line -> android.util.Log.i("HopaAnchorFallback", line) },
                ),
                enabled = { container.settings.settings.first().treeRanker },
                onRoute = { line -> android.util.Log.i("HopaAnchorFallback", line) },
            )
        },
        trail = container.decisionTrail,
    ).also { runner = it }

    /**
     * What the planner has to know to write steps a phone can follow. The turn
     * prompt gets the same facts; the plan prompt used to get none, so it told
     * the person to identify the device and offered Windows and macOS.
     */
    private suspend fun planEnvironment(): String {
        val current = container.settings.settings.first()
        val apps = withContext(Dispatchers.IO) {
            runCatching { container.packages.installed() }.getOrDefault(emptyList())
        }
            .map { it.label.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .take(MAX_PLAN_APPS)
        val hidden = current.screenPath == "auto" || current.screenPath == "background"
        return buildString {
            append("This is an Android phone. HOPA acts on it; you write the steps it takes.")
            append("\n")
            append(
                if (hidden) {
                    "The apps open on a hidden screen on this phone, so the person's own screen stays free."
                } else {
                    "The apps open on this phone's screen, with the person watching each tap."
                },
            )
            if (apps.isNotEmpty()) {
                append("\n")
                append("Apps on this phone: ")
                append(apps.joinToString(", "))
                append(".")
            }
            append("\nSteps are actions on this phone: open an app, tap a control by its text, ")
            append("type, scroll, wait, then check the result.")
            append("\nDo not say you cannot see the screen, and do not mention a computer, ")
            append("Windows, macOS or any other device.")
        }
    }

    private companion object {
        /** Enough to name the usual apps without turning the prompt into a list. */
        const val MAX_PLAN_APPS = 40

        /** Enough of the typed catalogue to choose from, not a full dump. */
        const val MAX_TYPED_APPS = 12
        const val MAX_TYPED_FUNCTIONS = 6
    }

    /** Everything this client can tell the runner about the screen and the person. */
    suspend fun request(
        goal: String,
        device: ScreenSourceDevice,
        settings: AppSettings,
        runId: String,
        traceId: String,
        history: List<ModelMessage> = emptyList(),
        checkpoints: List<Checkpoint> = emptyList(),
        extraMemory: String = "",
        appFunctions: String? = null,
        phoneAccess: Boolean? = null,
        webAvailable: Boolean = true,
        visibleWeb: Boolean = false,
        onProgress: ((String) -> Unit)? = null,
        appPlan: com.hopa.agent.plan.AppPlan? = null,
        budgetMillis: Long? = null,
    ): TurnRequest = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val facts = runCatching { container.memory.promptText() }.getOrDefault("")
            .let { text ->
                // A watch that just answered a question can say how hard the
                // body is working: one sentence, dropped when it is stale.
                val vitals = com.hopa.app.service.WatchVitals.promptText()
                when {
                    vitals.isEmpty() -> text
                    text.isEmpty() -> vitals
                    else -> "$text\n$vitals"
                }
            }
        val choices = runCatching { container.usage.promptText() }.getOrDefault("")
        val clock = java.time.ZonedDateTime.now()
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z"))
        val routePreferences = runCatching { container.usage.all() }
            .getOrDefault(emptyList())
            .map { RoutePreference(it.task, it.packageName, it.count, it.lastUsed) }
        // An explicit "call the app function" request must reach the model with
        // the typed catalogue; a graph that opens the app cannot return a value.
        val typed = com.hopa.catalog.routing.AppFunctionIntent.asks(goal)
        val character = "Character: ${settings.tone} tone, ${settings.chattiness} length."
        val memory = listOf(extraMemory, "Current time: $clock", choices, facts, character)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        TurnRequest(
            goal = goal,
            device = device,
            runId = runId,
            traceId = traceId,
            history = history,
            memory = memory,
            skills = runCatching { container.skills.promptText() }.getOrDefault(""),
            installedApps = runCatching { container.packages.installed() }.getOrDefault(emptyList()),
            platform = "android",
            vision = settings.vision,
            appFunctions = appFunctions ?: typedFunctions(device, goal),
            providers = runCatching { container.providerPrompt() }.getOrDefault(""),
            phoneAccess = phoneAccess ?: (device.sourceName != "fallback"),
            routePreferences = routePreferences,
            onProgress = onProgress,
            appPlan = appPlan,
            // A typed call may need one model decision plus the app's own
            // round trip, and a chained goal changes apps mid-turn, so both get
            // more than the single-app budget. A known scenario chain is a
            // chained goal by definition.
            timeoutMillis = RunBudget.timeoutMillis(typed, chained(goal), budgetMillis),
            checkpoints = checkpoints,
            replay = settings.replaySkills,
            instantCommands = !typed && settings.instantCommands,
            useGraphs = !typed && settings.stepSource != "model",
            graphFallback = !typed && settings.stepSource != "graph",
            // The known multi-app anchor chains (ADR-0037) ride the same Steps
            // setting as the anchors: off in Model-only steps.
            scenarioPlans = !typed && settings.stepSource != "model",
            cloudFallback = settings.cloudFallback,
            surfaceName = device.sourceName,
            surfaceAvailable = device.sourceName != "fallback",
            surfaceError = device.lastError,
            // The off-screen browser is available unless the caller is pinned to
            // the app in front, where the page would open where nobody can see it.
            // The app in front may itself be a browser, so it keeps the web route.
            webAvailable = webAvailable,
            visibleWeb = visibleWeb,
        )
    }
    /**
     * The plan gate asks for steps, so it gets no surface and no phone facts: a
     * plan must never open the hidden display or query the helper. A plan
     * request also never runs a known scenario chain: the orchestrator needs a
     * screen, and an outward chain needs the person's approval first.
     */
    fun planRequest(goal: String, runId: String, traceId: String): TurnRequest = TurnRequest(
        goal = goal,
        device = ScreenSourceDevice(emptyList(), UnavailableDevicePort()),
        runId = runId,
        traceId = traceId,
        planFirst = true,
        scenarioPlans = false,
    )

    suspend fun run(
        request: TurnRequest,
        isCancelled: () -> Boolean = { false },
    ): TurnOutcome {
        // The daily cap is checked before the turn starts; the per-turn cap is
        // enforced by the loop after each model reply.
        val gate = container.tokenBudget.gate()
        if (!gate.allowed) {
            DiagnosticsLog.turn(
                source = TurnSource.BUDGET.name,
                error = gate.reason,
                millis = 0,
                tokens = 0,
                surface = request.surfaceName,
            )
            return TurnOutcome(
                source = TurnSource.BUDGET,
                answer = gate.reason,
                error = HopaError(ErrorCodes.BUDGET, gate.reason),
                surfaceName = request.surfaceName,
                runId = request.runId,
            ).also { refused ->
                // The turn never reaches the runner, so its one decision is
                // noted here: "why did nothing happen?" is exactly the
                // question this card has to answer.
                try {
                    container.decisionTrail.note(
                        DecisionEntry.of(
                            runId = request.runId,
                            step = DecisionEntry.TURN_LEVEL,
                            point = DecisionPoint.END,
                            by = "turn",
                            chosen = "stop",
                            reason = "daily_budget",
                            why = "The daily token budget is used, so the turn did not start.",
                        ),
                    )
                } catch (ignored: Exception) {
                    // A trail entry is data about the turn, never the turn.
                }
                refused
            }
        }
        val budgeted = if (request.maxTokensPerTurn > 0) {
            request
        } else {
            request.copy(maxTokensPerTurn = container.tokenBudget.perTurn)
        }
        // Every turn goes through here, including hidden-display and debug
        // goals that never claim the visible phone through RunGate.claim. Mark
        // the turn active so the floating entry is always off while HOPA works.
        container.runGate.beginTurn()
        val outcome = try {
            runner().run(budgeted, isCancelled = isCancelled)
        } finally {
            container.runGate.endTurn()
        }
        DiagnosticsLog.turn(
            source = outcome.source.name,
            error = outcome.error?.message.orEmpty(),
            millis = outcome.millis,
            tokens = outcome.usage.totalTokens,
            surface = outcome.surfaceName.ifBlank { request.surfaceName },
        )
        runCatching {
            val app = outcome.records
                .lastOrNull { !it.action.app.isNullOrBlank() }
                ?.action
                ?.app
                ?.takeIf { it.isNotBlank() }
                ?: runCatching { request.device.foreground() }.getOrDefault("")
            val screen = outcome.finalScreen?.text
                ?.takeIf { it.isNotBlank() }
                ?: runCatching { request.device.observe().text }.getOrNull()
            android.util.Log.i(
                "HopaSnapshot",
                "app=$app screenChars=${screen?.length ?: 0} records=${outcome.records.size}",
            )
            val foreground = runCatching { request.device.foreground() }.getOrDefault("")
            android.util.Log.i("HopaSnapshot", "foreground=$foreground")
            val onScreen = app.isNotBlank() &&
                (foreground.isBlank() || foreground.equals(app, ignoreCase = true))
            if (onScreen && !screen.isNullOrBlank()) {
                container.snapshots.save(goal = request.goal, app = app, screen = screen)
                android.util.Log.i("HopaSnapshot", "saved ${container.snapshots.fresh().size} total")
            } else if (!onScreen) {
                android.util.Log.i("HopaSnapshot", "skipped: the app is not on screen")
            }
        }.onFailure {
            android.util.Log.i("HopaSnapshot", "save failed: ${it.message}")
        }
        val usage = container.tokenBudget.record(outcome.usage.totalTokens)
        // Warn while there is still budget left; a refusal is its own answer.
        if (
            usage.warning &&
            outcome.error?.code != ErrorCodes.BUDGET &&
            outcome.answer.isNotBlank()
        ) {
            return outcome.copy(
                answer = outcome.answer.trimEnd() +
                    "\n\nToken budget: ${usage.today} of ${usage.perDay} used today.",
            )
        }
        return outcome
    }

    /**
     * Ask the helper what the phone publishes, so the model can choose a typed
     * call over a series of taps. The whole catalogue is offered, not only the
     * foreground app: a typed call does not need the app on screen.
     */
    private suspend fun typedFunctions(device: DevicePort, goal: String): String = withContext(Dispatchers.IO) {
        val snapshot = runCatching { container.appFunctions.snapshot() }.getOrNull()
        val all = snapshot?.functions.orEmpty()
        if (all.isNotEmpty()) {
            return@withContext buildString {
                append("TYPED FUNCTIONS ON THIS PHONE. Call one with ")
                append("{\"kind\":\"app.function\",\"app\":\"<package>\",")
                append("\"ref\":\"<functionId>\",\"text\":\"<json parameters>\"}:\n")
                all.entries.sortedBy { it.key }
                    .take(MAX_TYPED_APPS)
                    .forEach { (pkg, functions) ->
                        append(pkg).append(": ")
                        append(
                            com.hopa.capabilities.display.client.AppFunctions
                                .ranked(functions, goal, MAX_TYPED_FUNCTIONS)
                                .joinToString(", ") { function ->
                                    val id = function.functionId.ifBlank { function.name }
                                    if (function.name.isBlank() || function.name == id) {
                                        id
                                    } else {
                                        "${function.name} [$id]"
                                    }
                                },
                        )
                        append("\n")
                        if (
                            pkg == "com.samsung.android.calendar" &&
                            goal.lowercase().let {
                                it.contains("calendar") || it.contains("event") || it.contains("tomorrow")
                            }
                        ) {
                            append("  createEvent params example: ")
                            append(calendarEventExample())
                            append("\n")
                        }
                    }
                if (com.hopa.catalog.routing.AppFunctionIntent.asks(goal)) {
                    append("\nThe goal explicitly asks for a typed call. Use app.function, ")
                    append("not a tap. Put the JSON object in text; if the app reports a ")
                    append("missing parameter, add it and retry once.")
                }
            }
        }
        // Older helper: fall back to the foreground app only.
        if (!container.shell.connected) {
            return@withContext ""
        }
        val foreground = runCatching { device.foreground() }.getOrDefault("")
        if (foreground.isBlank()) {
            return@withContext ""
        }
        runCatching { container.shell.appFunctions(foreground).second }.getOrDefault("")
    }

    /** A goal that names a second step after the first app needs more time. */
    private suspend fun chained(goal: String): Boolean {
        val lower = goal.lowercase()
        if (lower.contains(" then ") || lower.contains(" and then ") ||
            lower.contains("after that")
        ) {
            return true
        }
        // A known scenario chain (ADR-0037) runs several apps back to back.
        return runCatching {
            container.scenariosReady().any { template ->
                template.trigger.containsMatchIn(goal)
            }
        }.getOrDefault(false)
    }

    /** One concrete schema the Calendar app does not publish through the platform. */
    private fun calendarEventExample(): String {
        val day = java.time.LocalDate.now().plusDays(1)
        val zone = java.time.ZoneId.systemDefault().id
        fun date(hour: Int) = "\"date\":{\"year\":${day.year}," +
            "\"month\":${day.monthValue},\"day\":${day.dayOfMonth}}," +
            "\"timeOfDay\":{\"hours\":$hour,\"minutes\":0,\"seconds\":0,\"nanos\":0}"
        return "{\"createEventParams\":{\"title\":\"<place>\"," +
            "\"description\":\"<address>\",\"location\":\"<address>\"," +
            "\"startDate\":{\"timeZone\":\"$zone\",${date(10)}}," +
            "\"endDate\":{\"timeZone\":\"$zone\",${date(11)}}}}"
    }
}
