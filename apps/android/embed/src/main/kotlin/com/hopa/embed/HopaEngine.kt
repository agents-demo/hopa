package com.hopa.embed

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.hopa.approval.UiApprovalGateway
import com.hopa.embed.link.BackendLinkPorts
import com.hopa.embed.link.EmbeddedBackendLink
import com.hopa.embed.overlay.FloatingChatStore
import com.hopa.embed.overlay.FloatingEntry
import com.hopa.runtime.RunGate
import java.io.File

/**
 * The embeddable HOPA facade (contract `hopa-engine-facade.md`).
 *
 * One engine per process. Every action still goes through ActionExecutor via
 * the shared [EngineContainer]; this class exposes no action method.
 */
class HopaEngine private constructor(
    private val host: EmbeddedTurnHost,
    private val statusSource: EngineStatusSource,
    private val serviceStarter: () -> Unit,
    private val floating: FloatingEntry?,
    private val backendLinkProvider: (() -> EmbeddedBackendLink)? = null,
    private val backendAuthProvider: () -> BackendAuth = { UnavailableBackendAuth() },
    private val backendDevicesProvider: () -> BackendDevices = { UnavailableBackendDevices() },
) {
    /** The floating entry facade (v1 contract); one per process. */
    fun floatingEntry(): FloatingEntry =
        floating ?: error("floating entry is only available on the Android engine")

    /**
     * The embedded backend link host (003 FR-013): session, received tasks,
     * approvals and sends, sharing this engine's RunGate and executor. This is
     * the seam behind T208's sign-in facade and HOPA's app wiring.
     */
    fun backendLink(): EmbeddedBackendLink =
        backendLinkProvider?.invoke()
            ?: error("backend link is only available on the Android engine")

    /** Stores the backend origin and its assertion issuer for the next sign-in. */
    fun configureBackend(config: BackendConfig) {
        backendAuthProvider().configure(config)
    }

    /** The latest sign-in status; synchronous and free of tokens and keys. */
    fun backendStatus(): BackendStatus = backendAuthProvider().status()

    /**
     * Signs in through DigitalMate. The callback runs on the backend auth
     * dispatcher (not necessarily Android's main thread) and receives the final
     * status and, while signed in without the key, the later
     * `SIGNED_IN(keyHeld = true)` transition once another device's wrap arrives;
     * waiting polls may also emit `OFFLINE` while they keep running.
     */
    fun signInWithDigitalMate(callback: (BackendStatus) -> Unit) {
        backendAuthProvider().signIn(callback)
    }

    /** Cancels sign-in/polling and forgets the backend identity, tokens and keys. */
    fun signOut() {
        backendAuthProvider().signOut()
    }

    /**
     * Lists the signed-in account's live devices. `hasKey` comes from this
     * phone's wrapped-device record, `reachable` from the gateway's live
     * presence. The callback runs on the backend dispatcher (not necessarily
     * Android's main thread) and receives an empty list when signed out or the
     * list cannot be read.
     */
    fun devices(callback: (List<DeviceView>) -> Unit) {
        backendDevicesProvider().devices(callback)
    }

    /**
     * Wraps the personal key to [deviceId] and records it (contract rule 2).
     * Call only after the person tapped Allow on a screen naming the device.
     */
    fun allowDevice(deviceId: String) {
        backendDevicesProvider().allow(deviceId)
    }

    /** Revokes [deviceId] on the backend and forgets its local wrap record. */
    fun denyDevice(deviceId: String) {
        backendDevicesProvider().deny(deviceId)
    }

    /**
     * Installs the backend event listener; null removes it. Setting a listener
     * runs a waiting-device check, and a device already announced in this app
     * run is not announced again.
     */
    fun setBackendListener(listener: BackendListener?) {
        backendDevicesProvider().setListener(listener)
    }

    /** Synchronous and network-free; hiddenScreen answers a health ping only. */
    fun status(): EngineStatus = EngineStatus(
        model = statusSource.model(),
        screenAccess = statusSource.screenAccess(),
        hiddenScreen = statusSource.hiddenScreen(),
        busy = host.isBusy,
    )

    /** Starts a turn or queues it behind the current one; errors arrive as onDone. */
    fun startTurn(turnId: String, goal: String, listener: TurnListener) {
        host.startTurn(turnId, goal, listener)
        if (host.isBusy) {
            runCatching { serviceStarter() }
        }
    }

    /** Stops before the next step. Idempotent; an unknown id is ignored. */
    fun stop(turnId: String) {
        host.stop(turnId)
    }

    /**
     * Answers an open approval; an unknown or expired id is ignored. `remember`
     * is ignored when the view's `allowRemember` is false (always for payment)
     * and has no persisted trusted-app effect in feature 002.
     */
    fun answerApproval(requestId: String, allow: Boolean, remember: Boolean = false) {
        host.answerApproval(requestId, allow, remember)
    }

    /** Re-sends this turn's events so far, then keeps the listener attached. */
    fun replay(turnId: String, listener: TurnListener) {
        host.replay(turnId, listener)
    }

    /** Opens the native model settings screen; the key never returns here. */
    fun showModelSettings(activity: Activity) {
        runCatching {
            activity.startActivity(Intent(activity, ModelSettingsActivity::class.java))
        }
    }

    /** Opens Android's accessibility settings for the screen-access switch. */
    fun openScreenAccessSettings(activity: Activity) {
        runCatching {
            activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    companion object {
        @Volatile
        private var instance: HopaEngine? = null

        /**
         * One engine per process. Safe to call again: the same instance is
         * returned and the first call's [config] wins.
         */
        fun get(
            context: Context,
            config: EngineConfig = EngineConfig(),
            runGate: RunGate? = null,
            approval: UiApprovalGateway? = null,
            linkPorts: BackendLinkPorts = BackendLinkPorts(),
        ): HopaEngine {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: build(context.applicationContext ?: context, config, runGate, approval, linkPorts)
                    .also { instance = it }
            }
        }

        private fun build(
            context: Context,
            config: EngineConfig,
            runGate: RunGate?,
            approval: UiApprovalGateway?,
            linkPorts: BackendLinkPorts,
        ): HopaEngine {
            val runtime = AndroidEngineRuntime(
                context = context,
                config = config,
                runGate = runGate ?: RunGate(),
                approvalGateway = approval,
                linkPorts = linkPorts,
            )
            EmbeddedRunService.activeHost = runtime.host
            val store = FloatingChatStore(File(context.filesDir, "floating"))
            return HopaEngine(
                host = runtime.host,
                statusSource = runtime.statusSource,
                serviceStarter = { EmbeddedRunService.start(context) },
                floating = FloatingEntry(runtime, store),
                backendLinkProvider = { runtime.link },
                backendAuthProvider = { runtime.link.auth },
                backendDevicesProvider = { runtime.link.deviceApprovals },
            )
        }

        internal fun create(
            statusSource: EngineStatusSource,
            host: EmbeddedTurnHost,
            serviceStarter: () -> Unit = {},
            floating: FloatingEntry? = null,
            backendLinkProvider: (() -> EmbeddedBackendLink)? = null,
            backendAuth: BackendAuth? = null,
            backendDevices: BackendDevices? = null,
        ): HopaEngine {
            val auth = backendAuth ?: UnavailableBackendAuth()
            return HopaEngine(
                host,
                statusSource,
                serviceStarter,
                floating,
                backendLinkProvider,
                backendAuthProvider = { auth },
                backendDevicesProvider = {
                    backendDevices ?: backendLinkProvider?.invoke()?.deviceApprovals
                        ?: UnavailableBackendDevices()
                },
            )
        }
    }
}
