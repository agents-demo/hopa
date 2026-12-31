package com.hopa.linkhost

import com.hopa.backend.crypto.KeyWrapClient
import com.hopa.backend.devices.DeviceListClient
import com.hopa.backend.link.BackendClient
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.link.TaskDraft
import com.hopa.backend.pairing.BackendCredentials
import com.hopa.backend.pairing.BackendPairing
import com.hopa.backend.pairing.BackendUrls
import com.hopa.backend.pairing.ExchangeClient
import com.hopa.backend.pairing.X25519Keys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.security.MessageDigest
import java.util.Base64

/** Injectable intervals; production uses the contract's 30 s / 60 s / 5 s clocks. */
data class Timing(
    val signInRetryMs: Long = 30_000L,
    val authRetryMs: Long = 60_000L,
    val keyPollMs: Long = 5_000L,
    val refreshCheckMs: Long = 1_000L,
    val refreshMarginMs: Long = 60_000L,
    val ackTimeoutMs: Long = 10_000L,
    val settleWaitMs: Long = 5_000L,
)

/** Test seams; production leaves every field empty. */
class HostOverrides(
    val linkFactory: ((() -> BackendCredentials?, suspend () -> BackendCredentials?) -> BackendLink)? = null,
    val assertionSource: AssertionSource? = null,
    val exchangeFactory: ((String) -> ExchangeClient)? = null,
    val pairingFactory: ((String) -> BackendPairing)? = null,
    val keyWrapFactory: ((String) -> KeyWrapClient)? = null,
    val deviceListFactory: (() -> DeviceListClient)? = null,
)

/**
 * The running link host: background sign-in, token refresh, gateway link and
 * key wait, plus the NDJSON request surface. No approval is answered and no
 * device or model is ever run here.
 */
