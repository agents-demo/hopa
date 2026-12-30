package com.hopa.embed

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.decision.DecisionRuntime
import com.hopa.approval.UiApprovalGateway
import com.hopa.capabilities.accessibility.state.AccessibilityState
import com.hopa.capabilities.accessibility.tree.AccessibilityDevice
import com.hopa.capabilities.browser.AndroidBrowser
import com.hopa.capabilities.display.client.DisplayToken
import com.hopa.capabilities.display.client.HelperSupervisor
import com.hopa.capabilities.display.client.ShellClient
import com.hopa.capabilities.system.AndroidClock
import com.hopa.capabilities.system.AndroidPackageCatalog
import com.hopa.capabilities.system.AndroidSystemPort
import com.hopa.catalog.store.CatalogSource
import com.hopa.catalog.store.FileCatalogStore
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.turn.ComparisonPort
import com.hopa.contracts.turn.ComparisonRow
import com.hopa.data.catalog.AssetCatalogSource
import com.hopa.data.database.HopaDatabase
import com.hopa.data.store.DataStoreSettingsRepository
import com.hopa.data.store.DbDecisionTrail
import com.hopa.data.store.DbDecisionVoteSink
import com.hopa.data.store.DbPendingApprovalStore
import com.hopa.data.store.DbRunHistory
import com.hopa.data.store.DbRunRecorder
import com.hopa.data.store.KeystoreSecretStore
import com.hopa.decision.ActionClass
import com.hopa.decision.DecisionCoordinator
import com.hopa.decision.DecisionMode
import com.hopa.decision.DecisionRegistry
import com.hopa.decision.classifier.IntentClassifier
import com.hopa.decision.graph.GraphCatalog
import com.hopa.decision.graph.HandGraphSource
import com.hopa.decision.laix.LaixDecisionLayer
import com.hopa.decision.rules.RulesDecisionLayer
import com.hopa.inference.choice.ProviderChoiceRules
import com.hopa.inference.client.ModelFactory
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runtime.RunGate
import com.hopa.stores.AppSettings
import com.hopa.stores.ComparisonStore
import com.hopa.stores.ModelModeSwitch
import com.hopa.stores.NetworkReachability
import com.hopa.stores.SettingsRepository
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * The Android composition root for the embedded facade: the same wiring as
 * HOPA's AppContainer/RunCoordinator, with no app types and no excluded modules.
 */
