package com.hopa.app

import android.Manifest
import dagger.hilt.android.AndroidEntryPoint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.hopa.app.di.AppContainer
import com.hopa.app.service.ScreenCaptureRequester
import com.hopa.app.service.ScreenCaptureService
import com.hopa.bridge.session.BridgeClient
import com.hopa.catalog.routing.LinkCallback
import kotlinx.coroutines.launch
import com.hopa.embed.link.session.BackendLaunchName
import com.hopa.app.navigation.LaunchPairing
import com.hopa.app.service.AppVisibility

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    /** When this Activity last resumed, so a first-layout frame is not "blank". */
    private var resumedAt = 0L

    // Screen-capture consent (Android 10 screenshots). Only an Activity can ask;
    // on OK the token goes to the foreground service that holds the projection.
    private val screenCapture = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            ScreenCaptureService.start(this, result.resultCode, data)
        }
    }

    override fun onStart() {
        super.onStart()
        com.hopa.app.service.AppVisibility.foreground = true
        val container = (application as HopaApplication).container
        container.backend.onForeground()
        // Catch up on whatever a peer wrote while the app was away; a pass is
        // cheap and a no-op when signed out.
        container.requestSync()
        // Quietly, in the background: a newer catalog, if the backend has one.
        lifecycleScope.launch { container.knowledgeUpdater.refresh() }
        ScreenCaptureRequester.launch = {
            val manager = getSystemService(MediaProjectionManager::class.java)
            runCatching { screenCapture.launch(manager.createScreenCaptureIntent()) }
        }
    }

    override fun onResume() {
        super.onResume()
        resumedAt = android.os.SystemClock.uptimeMillis()
    }

    /**
     * A window/inset bug can collapse the Compose root to zero height while the
     * Activity stays resumed, which shows a blank screen until a force-stop.
     * Watch each frame; a root that stays shorter than half the window for more
     * than a moment is rebuilt once (the cooldown stops a loop).
     */
    private fun watchForBlankWindow() {
        window.decorView.viewTreeObserver.addOnPreDrawListener(
            object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    val settled = android.os.SystemClock.uptimeMillis() - resumedAt > 1_500
                    if (!settled) {
                        return true
                    }
                    val windowHeight = window.decorView.height
                    val content = findViewById<android.view.ViewGroup>(android.R.id.content)
                    val child = content?.getChildAt(0)
                    val blank = windowHeight > 0 &&
                        (child == null || child.height < windowHeight / 2)
                    if (blank) {
                        val now = System.currentTimeMillis()
                        if (now - lastEmptyWindowHeal > HEAL_COOLDOWN_MS) {
                            lastEmptyWindowHeal = now
                            window.decorView.post { recreate() }
                        }
                    }
                    return true
                }
            },
        )
    }

    override fun onStop() {
        com.hopa.app.service.AppVisibility.foreground = false
        (application as HopaApplication).container.backend.onBackground()
        ScreenCaptureRequester.launch = null
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as HopaApplication).container
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 41)
        }
        // A launch pairing claims a one-shot session, so it runs only on a fresh
        // launch (not a rotation) and on the container's scope, which outlives
        // this Activity.
        applyLaunchConfig(intent, container, pairBackend = savedInstanceState == null)
        // A cold-start share must copy its file too; a rotation must not copy it
        // again, because the container already holds the pending attachment.
        if (savedInstanceState == null) {
            intakeFrom(intent, container)
        }
        callbackFrom(intent, container)
        oauthFrom(intent, container)
        voiceFrom(intent, container)
        spaceFrom(intent, container)
        val goal = if (isSpaceShare(intent)) "" else goalFrom(intent)
        setContent {
            HopaApp(container = container, initialGoal = goal)
        }
        watchForBlankWindow()
    }

    /**
     * `hopa://ask?text=...`, `ACTION_PROCESS_TEXT` and `ACTION_SEND` drop the
     * words into the composer; nothing is sent without a tap.
     */
    private fun goalFrom(intent: Intent?): String {
        if (intent == null) {
            return ""
        }
        if (intent.action == Intent.ACTION_PROCESS_TEXT) {
            return intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        }
        if (intent.action == Intent.ACTION_SEND) {
            return intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        }
        val data = intent.data ?: return ""
        return if (data.scheme == "hopa" && data.host == "ask") {
            data.getQueryParameter("text").orEmpty()
        } else {
            ""
        }
    }

    /** `hopa://voice` opens the chat with the microphone already listening. */
    private fun voiceFrom(intent: Intent?, container: AppContainer) {
        val data = intent?.data ?: return
        if (intent.action == Intent.ACTION_VIEW && data.scheme == "hopa" && data.host == "voice") {
            container.pendingVoice.value = true
        }
    }

    /** A shared file waits in the composer; its bytes are copied first. */    private fun intakeFrom(intent: Intent, container: AppContainer) {
        val uris = streamsFrom(intent) ?: return
        if (intent.type?.startsWith("text/") == true) {
            return
        }
        val first = uris.firstOrNull() ?: return
        lifecycleScope.launch {
            val previous = container.pendingAttachment.value
            val result = container.intake.accept(first, hint = intent.type)
            if (previous != null && previous.path != result.attachment?.path) {
                container.deleteAttachment(previous)
            }
            // One attachment per message, so say how many were left out
            // instead of dropping them silently.
            val extra = uris.size - 1
            container.pendingNotice.value = result.notice
                ?: if (extra > 0) "Attached the first of ${uris.size} files" else null
            container.pendingAttachment.value = result.attachment
        }
    }

    @Suppress("DEPRECATION")
    private fun streamsFrom(intent: Intent): List<Uri>? = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM))
        Intent.ACTION_SEND_MULTIPLE ->
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.filterNotNull().orEmpty()
        else -> null
    }

    @Suppress("DEPRECATION")
    private fun streamFrom(intent: Intent): Uri? = intent.getParcelableExtra(Intent.EXTRA_STREAM)

    /** True when the share came through the "HOPA Space" alias. */
    private fun isSpaceShare(intent: Intent?): Boolean =
        intent?.component?.className == SPACE_ALIAS

    /**
     * The second share target: the words become a Space prompt instead of a
     * chat draft, because the person picked "HOPA Space" on purpose.
     */
    private fun spaceFrom(intent: Intent?, container: AppContainer) {
        if (intent == null) return
        // Assistant's "open HOPA new space" is a plain VIEW deep link.
        if (intent.action == Intent.ACTION_VIEW && intent.data?.scheme == "hopa" && intent.data?.host == "space") {
            container.pendingSpacePrompt.value =
                intent.data?.getQueryParameter("prompt").orEmpty().trim()
            return
        }
        if (intent.action != Intent.ACTION_SEND || !isSpaceShare(intent)) {
            return
        }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().trim()
        if (text.isNotBlank()) {
            container.pendingSpacePrompt.value = text
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val container = (application as HopaApplication).container
        applyLaunchConfig(intent, container)
        if (streamsFrom(intent).isNullOrEmpty()) {
            val goal = if (isSpaceShare(intent)) "" else goalFrom(intent)
            if (goal.isNotBlank()) {
                container.pendingGoals.trySend(goal)
            }
        }
        voiceFrom(intent, container)
        spaceFrom(intent, container)
        intakeFrom(intent, container)
        callbackFrom(intent, container)
        oauthFrom(intent, container)
    }

    /** A callback is stored and shown; it never starts a turn by itself. */
    private fun callbackFrom(intent: Intent?, container: AppContainer) {
        val callback = LinkCallback.parse(intent?.dataString) ?: return
        container.linkCallbacks.record(callback)
        val detail = callback.text?.takeIf { it.isNotBlank() } ?: callback.status
        container.pendingNotice.value =
            "App result: $detail (request ${callback.requestId})."
    }

    /** `hopa://oauth?...` completes a pending account link; it never starts a turn. */
    private fun oauthFrom(intent: Intent?, container: AppContainer) {
        val data = intent?.data ?: return
        if (data.scheme != "hopa" || data.host != "oauth") {
            return
        }
        lifecycleScope.launch {
            val result = container.oauth.complete(data.toString())
            container.pendingNotice.value = when (result) {
                is com.hopa.app.link.oauth.OAuthResult.Linked ->
                    "Linked ${result.account.provider}."

                is com.hopa.app.link.oauth.OAuthResult.Failed -> result.message
            }
        }
    }

    /**
     * Automation hooks for E2E: `--es hopa.bridgeUrl ...` (plus an optional
     * token or pair code) configures the bridge without tapping the settings
     * form. `hopa.backendUrl` / `hopa.backendPair` pair the gateway the same
     * way. Nothing happens when the extras are absent.
     */
    private fun applyLaunchConfig(
        intent: Intent,
        container: AppContainer,
        pairBackend: Boolean = true,
    ) {
        // Automation extras are a debug/E2E door. A share, a link or another
        // app's VIEW intent must never rewrite the bridge or the account.
        if (!BuildConfig.DEBUG || intent.action != Intent.ACTION_MAIN) {
            return
        }
        // The gateway is handled before the bridge's early return: a device
        // test may pair the backend while leaving the PC bridge untouched.
        val backendName = intent.getStringExtra(EXTRA_BACKEND_NAME)
        if (!backendName.isNullOrBlank()) {
            com.hopa.embed.link.session.BackendLaunchName.value = backendName.trim()
        }
        if (pairBackend) {
            val backendUrl = intent.getStringExtra(EXTRA_BACKEND_URL)
            val backendPair = intent.getStringExtra(EXTRA_BACKEND_PAIR)
            if (!backendUrl.isNullOrBlank() || !backendPair.isNullOrBlank()) {
                // The claim runs off the Activity so a rotation cannot cancel a
                // POST the gateway has already accepted.
                container.appScope.launch {
                    LaunchPairing.apply(
                        backendUrl = backendUrl,
                        backendPair = backendPair,
                        notice = container.backendNotice,
                        storeUrl = { url ->
                            container.settings.update { it.copy(backendUrl = url) }
                        },
                        claim = { link -> container.backend.pair(link) },
                    )
                }
            }
        }
        val url = intent.getStringExtra(EXTRA_BRIDGE_URL)
        if (url.isNullOrBlank()) {
            return
        }
        lifecycleScope.launch {
            container.settings.update { it.copy(bridgeUrl = url.trim(), useBridge = true) }
            val token = intent.getStringExtra(EXTRA_BRIDGE_TOKEN)
            if (!token.isNullOrBlank()) {
                container.settings.setBridgeToken(token.trim())
            }
            val code = intent.getStringExtra(EXTRA_BRIDGE_PAIR)
            if (!code.isNullOrBlank()) {
                runCatching { BridgeClient(url, "").pair(code.trim()) }
                    .onSuccess { session ->
                        container.settings.setBridgeToken(session.token)
                        container.settings.setBridgeRefresh(session.refresh)
                    }
            }
        }
    }

    private companion object {
        const val EXTRA_BRIDGE_URL = "hopa.bridgeUrl"
        const val EXTRA_BRIDGE_TOKEN = "hopa.bridgeToken"
        const val EXTRA_BRIDGE_PAIR = "hopa.bridgePair"
        const val EXTRA_BACKEND_URL = "hopa.backendUrl"
        const val EXTRA_BACKEND_PAIR = "hopa.backendPair"
        const val EXTRA_BACKEND_NAME = "hopa.backendName"

        /** The alias the share sheet shows as "HOPA Space". */
        const val SPACE_ALIAS = "com.hopa.app.SpaceShareActivity"

        /** When the last blank-window rebuild happened, so a failure cannot loop. */
        var lastEmptyWindowHeal = 0L
        const val HEAL_COOLDOWN_MS = 10_000L
    }
}