class LinkHost(
    private val config: CliConfig,
    private val dataDir: DataDir,
    devicePrivateKey: ByteArray,
    storedSession: StoredSession?,
    personalKey: ByteArray?,
    private val events: EventWriter,
    private val diag: (String) -> Unit,
    private val timing: Timing,
    private val overrides: HostOverrides,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val gatewayUrl: String = BackendUrls.gatewayUrl(config.backend)
    private val devicePublicKey: String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(X25519Keys.publicKeyBytes(devicePrivateKey))
    private val assertions: AssertionSource = overrides.assertionSource
        ?: config.assertionFile?.let { FileAssertionSource(it) }
        ?: IssuerAssertionSource(requireNotNull(config.issuerUrl))
    private val state: RuntimeState
    private val sessionManager: SessionManager
    private val taskStore: TaskStore
    private val taskService: TaskService
    private val keyWaiter: KeyWait
    private val deviceService: DeviceService
    private var scope: CoroutineScope? = null

    init {
        val initialSession = storedSession?.let { stored ->
            ActiveSession(
                accountId = stored.accountId,
                groupId = stored.groupId,
                deviceId = stored.deviceId,
                refreshToken = stored.refreshToken,
            )
        }
        state = RuntimeState(initialSession, personalKey, events)
        sessionManager = SessionManager(
            state = state,
            dataDir = dataDir,
            devicePublicKeyBase64 = devicePublicKey,
            gatewayUrl = gatewayUrl,
            deviceName = config.name,
            assertions = assertions,
            diag = diag,
            exchangeFactory = overrides.exchangeFactory ?: { ExchangeClient(it) },
            pairingFactory = overrides.pairingFactory ?: { BackendPairing(it) },
            signInRetryMs = timing.signInRetryMs,
            authRetryMs = timing.authRetryMs,
        )
        taskStore = TaskStore(dataDir)
        taskService = TaskService(
            state = state,
            events = events,
            store = taskStore,
            diag = diag,
            clock = clock,
            ackTimeoutMs = timing.ackTimeoutMs,
            settleWaitMs = timing.settleWaitMs,
        )
        keyWaiter = KeyWait(
            state = state,
            sessionManager = sessionManager,
            dataDir = dataDir,
            devicePrivateKey = devicePrivateKey,
            events = events,
            diag = diag,
            keyWrapFactory = overrides.keyWrapFactory ?: { KeyWrapClient(it) },
        )
        deviceService = DeviceService(
            state = state,
            sessionManager = sessionManager,
            clientFactory = overrides.deviceListFactory ?: { DeviceListClient() },
        )
    }

    fun printHello() {
        val snapshot = state.snapshot()
        events.hello(snapshot.signedIn, snapshot.keyHeld)
    }

    fun start() {
        if (scope != null) return
        val live = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = live
        live.launch { signInLoop() }
        live.launch { tokenLoop() }
        live.launch { gatewayLoop() }
        live.launch { keyLoop() }
    }

    suspend fun stop() {
        val live = scope
        scope = null
        if (live != null) {
            live.coroutineContext[Job]?.cancelAndJoin()
        }
        taskService.attachLink(null)
    }

    suspend fun handleRequest(request: JsonObject, id: String): HostResponse {
        val type = (request["type"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: return HostResponse.Respond(Protocol.error(id, ErrorCodes.SCHEMA))
        return when (type) {
            "status" -> HostResponse.Respond(statusResponse(id))
            "devices.list" -> HostResponse.Respond(devicesResponse(id))
            "task.send" -> HostResponse.Respond(taskSendResponse(id, request))
            "task.get" -> HostResponse.Respond(taskGetResponse(id, request))
            "shutdown" -> HostResponse.Shutdown(Protocol.bye(id))
            else -> HostResponse.Respond(Protocol.error(id, ErrorCodes.SCHEMA))
        }
    }

    private fun statusResponse(id: String): JsonObject {
        val snapshot = state.snapshot()
        val session = snapshot.session
        return Protocol.status(
            id = id,
            signedIn = snapshot.signedIn,
            keyHeld = snapshot.keyHeld,
            connected = snapshot.connected,
            deviceId = session?.deviceId,
            accountHash = session?.accountId?.let { sha256Hex(it) },
        )
    }

    private suspend fun devicesResponse(id: String): JsonObject = when (val outcome = deviceService.list()) {
        is DeviceListOutcome.Devices -> Protocol.devices(id, outcome.devices)
        is DeviceListOutcome.Failed -> Protocol.error(id, outcome.code)
    }

    private suspend fun taskSendResponse(id: String, request: JsonObject): JsonObject {
        val operationIdRaw = stringField(request, "operationId")
        val toDeviceId = stringField(request, "toDeviceId")
        val goal = stringField(request, "goal")
        if (operationIdRaw == null || toDeviceId == null || goal == null) {
            return Protocol.error(id, ErrorCodes.SCHEMA)
        }
        val operationId = TaskService.canonicalUuid(operationIdRaw)
            ?: return Protocol.error(id, ErrorCodes.SCHEMA)
        if (toDeviceId.isBlank() || goal.isBlank() || goal.length > TaskDraft.MAX_GOAL_CHARS) {
            return Protocol.error(id, ErrorCodes.SCHEMA)
        }
        val target = TaskService.canonicalUuid(toDeviceId)
            ?: return Protocol.error(id, ErrorCodes.DEVICE)
        return when (val outcome = taskService.send(operationId, target, goal)) {
            is SendOutcome.Sent -> Protocol.taskSent(id, outcome.taskId, outcome.replayed)
            is SendOutcome.Failed -> Protocol.error(id, outcome.code)
        }
    }

    private suspend fun taskGetResponse(id: String, request: JsonObject): JsonObject {
        val taskId = optionalStringField(request, "taskId")
        val operationId = optionalStringField(request, "operationId")
        if (taskId is OptionalField.Invalid || operationId is OptionalField.Invalid) {
            return Protocol.error(id, ErrorCodes.SCHEMA)
        }
        val taskIdValue = (taskId as? OptionalField.Value)?.value
        val operationIdValue = (operationId as? OptionalField.Value)?.value
        if (taskIdValue == null && operationIdValue == null) {
            return Protocol.error(id, ErrorCodes.SCHEMA)
        }
        return when (val outcome = taskService.get(taskIdValue, operationIdValue)) {
            is GetOutcome.Found -> Protocol.task(id, outcome.task)
            is GetOutcome.Failed -> Protocol.error(id, outcome.code)
        }
    }

    private suspend fun signInLoop() {
        while (currentCoroutineContext().isActive) {
            val snapshot = state.snapshot()
            if (snapshot.signedIn) {
                waitChangeOr(state.revision.value, pauseMs())
                continue
            }
            when (val outcome = sessionManager.signInAttempt()) {
                is SignInOutcome.Success -> Unit
                is SignInOutcome.Retry -> waitChangeOr(state.revision.value, outcome.delayMs)
            }
        }
    }

    private suspend fun tokenLoop() {
        while (currentCoroutineContext().isActive) {
            val snapshot = state.snapshot()
            val session = snapshot.session
            if (session == null) {
                waitChangeOr(state.revision.value, pauseMs())
                continue
            }
            val now = clock()
            val expires = SessionManager.parseExpiry(session.expiresAt)
            val due = session.accessToken == null || expires == null || now >= expires - timing.refreshMarginMs
            if (due) {
                when (sessionManager.refreshTokens()) {
                    RefreshOutcome.Unavailable -> {
                        diag("token refresh unavailable")
                        waitChangeOr(state.revision.value, timing.signInRetryMs)
                    }

                    else -> Unit
                }
                continue
            }
            val remaining = (expires - timing.refreshMarginMs - now).coerceAtLeast(1_000L)
            waitChangeOr(state.revision.value, minOf(remaining, maxOf(timing.refreshCheckMs, 1_000L)))
        }
    }

    private suspend fun gatewayLoop() {
        var currentLink: BackendLink? = null
        var currentGeneration = -1L
        var stateJob: Job? = null
        try {
            while (currentCoroutineContext().isActive) {
                val snapshot = state.snapshot()
                val needLink = snapshot.signedIn && snapshot.session?.accessToken != null
                if (currentLink != null && (!needLink || currentGeneration != snapshot.generation)) {
                    stopLink(currentLink, stateJob, if (needLink) "session replaced" else "signed out")
                    currentLink = null
                    stateJob = null
                    currentGeneration = -1L
                }
                if (needLink && currentLink == null) {
                    val created = createLink()
                    wireLink(created)
                    currentLink = created
                    currentGeneration = snapshot.generation
                    stateJob = scope?.launch { created.state.collect { next -> onLinkState(next) } }
                    taskService.attachLink(created)
                    scope?.let { created.start(it) }
                }
                waitChangeOr(state.revision.value, pauseMs())
            }
        } finally {
            withContext(NonCancellable) {
                currentLink?.let { stopLink(it, stateJob, "shutdown") }
                taskService.attachLink(null)
            }
        }
    }

    private suspend fun keyLoop() {
        while (currentCoroutineContext().isActive) {
            val snapshot = state.snapshot()
            if (snapshot.signedIn && !snapshot.keyHeld && snapshot.session?.accessToken != null) {
                keyWaiter.pollOnce()
                if (state.snapshot().keyHeld) continue
                waitChangeOr(state.revision.value, timing.keyPollMs)
            } else {
                waitChangeOr(state.revision.value, pauseMs())
            }
        }
    }

    private fun createLink(): BackendLink {
        val linkFactory = overrides.linkFactory
        if (linkFactory != null) {
            return linkFactory(
                { sessionManager.credentialsForLink() },
                { sessionManager.refreshForLink() },
            )
        }
        return BackendClient(
            credentials = { sessionManager.credentialsForLink() },
            pushToken = { null },
            refresh = { sessionManager.refreshForLink() },
            deviceName = config.name,
            appVersion = APP_VERSION,
        )
    }

    private fun wireLink(link: BackendLink) {
        link.onReply = { frame -> taskService.onReply(frame) }
        link.onBoard = { frame -> taskService.onServerError(frame) }
    }

    private suspend fun onLinkState(next: BackendState) {
        when (next) {
            BackendState.Disconnected -> {
                state.setPeers(emptySet())
                state.setConnected(false, "disconnected")
                taskService.onLinkLost()
            }

            BackendState.Connecting -> {
                state.setPeers(emptySet())
                state.setConnected(false, "connecting")
                taskService.onLinkLost()
            }

            is BackendState.Live -> {
                state.setPeers(next.peers.toSet())
                state.setConnected(true, null)
            }

            is BackendState.Failed -> {
                state.setPeers(emptySet())
                state.setConnected(false, next.reason.ifBlank { "link failed" })
                taskService.onLinkLost()
            }
        }
    }

    private suspend fun stopLink(link: BackendLink, stateJob: Job?, reason: String) {
        stateJob?.cancel()
        taskService.attachLink(null)
        taskService.onLinkLost()
        runCatching { link.stop() }
        state.setConnected(false, reason)
    }

    private suspend fun waitChangeOr(revisionAt: Long, timeoutMs: Long) {
        if (timeoutMs <= 0) return
        withTimeoutOrNull(timeoutMs) {
            state.revision.first { it != revisionAt }
        }
    }

    private fun pauseMs(): Long = maxOf(timing.refreshCheckMs, 1_000L)

    private fun stringField(request: JsonObject, key: String): String? {
        val primitive = request[key] as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.contentOrNull
    }

    private sealed interface OptionalField {
        data object Absent : OptionalField

        data object Invalid : OptionalField

        data class Value(val value: String) : OptionalField
    }

    private fun optionalStringField(request: JsonObject, key: String): OptionalField {
        if (!request.containsKey(key)) return OptionalField.Absent
        val element = request[key]
        if (element == null || element is JsonNull) return OptionalField.Absent
        val primitive = element as? JsonPrimitive ?: return OptionalField.Invalid
        if (!primitive.isString) return OptionalField.Invalid
        val value = primitive.contentOrNull ?: return OptionalField.Invalid
        return if (value.isBlank()) OptionalField.Absent else OptionalField.Value(value)
    }

    private fun sha256Hex(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    companion object {
        const val APP_VERSION = "link-host/1"
    }
}