internal class AndroidEngineRuntime(
    internal val context: Context,
    internal val config: EngineConfig,
    /** The host's shared gate when it owns one; a standalone embed builds its own. */
    internal val runGate: RunGate = RunGate(),
) {
    internal val settings: SettingsRepository = DataStoreSettingsRepository(
        context = context,
        secrets = KeystoreSecretStore(context),
    )
    private val modelMode = ModelModeSwitch(
        settings = settings,
        online = { internetAvailable() },
    )
    private val networkReachability = NetworkReachability()
    internal val database = HopaDatabase.build(context)
    private val clock = AndroidClock()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var currentSettings = AppSettings()

    internal val packages = AndroidPackageCatalog(context)
    internal val runHistory = DbRunHistory(database.runHistoryDao())
    private val pendingApprovals = DbPendingApprovalStore(database.pendingApprovalDao())
    internal val gateway = UiApprovalGateway(pendingApprovals)
    internal val recorder = DbRunRecorder(database.runRecordDao())
    internal val decisionTrail = DbDecisionTrail(database.decisionTrailDao(), clock)
    private val factory = RunRecordFactory(clock)
    private val modelFactory = ModelFactory()
    internal val model = EmbeddedModelPort(settings, modelFactory, ProviderChoiceRules())
    internal val cloudModel = EmbeddedCloudModelPort(settings, modelFactory)
    private val comparisons = ComparisonStore(File(context.filesDir, "comparisons.json"))
    private val comparisonPort = object : ComparisonPort {
        override fun show(rows: List<ComparisonRow>) {
            comparisons.save("", rows)
        }
    }
    private val assetCatalog = AssetCatalogSource(context)
    internal val knowledgeSource: CatalogSource = FileCatalogStore(
        directory = File(context.filesDir, "knowledge"),
        fallback = assetCatalog.current(),
    )
    private val recipes = com.hopa.agent.recipe.RecipeStore(File(context.filesDir, "recipes.txt"))
    private val commands = IntentClassifier()
    private val graphs = HandGraphSource(GraphCatalog.load())
    private val mode: () -> DecisionMode = { DecisionMode.parse(currentSettings.decisionMode) }
    internal val decisions = DecisionRuntime(
        coordinator = DecisionCoordinator(
            DecisionRegistry(listOf(RulesDecisionLayer(), LaixDecisionLayer())),
        ),
        mode = mode,
        shadow = { currentSettings.shadowDecisions },
        sink = DbDecisionVoteSink(database.decisionVoteDao(), clock, mode),
        applies = { actionClass -> actionClass == ActionClass.READ && mode() !is DecisionMode.Off },
    )
    private val shell = ShellClient(DisplayToken(context).value)
    private val supervisor = HelperSupervisor(
        ping = { shell.connect(readTimeoutMs = HEALTH_READ_TIMEOUT_MS) },
        start = { false },
        stop = { shell.close() },
        pause = { delay(it) },
    )
    private val health = HiddenScreenHealth(supervisor)

    val statusSource: EngineStatusSource = AndroidStatusSource(context, settings, health)

    internal val container = EngineContainer(
        model = model,
        fallbackModel = cloudModel,
        browser = AndroidBrowser(context),
        system = AndroidSystemPort(context),
        comparisons = comparisonPort,
        policy = { ApprovalPolicy(trustedApps = currentSettings.trustedApps) },
        approval = gateway,
        recorder = recorder,
        factory = factory,
        clock = clock,
        providerCalls = null,
        recipes = recipes,
        knowledge = { knowledgeSource.current() },
        decisions = decisions,
        commands = commands,
        graphs = graphs,
        treeScorer = { null },
        treeRankerEnabled = { false },
        onTreeOutcome = {},
        trail = decisionTrail,
        installedApps = { packages.installed() },
    )

    private val executor = EmbeddedTurnExecutor(
        container = container,
        config = config,
        context = {
            val current = loadSettings()
            val screenAccess = runCatching { AccessibilityState.isEnabled(context) }
                .getOrDefault(false) && current.accessibilityAllowed
            EmbeddedTurnContext(
                device = deviceFor(current),
                surfaceName = if (screenAccess) "accessibility" else "fallback",
                screenAccess = screenAccess,
                settings = current,
            )
        },
    )

    internal suspend fun loadSettings(): AppSettings {
        // Every embedded/overlay entry point reads settings through here, so
        // reconciling here keeps their graph/plan flags in step with any network.
        runCatching { modelMode.reconcile() }
        val current = settings.settings.first()
        currentSettings = current
        return current
    }

    private fun internetAvailable(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork
        val capabilities = network?.let(manager::getNetworkCapabilities)
        return networkReachability.available(
            hasActiveNetwork = network != null,
            hasInternetCapability =
                capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
        )
    }

    internal fun deviceFor(current: AppSettings): DevicePort =
        AccessibilityDevice(context) { current.ocr }

    internal fun device(): DevicePort = deviceFor(currentSettings)

    val host = EmbeddedTurnHost(
        scope = EmbeddedRunService.turnScope,
        dispatch = { task -> mainHandler.post(task) },
        modelState = { statusSource.model() },
        screenAccess = { statusSource.screenAccess() },
        nowMillis = { clock.nowMillis() },
        gateway = gateway,
        executor = executor,
        runGate = runGate,
    )

    private companion object {
        /** Short enough for a status check; the helper socket is bounded too. */
        const val HEALTH_READ_TIMEOUT_MS = 1_000
    }
}
