package com.hopa.embed.link

import com.hopa.approval.UiApprovalGateway
import com.hopa.backend.crypto.KeyWrapClient
import com.hopa.backend.devices.DeviceListClient
import com.hopa.backend.link.BackendClient
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.link.FileFields
import com.hopa.backend.link.ProcessedTaskLog
import com.hopa.backend.pairing.BackendCredentials
import com.hopa.backend.pairing.BackendPairing
import com.hopa.backend.pairing.ExchangeClient
import com.hopa.contracts.turn.TurnResult
import com.hopa.embed.RemoteRunContext
import com.hopa.embed.RemoteTaskEvents
import com.hopa.embed.link.remote.ApprovalSigner
import com.hopa.embed.link.remote.RemoteApprovalRunner
import com.hopa.embed.link.remote.RemoteFileOutcome
import com.hopa.embed.link.remote.RemoteRunRequest
import com.hopa.embed.link.remote.RemoteTaskRunner
import com.hopa.embed.link.remote.RemoteTaskSender
import com.hopa.embed.link.session.BackendSession
import com.hopa.runtime.RunGate
import com.hopa.stores.AppSettings
import com.hopa.stores.SettingsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * The embedded engine's one backend link path: the gateway session, the
 * composers that send tasks, the runners that receive tasks and approvals, and
 * the signed-answer key. HOPA's app reaches it through HopaEngine.backendLink;
 * T208 adds the DigitalMate sign-in facade above the same session.
 */
class EmbeddedBackendLink internal constructor(
    settings: SettingsRepository,
    private val currentSettings: suspend () -> AppSettings,
    runGate: RunGate,
    gateway: UiApprovalGateway,
    processed: ProcessedTaskLog,
    private val run: suspend (RemoteRunRequest) -> TurnResult,
    private val receiveFile: suspend (FileFields) -> RemoteFileOutcome,
    private val startService: () -> Unit,
    private val stopService: () -> Unit,
    ports: BackendLinkPorts,
    deviceName: String,
    appVersion: String,
    pairingFactory: (String) -> BackendPairing = { BackendPairing(it) },
    linkFactory: (
        credentials: BackendCredentials,
        deviceName: String,
        appVersion: String,
        pushToken: () -> String?,
        refresh: suspend () -> BackendCredentials?,
    ) -> BackendLink = { credentials, name, version, pushToken, refresh ->
        BackendClient(
            credentials = { credentials },
            pushToken = pushToken,
            refresh = refresh,
            deviceName = name,
            appVersion = version,
        )
    },
    exchangeFactory: (String) -> ExchangeClient = { ExchangeClient(it) },
    keyWrapFactory: (String) -> KeyWrapClient = { KeyWrapClient(it) },
    wrappedDevices: WrappedDeviceRecord = InMemoryWrappedDeviceRecord(),
    deviceListFactory: (String) -> DeviceListClient = { DeviceListClient() },
    authDispatcher: CoroutineDispatcher = Dispatchers.IO,
    authPollIntervalMs: Long = 5_000L,
    runContext: RemoteRunContext = RemoteRunContext(),
) {
    /** This phone's approval signing key (ADR-0032), created on first use. */
    val approvalSigner = ApprovalSigner(settings)

    val session = BackendSession(
        settings = settings,
        pairingFactory = pairingFactory,
        linkFactory = linkFactory,
        deviceName = deviceName,
        appVersion = appVersion,
        pushTokenSource = ports.pushToken,
        pushTokenFetch = ports.pushTokenFetch,
    )

    /** Device approval (D6): waiting checks, Allow wraps and Deny revokes. */
    internal val deviceApprovals = DeviceApprovals(
        settings = settings,
        wrapped = wrappedDevices,
        onlinePeers = {
            (session.state.value as? BackendState.Live)?.peers?.toSet().orEmpty()
        },
        deviceListFactory = deviceListFactory,
        keyWrapFactory = keyWrapFactory,
        dispatcher = authDispatcher,
    )

    /** DigitalMate sign-in above the same settings, session and host ports. */
    internal val auth = BackendSignIn(
        settings = settings,
        onSignedIn = {
            session.onSignedIn()
            deviceApprovals.onSignedIn()
        },
        onSignedOut = { session.disconnect() },
        deviceName = deviceName,
        pushToken = { ports.pushToken.current() },
        refreshAccessToken = { session.refreshAccessToken() },
        credentialGate = session.credentialGate,
        clearWrappedDevices = { wrappedDevices.clear() },
        exchangeFactory = exchangeFactory,
        keyWrapFactory = keyWrapFactory,
        dispatcher = authDispatcher,
        pollIntervalMs = authPollIntervalMs,
    )

    /** Remote-task lifecycle events share the listener installed through [deviceApprovals]. */
    private val taskEvents = RemoteTaskEvents(
        listener = { deviceApprovals.listenerOrNull() },
        senderView = { from -> deviceApprovals.senderView(from) },
    )

    /** One composer send: seal a goal, send it, show the peer's answer. */
    val sentTasks = RemoteTaskSender(
        deviceId = { session.deviceId },
        link = { session.currentLink() },
        contentKey = { BackendContentKey.of(settings) },
    )

    /** A task delivered by the gateway runs on the configured surface. */
    val remoteRunner = RemoteTaskRunner(
        deviceId = { session.deviceId },
        link = { session.currentLink() },
        processed = processed,
        settings = { currentSettings() },
        contentKey = { BackendContentKey.of(settings) },
        surfaces = { current -> ports.surfaces(current) },
        screen = { current -> ports.screen(current) },
        runGate = runGate,
        foreground = { ports.foreground() },
        startService = {
            runCatching { ports.remoteRunStatus(true, STARTING_LINE) }
            startService()
        },
        stopService = {
            runCatching { ports.remoteRunStatus(false, "") }
            stopService()
        },
        postApproval = { ports.postApproval() },
        releaseSurface = { ports.releaseSurface() },
        run = run,
        receiveFile = receiveFile,
        taskStarted = { session.taskStarted() },
        taskFinished = { session.taskFinished() },
        events = taskEvents,
        runContext = runContext,
    )

    /** Another device's approval question: show it and send the answer back. */
    val remoteApproval = RemoteApprovalRunner(
        deviceId = { session.deviceId },
        link = { session.currentLink() },
        ask = gateway::ask,
        sign = approvalSigner::sign,
        foreground = { ports.foreground() },
        postApproval = { ports.postApproval() },
        taskStarted = { session.taskStarted() },
        taskFinished = { session.taskFinished() },
    )

    init {
        session.onDevicesChanged = { deviceApprovals.onGatewayDevicesChanged() }
        session.onTask = { task -> remoteRunner.handle(task) }
        session.onApproval = { task -> remoteApproval.handle(task) }
        // A diagnostic is plaintext and not goal-bearing; the session acks it.
        session.onDiagnostic = {}
        session.onSyncChanged = { seq -> ports.onSyncChanged(seq) }
        session.onReply = { frame -> sentTasks.onReply(frame) }
        session.onError = { frame -> sentTasks.onError(frame) }
    }

    internal companion object {
        const val STARTING_LINE = "Starting…"
    }
}
