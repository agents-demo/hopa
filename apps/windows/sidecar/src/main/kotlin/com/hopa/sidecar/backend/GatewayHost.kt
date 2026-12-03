package com.hopa.sidecar.backend

import com.hopa.backend.board.client.BoardLink
import com.hopa.backend.board.client.OkHttpBoardHttp
import com.hopa.backend.files.client.FileHttp
import com.hopa.backend.files.client.OkHttpFileHttp
import com.hopa.backend.link.BackendClient
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.devices.DeviceListClient
import com.hopa.backend.devices.GroupDevice
import com.hopa.backend.pairing.BackendCredentials
import com.hopa.backend.pairing.BackendPairing
import com.hopa.backend.pairing.BackendUrls
import com.hopa.sidecar.protocol.Protocol
import com.hopa.sidecar.protocol.Stdio
import com.hopa.sidecar.store.ChatStore
import com.hopa.sidecar.store.RecordStore
import com.hopa.sidecar.board.BoardRuntime
import com.hopa.sidecar.turn.RuntimeConfig
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * The one gateway operation the pairing flow needs. [GatewayHost] is the real
 * implementation; tests inject a stub so a pairing never touches the network.
 */
internal fun interface GatewayStarter {
    fun start(session: BackendSession, contentKey: ByteArray)

    /** The engine's view for a `backend.status` request; a stub reports nothing. */
    suspend fun status(): GatewayStatus = GatewayStatus(
        paired = false,
        deviceId = null,
        groupId = null,
        online = false,
        phoneOnline = false,
        phoneDeviceId = null,
    )

    /**
     * Asks the phone to approve one step. Null means no live gateway or no
     * online phone, so the approval is denied — never allowed, and never a
     * fallback to the person at the PC. A stub never reaches a phone, so it
     * reports no phone.
     *
     * [relay] carries the sidecar's fields for the phone (the A2UI card,
     * ADR-0031, and the challenge, ADR-0032); each is sent beside the typed
     * approval, unchanged. Null sends none.
     */
    suspend fun askApproval(
        request: JsonObject,
        timeoutMs: Long,
        relay: JsonObject? = null,
    ): ApprovalAnswer? = null
}

/**
 * Builds and starts the gateway from a stored session.
 *
 * Both the boot path and the `backend.pair` command go through this one helper,
 * so refresh, diag state and the turn adapter cannot drift between them. It now
 * also owns the gateway flags: a collector on the link's [BackendLink.state]
 * resolves the phone and writes [RuntimeConfig.setGatewayState] on every change,
 * so the engine — not the window — reports pairing and phone presence.
 *
 * It also owns the sync triggers: the first `Live` starts one pull-then-push
 * pass, and every `sync.changed` frame from a peer asks for another.
 */
