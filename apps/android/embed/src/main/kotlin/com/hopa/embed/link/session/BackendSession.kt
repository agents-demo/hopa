package com.hopa.embed.link.session

import com.hopa.backend.pairing.BackendCredentials
import com.hopa.backend.pairing.BackendPairingFailure
import com.hopa.backend.wire.BackendEnvelope
import com.hopa.backend.link.BackendLink
import com.hopa.backend.pairing.BackendPairing
import com.hopa.backend.link.BackendState
import com.hopa.backend.link.BackendTaskState
import com.hopa.backend.pairing.PairingLink
import com.hopa.stores.SettingsRepository
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The result of rotating the stored access token for a waiting key poll. */
internal sealed interface TokenRefresh {
    data class Refreshed(val accessToken: String) : TokenRefresh
    data object Refused : TokenRefresh
    data object Offline : TokenRefresh
}

/**
 * Owns the app's one gateway link: pair once, connect while open, close 30 s
 * after HOPA leaves, and hold a wake's socket until its queue drains or the run
 * ends. One [BackendLink] exists at a time across foreground [onForeground], a
 * wake and a refresh: two sockets could rotate the same token family. The push
 * token is asked for on start too, because a fresh install has none until
 * something requests one. No token is ever logged.
 */
class BackendSession(
    private val settings: SettingsRepository,
    pairingFactory: (String) -> BackendPairing,
    private val linkFactory: (
        credentials: BackendCredentials,
        deviceName: String,
        appVersion: String,
        pushToken: () -> String?,
        refresh: suspend () -> BackendCredentials?,
    ) -> BackendLink,
    private val deviceName: String,
    private val appVersion: String,
    private val pushTokenSource: PushTokenSource = PushTokenSource.NONE,
    private val pushTokenFetch: suspend () -> Boolean = { false },
    private val backgroundGraceMs: Long = BACKGROUND_GRACE_MS,
    private val wakeIdleMs: Long = WAKE_IDLE_MS,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex()
    private val refreshGate = Mutex()

    /** Shared with sign-in/sign-out so refresh, persist and clear never interleave. */
    internal val credentialGate = Mutex()
    private val identity = BackendIdentity(settings, refreshGate, credentialGate, pairingFactory)
    private val window = LinkWindow(scope, gate) { closeLink() }

    private val _state = MutableStateFlow<BackendState>(BackendState.Disconnected)
    val state: StateFlow<BackendState> = _state.asStateFlow()

    private val _task = MutableStateFlow(BackendTaskState())
    val task: StateFlow<BackendTaskState> = _task.asStateFlow()

    @Volatile
    var onTask: (suspend (BackendEnvelope) -> Unit)? = null

    /** A question from another device; it never runs a turn. */
    @Volatile
    var onApproval: (suspend (BackendEnvelope) -> Unit)? = null

    /** Plaintext `diag.*` deliveries; acked on the link, never goal-bearing. */
    @Volatile
    var onDiagnostic: (suspend (BackendEnvelope) -> Unit)? = null

    /** A peer wrote up to this seq; the app pulls after its own cursor. */
    @Volatile
    var onSyncChanged: (suspend (Long) -> Unit)? = null

    /** A relayed reply to a task this phone sent (`task.ack`, `task.result`, …). */
    @Volatile
    var onReply: (suspend (BackendEnvelope) -> Unit)? = null

    /**
     * A gateway `error` frame: the server refused a message this phone sent. The
     * link already routes `error` with the board frames; the session narrows it
     * to refusals so a composer can match one by its trace.
     */
    @Volatile
    var onError: (suspend (BackendEnvelope) -> Unit)? = null

    /**
     * The gateway led this phone into `Live` or re-emitted it with a new
     * presence roster (`device.hello.ack`, `presence`): the account's devices
     * may have changed, so the host re-checks waiting devices.
     */
    @Volatile
    var onDevicesChanged: (() -> Unit)? = null

    /** The live socket, for the runner that answers a delivery on it. */
    fun currentLink(): BackendLink? = link

    /** What pairing saved, or null when this phone has not paired. */
    suspend fun credentials(): BackendCredentials? = identity.stored()
    @Volatile
    private var link: BackendLink? = null
    private var stateJob: Job? = null

    @Volatile
    private var foreground = false
    @Volatile
    private var waking = false
    @Volatile
    private var disconnectPending = false
    @Volatile
    private var reopenAfterRun = false

    private val identityLock = Any()
    private var observedDeviceId = ""
    private var appliedDeviceId = ""
    private var primed = false

    /** Deliveries run on their own coroutines, so the count must not be lost. */
    private val runs = AtomicInteger()

    private val refresh: LinkRefresh =
        LinkRefresh(scope, gate, runs::get, { foreground || waking }, ::closeLink, ::connect)

    @Volatile
    private var knownDeviceId = ""
    @Volatile
    private var knownGatewayUrl = ""

    /** The identity last stored, readable without a suspend call. */
    val deviceId: String get() = knownDeviceId
    val gatewayUrl: String get() = knownGatewayUrl

    init {
        scope.launch {
            // The first emission is whatever disk held at launch; onForeground
            // opens that one. A later change means a sign-in or sign-up stored an
            // identity while the app was running, so open it now instead of
            // waiting for the next launch. Reacting to the stored value, rather
            // than to the sign-in call, cannot lose a race with the write.
            settings.settings.collect { current ->
                var initialConnect = false
                var replace = false
                synchronized(identityLock) {
                    knownDeviceId = current.backendDeviceId
                    knownGatewayUrl = current.backendUrl
                    if (!primed) {
                        primed = true
                        observedDeviceId = current.backendDeviceId
                        appliedDeviceId = current.backendDeviceId
                        // A sign-in can store the identity before this collector
                        // starts. That value is then the first emission, not a
                        // change, so open it here; connect is idempotent and the
                        // onForeground call may already have run.
                        initialConnect = current.backendDeviceId.isNotBlank() && foreground
                    } else if (current.backendDeviceId != observedDeviceId) {
                        val next = current.backendDeviceId
                        observedDeviceId = next
                        if (next.isBlank()) {
                            appliedDeviceId = ""
                            reopenAfterRun = false
                        } else if (next != appliedDeviceId) {
                            appliedDeviceId = next
                            replace = true
                        }
                    }
                }
                if (initialConnect) {
                    connect()
                }
                if (replace) {
                    replaceIdentity()
                }
            }
        }
    }

    /** Claims a pairing session and stores it; a refusal leaves the old identity. */
    suspend fun pair(link: PairingLink): Result<Unit> = try {
        val credentials = identity.claim(link, deviceName, pushTokenSource.current())
        knownDeviceId = credentials.deviceId
        knownGatewayUrl = credentials.gatewayUrl
        disconnect()
        if (foreground) {
            connect()
        }
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    /**
     * A sign-in stored a new identity: drop any old socket and open the new
     * one when the app is visible. The observer and this hook share
     * [appliedDeviceId], so whichever runs first swaps the socket once.
     */
    internal suspend fun onSignedIn() {
        val current = settings.settings.first()
        var replace = false
        synchronized(identityLock) {
            knownDeviceId = current.backendDeviceId
            knownGatewayUrl = current.backendUrl
            primed = true
            observedDeviceId = current.backendDeviceId
            if (current.backendDeviceId.isBlank()) {
                appliedDeviceId = ""
                reopenAfterRun = false
            } else if (current.backendDeviceId != appliedDeviceId) {
                appliedDeviceId = current.backendDeviceId
                replace = true
            }
        }
        if (replace) {
            replaceIdentity()
        }
    }

    /** Rotate the stored access token through the session's serialized refresh path. */
    internal suspend fun refreshAccessToken(): TokenRefresh = try {
        val refreshed = identity.refresh()
        if (refreshed != null) TokenRefresh.Refreshed(refreshed.accessToken) else TokenRefresh.Refused
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: BackendPairingFailure.Unavailable) {
        TokenRefresh.Offline
    } catch (_: Exception) {
        TokenRefresh.Offline
    }

    private suspend fun replaceIdentity() {
        if (runs.get() > 0) {
            waking = false
            window.cancel()
            disconnectPending = true
            reopenAfterRun = foreground
            return
        }
        disconnect()
        if (foreground) {
            connect()
        }
    }

    /** The activity is visible: keep presence open until [onBackground]. */
    fun onForeground() {
        foreground = true
        waking = false
        window.cancel()
        // Process death drops the in-memory token, so a cold start asks FCM
        // again while the link opens.
        scope.launch { loadPushToken() }
        scope.launch { connect() }
    }

    /**
     * Asks FCM for the registration token when none is held, so the next hello
     * carries it. A fresh install has no token until someone asks; a live link
     * says hello again once it lands, and otherwise the next connect reads it.
     */
    suspend fun loadPushToken() {
        if (pushTokenSource.current() != null || !pushTokenFetch()) {
            return
        }
        if (link?.state?.value is BackendState.Live) {
            reconnect()
        }
    }

    /** The activity left: close after 30 s unless a run is still in flight. */
    fun onBackground() {
        foreground = false
        if (runs.get() > 0) {
            return
        }
        if (waking) {
            armIdleStop()
        } else {
            scheduleStop()
        }
    }

    /** Forget the socket; the stored identity and tokens stay for the next run. */
    suspend fun disconnect() {
        waking = false
        reopenAfterRun = false
        window.cancel()
        // A run in flight owns the socket and its claim. Closing here would
        // strand the claim and lose the terminal frame, so wait for taskFinished.
        if (runs.get() > 0) {
            disconnectPending = true
            return
        }
        gate.withLock { closeLink() }
    }

    /** A new push token arrived: refresh the hello when a socket is safe. */
    fun reconnect() = refresh.request()

    /**
     * Opens the link for a wake and arms the idle stop. The caller's scope may be
     * short lived: the link lives on the session's scope so a run outlasts it.
     */
    fun wake(scope: CoroutineScope) {
        window.cancel()
        if (!foreground) {
            waking = true
            scope.launch { connect(woken = true) }
            val live = link?.state?.value as? BackendState.Live
            if (live != null && live.queued == 0) {
                armIdleStop()
            }
        }
    }

    /** A run began: the wake window must not close under it. */
    fun taskStarted() {
        runs.incrementAndGet()
        window.cancel()
        _task.value = _task.value.copy(state = "running")
    }

    /** A run ended: re-arm whichever stop the current life cycle asks for. */
    fun taskFinished() {
        val active = runs.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        _task.value = _task.value.copy(state = "finished")
        if (active == 0 && disconnectPending) {
            disconnectPending = false
            val reopen = reopenAfterRun
            reopenAfterRun = false
            scope.launch {
                disconnect()
                if (reopen && foreground) {
                    connect()
                }
            }
            return
        }
        // A token from the run is applied now only when visible; otherwise the
        // next connect carries it.
        if (refresh.onRunFinished(foreground) || active > 0 || foreground) {
            return
        }
        if (waking) {
            armIdleStop()
        } else {
            scheduleStop()
        }
    }

    /**
     * Opens the link when the life cycle asks for it. [woken] marks a wake: the
     * identity observer's [disconnect] may land between `wake` and this call
     * (a sign-in stores the identity on the same scope) and clear `waking`, so
     * the wake re-asserts its intent here instead of being dropped.
     */
    private suspend fun connect(woken: Boolean = false) = gate.withLock {
        if (woken) {
            waking = true
        }
        if (!foreground && !waking) {
            return@withLock
        }
        if (link != null) {
            return@withLock
        }
        val credentials = identity.stored() ?: run {
            _state.value = BackendState.Failed("the phone is not paired", needsPairing = true)
            return@withLock
        }
        val created = linkFactory(
            credentials,
            deviceName,
            appVersion,
            { pushTokenSource.current() },
        ) {
            identity.refresh()
        }
        created.onTask = { envelope ->
            _task.value = BackendTaskState(
                taskId = envelope.task.orEmpty(),
                goal = envelope.body["goal"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                state = "running",
            )
            onTask?.invoke(envelope)
        }
        created.onApproval = { envelope -> onApproval?.invoke(envelope) }
        // A task reply addressed here is a composer's answer, never a goal.
        created.onReply = { envelope -> onReply?.invoke(envelope) }
        // A top-level `error` is a refusal; the link routes it with board frames,
        // so the session narrows it before a composer sees it.
        created.onBoard = { envelope ->
            if (envelope.type == "error") {
                onError?.invoke(envelope)
            }
        }
        // A sync notification is a seq only. The link delivers it off the reader,
        // so a slow pull cannot stall the socket.
        created.onSyncChanged = { seq -> onSyncChanged?.invoke(seq) }
        created.onDiagnostic = { envelope ->
            // A diagnostic is plaintext and never goal-bearing; always ack it on
            // the link it arrived on, even when the handler throws, and never let
            // a failed ack tear the link down. Nothing here logs the body.
            try {
                onDiagnostic?.invoke(envelope)
            } finally {
                try {
                    created.ack(envelope)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A closed socket must not kill the link; the ack is best-effort.
                }
            }
        }
        link = created
        refresh.onConnected()
        stateJob = scope.launch {
            created.state.collect { next ->
                publish(next)
                if (next is BackendState.Live) {
                    runCatching { onDevicesChanged?.invoke() }
                }
            }
        }
        created.start(scope)
        publish(created.state.value)
    }

    private fun publish(next: BackendState) {
        _state.value = next
        if (!waking || foreground || runs.get() > 0) {
            return
        }
        // Queued is the only signal; Live does not re-emit, so hold until taskFinished().
        if (next is BackendState.Live && next.queued == 0) {
            armIdleStop()
        }
    }

    private fun armIdleStop() {
        window.arm(wakeIdleMs) { waking && !foreground && runs.get() == 0 }
    }

    private fun scheduleStop() {
        window.arm(backgroundGraceMs) { !foreground && runs.get() == 0 }
    }

    /** Caller holds [gate]. */
    private suspend fun closeLink() {
        val current = link
        link = null
        stateJob?.cancel()
        stateJob = null
        current?.stop()
        _state.value = BackendState.Disconnected
    }

    private companion object {
        const val BACKGROUND_GRACE_MS = 30_000L
        const val WAKE_IDLE_MS = 45_000L
    }
}
