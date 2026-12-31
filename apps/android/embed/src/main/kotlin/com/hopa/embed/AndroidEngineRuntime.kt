package com.hopa.embed

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.decision.DecisionRuntime
import com.hopa.approval.UiApprovalGateway
import com.hopa.backend.files.client.OkHttpFileHttp
import com.hopa.backend.link.FileFields
import com.hopa.backend.pairing.BackendUrls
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
import com.hopa.data.store.DataStoreWrappedDevices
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
import com.hopa.embed.link.BackendContentKey
import com.hopa.embed.link.BackendLinkPorts
import com.hopa.embed.link.EmbeddedBackendLink
import com.hopa.embed.link.remote.ProcessedTaskStore
import com.hopa.embed.link.remote.ReceivedFileOffer
import com.hopa.embed.link.remote.RemoteFileOutcome
import com.hopa.embed.link.remote.RemoteFileReceiver
import com.hopa.embed.link.WrappedDeviceRecord
import com.hopa.inference.choice.ProviderChoiceRules
import com.hopa.inference.client.ModelFactory
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runtime.RunGate
import com.hopa.stores.AppSettings
import com.hopa.stores.ComparisonStore
import com.hopa.stores.SettingsRepository
import com.hopa.stores.TokenBudget
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient

/**
 * The Android composition root for the embedded facade: the same wiring as
 * HOPA's AppContainer/RunCoordinator, with no app types and no excluded modules.
 */
internal class AndroidEngineRuntime(
    internal val context: Context,
    internal val config: EngineConfig,
    /** The host's shared gate when it owns one; a standalone embed builds its own. */
    internal val runGate: RunGate = RunGate(),
    /** The host's approval gateway when it already owns one for its chat turns. */
    approvalGateway: UiApprovalGateway? = null,
    /** App-only hooks (push token, notifications, files, surfaces) for the backend link. */
    private val linkPorts: BackendLinkPorts = BackendLinkPorts(),
) {
    internal val settings: SettingsRepository = DataStoreSettingsRepository(
        context = context,
        secrets = KeystoreSecretStore(context),
    )
    internal val database = HopaDatabase.build(context)
    private val wrappedDevicesStore = DataStoreWrappedDevices(context)
    private val wrappedDevices = object : WrappedDeviceRecord {
        override suspend fun list(account: String): Set<String> = wrappedDevicesStore.list(account)
        override suspend fun add(account: String, deviceId: String) = wrappedDevicesStore.add(account, deviceId)
        override suspend fun remove(account: String, deviceId: String) =
            wrappedDevicesStore.remove(account, deviceId)

        override suspend fun clear() = wrappedDevicesStore.clear()
    }
    private val clock = AndroidClock()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var currentSettings = AppSettings()

    internal val packages = AndroidPackageCatalog(context)
    internal val runHistory = DbRunHistory(database.runHistoryDao())
    private val pendingApprovals by lazy { DbPendingApprovalStore(database.pendingApprovalDao()) }
    internal val gateway = approvalGateway ?: UiApprovalGateway(pendingApprovals)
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

    /** Labels the one remote run's approvals and reports its waiting state. */
    private val remoteRunContext = RemoteRunContext()

    internal val container = EngineContainer(
        model = model,
        fallbackModel = cloudModel,
        browser = AndroidBrowser(context),
        system = AndroidSystemPort(context),
        comparisons = comparisonPort,
        policy = { ApprovalPolicy(trustedApps = currentSettings.trustedApps) },
        approval = RemoteTaskApprovalGateway(gateway, remoteRunContext),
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
        val current = settings.settings.first()
        currentSettings = current
        return current
    }

    internal fun deviceFor(current: AppSettings): DevicePort =
        AccessibilityDevice(context) { current.ocr }

    internal fun device(): DevicePort = deviceFor(currentSettings)

    /** One OkHttp pool for received file downloads across deliveries. */
    private val fileHttpClient by lazy { OkHttpClient() }

    /** The host's budget when it owns one, else the same persisted file the app reads. */
    private val tokenBudget: TokenBudget by lazy {
        linkPorts.tokenBudget ?: TokenBudget(File(context.filesDir, "token-budget.txt"))
    }

    /** The embedded backend link path; created on first use. */
    internal val link: EmbeddedBackendLink by lazy {
        EmbeddedBackendLink(
            settings = settings,
            // Refresh the runtime's cached settings on every link read too, so
            // the policy and decision runtime see the person's current choices.
            currentSettings = { loadSettings() },
            runGate = runGate,
            gateway = gateway,
            processed = ProcessedTaskStore.open(context),
            run = { request ->
                val current = loadSettings()
                EmbeddedRemoteRun.execute(
                    container = container,
                    config = config,
                    request = request.copy(settings = current),
                    tokenBudget = tokenBudget,
                    decisionTrail = decisionTrail,
                )
            },
            receiveFile = { file -> receiveReceivedFile(file) },
            startService = { EmbeddedRunService.start(context) },
            stopService = { EmbeddedRunService.stop(context) },
            ports = linkPorts,
            deviceName = linkPorts.deviceName.ifBlank { Build.MODEL ?: "HOPA" },
            appVersion = linkPorts.appVersion,
            wrappedDevices = wrappedDevices,
            runContext = remoteRunContext,
        )
    }

    private suspend fun receiveReceivedFile(file: FileFields): RemoteFileOutcome {
        val current = settings.settings.first()
        val http = OkHttpFileHttp(
            baseUrl = BackendUrls.httpBase(current.backendUrl),
            token = { settings.backendAccessToken() },
            client = fileHttpClient,
        )
        val contentKey = BackendContentKey.of(settings)
        return RemoteFileReceiver(
            files = http,
            contentKey = { contentKey },
            directory = { File(context.filesDir, "received") },
            offer = { saved, name ->
                ReceivedFileOffer.offer(
                    context = context,
                    file = saved,
                    name = name,
                    notifier = linkPorts.receivedFileNotifier,
                )
            },
        ).receive(file)
    }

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