internal class GatewayHost(
    private val io: Stdio,
    private val store: ChatStore,
    private val records: RecordStore,
    private val sessionStore: BackendSessionStore,
    private val runner: EngineTaskRunner,
    private val scope: CoroutineScope,
    private val config: RuntimeConfig,
    private val phones: PhoneDirectory,
    private val sync: BackendSyncHost? = null,
    private val onStatus: (JsonObject) -> Unit = {},
    private val directory: DeviceListClient = DeviceListClient(),
    private val boards: BoardRuntime? = null,
    private val fileHttpClient: OkHttpClient = OkHttpClient(),
    private val fileHttp: (BackendCredentials) -> FileHttp = { credentials ->
        // One OkHttpClient is shared across every file send; the pool and its
        // dispatcher threads live for the host, not per send. The bearer and
        // base URL still follow the live credentials, so a re-pair keeps working.
        OkHttpFileHttp(
            BackendUrls.httpBase(credentials.gatewayUrl),
            token = { credentials.accessToken },
            client = fileHttpClient,
        )
    },
) : GatewayStarter, TaskSender, DeviceLister {
    private var current: CoroutineScope? = null

    /** The session [start] was given; null until then, so `paired` stays false. */
    @Volatile
    private var activeSession: BackendSession? = null

    /** The link [start] built; null until then. */
    @Volatile
    private var activeLink: BackendLink? = null

    /** The latest credentials, so phone resolution follows a token rotation. */
    @Volatile
    private var activeCredentials: BackendCredentials? = null

    /** The gateway [start] built; null until then, so an ask answers no-phone. */
    @Volatile
    private var activeGateway: BackendGateway? = null

    /** The phone id resolved for the current link; null when none is online. */
    @Volatile
    private var activePhoneId: String? = null

    /** The group key this link was started with; a sealed send needs it. */
    @Volatile
    private var activeContentKey: ByteArray? = null

    @Synchronized
    override fun start(session: BackendSession, contentKey: ByteArray) {
        require(contentKey.size == CONTENT_KEY_BYTES) { "content key must be $CONTENT_KEY_BYTES bytes" }
        current?.cancel()
        sync?.stop()
        activeSession = session
        activePhoneId = null
        activeContentKey = contentKey
        var credentials = BackendCredentials(
            deviceId = session.deviceId,
            groupId = session.groupId,
            accessToken = session.accessToken,
            refreshToken = session.refreshToken,
            expiresAt = session.expiresAt,
            gatewayUrl = session.gatewayUrl,
        )
        activeCredentials = credentials
        val pairing = BackendPairing(session.gatewayUrl)
        val link: BackendLink = BackendClient(
            credentials = { credentials },
            pushToken = { null },
            refresh = {
                // A refresh rotates the token pair but not the identity, so the
                // stored device and group are copied back in. An unreachable
                // backend is left as a throw for the client's own backoff; only
                // a successful rotation is persisted.
                val refreshed = pairing.refresh(credentials.refreshToken)
                credentials = refreshed.copy(
                    deviceId = session.deviceId,
                    groupId = session.groupId,
                    gatewayUrl = session.gatewayUrl,
                )
                activeCredentials = credentials
                runCatching {
                    sessionStore.save(
                        session.copy(
                            accessToken = refreshed.accessToken,
                            refreshToken = refreshed.refreshToken,
                            expiresAt = refreshed.expiresAt,
                        ),
                    )
                }.onFailure { failed ->
                    io.log(
                        "backend session could not be saved (${failed.javaClass.simpleName}); " +
                            "reconnecting with memory only",
                    )
                }
                credentials
            },
            deviceName = "Windows PC",
            appVersion = Protocol.VERSION.toString(),
        )
        activeLink = link
        link.onSyncChanged = { sync?.onRemoteChanged() }
        val gateway = BackendGateway(
            link = link,
            contentKey = contentKey,
            run = runner::run,
            onDiagState = {
                buildJsonObject {
                    put("appVersion", Protocol.VERSION.toString())
                    put("conversations", store.list(includeArchived = true).size)
                    put("runs", records.count())
                }
            },
            deviceId = { session.deviceId },
            phoneId = { activePhoneId },
        )
        activeGateway = gateway
        // A fresh supervisor per start: stopping one gateway must not cancel the
        // scope the next one runs in. The state collector lives in the same
        // scope, so replacing a link also stops the old one reporting.
        val live = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        current = live
        val syncTrigger = LiveSyncTrigger { sync?.start() }
        live.launch {
            collectGatewayState(
                states = link.state,
                session = session,
                resolvePhone = { peers ->
                    val current = activeCredentials
                    val phone = if (current == null) null else phones.phoneId(current.gatewayUrl, current.accessToken, peers)
                    activePhoneId = phone
                    phone
                },
                config = config,
                onStatus = onStatus,
                onState = syncTrigger::onState,
            )
        }
        live.launch { startBoard(link, session, contentKey, { credentials.accessToken }, live) }
        live.launch { gateway.runForever(live) }
    }

    /** The current status for a `backend.status` request; resolves the phone on demand. */
    override suspend fun status(): GatewayStatus {
        val session = activeSession
        val link = activeLink
        val state = link?.state?.value ?: BackendState.Disconnected
        val credentials = activeCredentials
        val phoneId = if (state is BackendState.Live && session != null && credentials != null) {
            phones.phoneId(credentials.gatewayUrl, credentials.accessToken, state.peers)
        } else {
            null
        }
        return gatewayStatus(session, state, phoneId)
    }

    /**
     * Asks the phone to approve one step. Reuses [status] for the phone
     * resolution — no separate peer filter — and returns null when the gateway
     * is not live or no phone is online, which the window's `ApprovalRouter`
     * denies. The `request` carries the fields the window's approval dialog
     * shows; it becomes the frame's `approval`, with its `title` as the goal.
     * The answer comes back whole (sender and `approval` object), so the
     * sidecar can check the tap and the signature it asked for.
     */
    override suspend fun askApproval(
        request: JsonObject,
        timeoutMs: Long,
        relay: JsonObject?,
    ): ApprovalAnswer? {
        val gateway = activeGateway ?: return null
        val status = status()
        val phone = status.phoneDeviceId
        if (!status.online || phone == null) return null
        activePhoneId = phone
        val body = buildJsonObject {
            put("goal", titleOf(request))
            put("approval", request)
            // The relay adds fields; it never replaces the typed approval.
            relay?.forEach { (key, value) ->
                if (key != "goal" && key != "approval") {
                    put(key, value)
                }
            }
        }
        return gateway.askApproval(body, timeoutMs)
    }

    /**
     * Seals one goal — or, when [filePath] names a file, that file — and sends
     * it to [toDeviceId], returning the server's task id once the acceptance
     * ack names it. The goal and the file name never leave the sealed body, and
     * nothing logs them.
     *
     * A refusal is the server's own code; silence is `E_TIMEOUT`. A create is
     * never reported as accepted before the server says so.
     */
    override suspend fun send(toDeviceId: String, goal: String, filePath: String?): String {
        val gateway = activeGateway ?: throw TaskSendException("E_AUTH", "this PC is not paired")
        val session = activeSession ?: throw TaskSendException("E_AUTH", "this PC is not paired")
        val contentKey = activeContentKey ?: throw TaskSendException("E_AUTH", "this PC has no group key")
        val file = filePath?.let { path ->
            val credentials = activeCredentials ?: throw TaskSendException("E_AUTH", "this PC is not paired")
            TaskFileSender(fileHttp(credentials)).prepare(contentKey, path)
        }
        return composeAndSend(gateway, session, contentKey, toDeviceId, goal, file)
    }

    /** The group's devices, with the stored bearer; a refusal keeps its code. */
    override suspend fun list(): List<GroupDevice> {
        val credentials = activeCredentials ?: throw TaskSendException("E_AUTH", "this PC is not paired")
        return directory.list(credentials.gatewayUrl, credentials.accessToken)
    }

    /**
     * The family board rides this link (WD2): its frames come through `onBoard`, its HTTP calls use
     * the same rotating token. It selects a `kind='shared'` group from `GET /v1/groups` and opens
     * this device's `shared` wrap; the token's tenant and the session content key are never used as
     * the board's group or key unless the fetch fails at shared epoch 0 (ADR-0034 §3.12). A board
     * that cannot resolve a shared group or key leaves tasks and diagnostics untouched.
     */
    private suspend fun startBoard(
        link: BackendLink,
        session: BackendSession,
        contentKey: ByteArray,
        token: () -> String,
        live: CoroutineScope,
    ) {
        val runtime = boards ?: return
        val devicePrivateKey = runCatching { Base64.getDecoder().decode(session.privateKeyBase64) }.getOrNull()
        if (devicePrivateKey == null) {
            io.log("board: the stored device key is unreadable; the board stays off")
            return
        }
        runCatching {
            val boardLink = BoardLink(
                OkHttpBoardHttp(BackendUrls.httpBase(session.gatewayUrl), token),
                send = link::send,
            )
            val shared = runtime.resolveShared(
                link = boardLink,
                fallbackGroupId = session.groupId,
                fallbackKey = contentKey,
                devicePrivateKey = devicePrivateKey,
            ) ?: return@runCatching
            runtime.start(
                link = link,
                boardLink = boardLink,
                groupId = shared.groupId,
                deviceId = session.deviceId,
                contentKey = shared.key,
                devicePrivateKey = devicePrivateKey,
                scope = live,
            )
        }.onFailure { failed -> io.log("board: could not start (${failed.javaClass.simpleName})") }
    }

    private fun titleOf(request: JsonObject): String =
        (request["title"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: "approve this action"

    private companion object {
        const val CONTENT_KEY_BYTES = 32
    }
}

/**
 * Starts a sync pass whenever the gateway enters `Live`.
 *
 * A reconnect must pull again: the server does not replay what a peer wrote
 * while this PC was offline, so a pass that ran only on the first connection
 * would leave those ops invisible until someone happens to send `sync.changed`.
 * A presence re-emit of `Live` is not a reconnect and does not add a pass.
 */
internal class LiveSyncTrigger(private val onConnected: () -> Unit) {
    private var wasLive = false

    fun onState(state: BackendState) {
        val live = state is BackendState.Live
        if (live && !wasLive) {
            onConnected()
        }
        wasLive = live
    }
}

/**
 * Follows the link's [StateFlow], resolving the phone on `Live` and writing the
 * gateway flags and a `backend.status` event on every change. `paired` is always
 * true here: this collector only runs once a session was stored and the gateway
 * started, and a disconnect must not un-pair it.
 */
internal suspend fun collectGatewayState(
    states: StateFlow<BackendState>,
    session: BackendSession,
    resolvePhone: suspend (peers: List<String>) -> String?,
    config: RuntimeConfig,
    onStatus: (JsonObject) -> Unit,
    onState: (BackendState) -> Unit = {},
) {
    states.collect { state ->
        onState(state)
        val phoneId = if (state is BackendState.Live) resolvePhone(state.peers) else null
        config.setGatewayState(paired = true, phoneOnline = phoneId != null)
        onStatus(Protocol.backendStatus(status = gatewayStatus(session, state, phoneId)))
    }
}
