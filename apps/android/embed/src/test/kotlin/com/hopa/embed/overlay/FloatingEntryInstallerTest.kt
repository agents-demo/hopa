package com.hopa.embed.overlay

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.approval.ApprovalQuestion
import com.hopa.capabilities.accessibility.overlay.EntryState
import com.hopa.capabilities.accessibility.overlay.FloatingEntryBridge
import com.hopa.capabilities.accessibility.overlay.InputMode
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.runtime.RunGate
import com.hopa.runtime.RunSource
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class FloatingEntryInstallerTest {
    private lateinit var app: Application
    private lateinit var service: HopaAccessibilityService
    private var depsBuilds = 0

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("floating_entry", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("hopa_floating_entry", Context.MODE_PRIVATE).edit().clear().commit()
        service = Robolectric.buildService(HopaAccessibilityService::class.java).create().get()
    }

    private fun connectService() {
        val method = HopaAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
        method.isAccessible = true
        method.invoke(service)
    }

    @After
    fun tearDown() {
        runCatching { service.onUnbind(null) }
        FloatingEntryBridge.install(attach = {}, detach = {}, ownAppInFront = {})
    }

    private fun fakeOverlayDeps(): OverlayDeps {
        depsBuilds += 1
        return OverlayDeps(
            claimGate = { _, _ -> true },
            cancelGate = {},
            finishGate = {},
            isCancelled = { false },
            createConversation = { error("unused") },
            appendMessage = { _, _ -> },
            settings = { error("unused") },
            useGate = {},
            useDecisions = { _, _ -> },
            startRunService = {},
            stopRunService = {},
            setApprovalTimeout = {},
            request = { _, _, _, _, _, _, _, _, _, _, _ -> error("unused") },
            runTurn = { _, _ -> error("unused") },
            approvalQuestion = MutableStateFlow<ApprovalQuestion?>(null),
            resolveApproval = {},
            recordHistory = { _, _, _, _, _, _, _ -> },
            openChat = { false },
            speak = { false },
            onDeviceModelName = { "on-device" },
            device = { error("unused") },
            targetPackage = { "com.example" },
            appLabel = { "App" },
            homePackage = { "com.android.launcher3" },
            ownPackage = app.packageName,
        )
    }

    private fun fakeGuideDeps(): GuideDeps = GuideDeps(
        claimGate = { _, _ -> true },
        finishGate = {},
        isCancelled = { false },
        device = { error("unused") },
        targetPackage = { "com.example" },
        appLabel = { "App" },
        installedApps = { emptyList() },
        vision = { false },
        policy = { error("unused") as DecisionPolicy },
        appendRecord = {},
        createConversation = { error("unused") },
        appendMessage = { _, _ -> },
        trail = com.hopa.runlog.trail.DecisionTrail.NONE,
        recordHistory = { _, _, _, _, _, _, _ -> },
    )

    private fun installer(
        config: FloatingConfig = FloatingConfig(),
        hostInFront: () -> Boolean = { false },
        runGate: RunGate = RunGate(),
        foregroundPackage: () -> String = { "" },
        homePackage: () -> String = { "" },
    ) = FloatingEntryInstaller(
        context = app,
        deps = { fakeOverlayDeps() },
        guideDeps = { fakeGuideDeps() },
        runGate = runGate,
        config = config,
        hostInFront = hostInFront,
        foregroundPackage = foregroundPackage,
        homePackage = homePackage,
    )

    @Test
    fun `install before service connect attaches when the service connects`() {
        val installer = installer()

        installer.install()
        assertNull(installer.controller)
        assertFalse(installer.isAttached)

        connectService()
        assertTrue(installer.isAttached)
        assertNotNull(installer.controller)
        assertEquals(EntryState.Icon, installer.controller!!.state.value)
    }

    @Test
    fun `install after service connect attaches at once and is idempotent`() {
        connectService()
        val installer = installer()

        installer.install()
        installer.install()

        assertTrue(installer.isAttached)
        assertEquals(1, depsBuilds)
    }

    @Test
    fun `defaultEnabled false starts disabled and hidden`() {
        connectService()
        val installer = installer(config = FloatingConfig(defaultEnabled = false))

        installer.install()

        assertFalse(installer.isEnabled)
        val status = installer.status(MicState.NOT_ASKED)
        assertFalse(status.enabled)
        assertFalse(status.shown)
        assertEquals(EntryState.Hidden, installer.controller!!.state.value)
    }

    @Test
    fun `closing from the menu turns enabled off`() {
        connectService()
        val installer = installer(config = FloatingConfig(defaultEnabled = true))
        installer.install()
        assertTrue(installer.isEnabled)
        assertEquals(EntryState.Icon, installer.controller!!.state.value)

        installer.controller!!.onHideChosen()

        assertFalse(installer.isEnabled)
        assertFalse(
            app.getSharedPreferences("floating_entry", Context.MODE_PRIVATE)
                .getBoolean("enabled", true),
        )
        assertEquals(EntryState.Hidden, installer.controller!!.state.value)
    }

    @Test
    fun `turning enabled on clears the hidden flag and shows the icon`() {
        app.getSharedPreferences("hopa_floating_entry", Context.MODE_PRIVATE)
            .edit().putBoolean("hidden", true).commit()
        connectService()
        val installer = installer(config = FloatingConfig(defaultEnabled = false))
        installer.install()
        assertFalse(installer.isEnabled)
        assertEquals(EntryState.Hidden, installer.controller!!.state.value)

        installer.setEnabled(true)

        assertTrue(installer.isEnabled)
        assertFalse(installer.isHidden)
        assertEquals(EntryState.Icon, installer.controller!!.state.value)
    }

    @Test
    fun `summon talk works with the icon disabled and hides again on close`() {
        connectService()
        val installer = installer(config = FloatingConfig(defaultEnabled = false))
        installer.install()
        assertEquals(EntryState.Hidden, installer.controller!!.state.value)

        assertEquals(SummonResult.SHOWN, installer.summon(SummonMode.TALK))
        assertEquals(
            EntryState.Input(InputMode.ASK, voice = true),
            installer.controller!!.state.value,
        )

        installer.controller!!.onInputDismissed()
        assertEquals(EntryState.Hidden, installer.controller!!.state.value)
    }

    @Test
    fun `summon without the service returns no screen access`() {
        val installer = installer()

        assertEquals(SummonResult.NO_SCREEN_ACCESS, installer.summon(SummonMode.TALK))
    }

    @Test
    fun `summon over the host app returns host in front`() {
        connectService()
        val installer = installer(hostInFront = { true })
        installer.install()

        assertEquals(SummonResult.HOST_IN_FRONT, installer.summon(SummonMode.MENU))
    }

    @Test
    fun `busy gate keeps the icon visible over home`() {
        val gate = RunGate()
        assertTrue(gate.claim("write a message", RunSource.CHAT))
        connectService()
        val installer = installer(
            runGate = gate,
            foregroundPackage = { "com.android.launcher3" },
            homePackage = { "com.android.launcher3" },
        )

        installer.install()

        assertTrue(installer.isAttached)
        assertEquals(EntryState.Icon, installer.controller!!.state.value)
        assertFalse(installer.isIconSuppressed)
    }

    @Test
    fun `busy gate suppresses the icon over a driven app`() {
        val gate = RunGate()
        assertTrue(gate.claim("write a message", RunSource.CHAT))
        connectService()
        val installer = installer(
            runGate = gate,
            foregroundPackage = { "com.google.android.gm" },
            homePackage = { "com.android.launcher3" },
        )

        installer.install()

        assertTrue(installer.isAttached)
        assertTrue(installer.isIconSuppressed)
    }

    @Test
    fun `window change between home and another app reapplies suppression`() {
        val gate = RunGate()
        assertTrue(gate.claim("write a message", RunSource.CHAT))
        var foreground = "com.google.android.gm"
        connectService()
        val installer = installer(
            runGate = gate,
            foregroundPackage = { foreground },
            homePackage = { "com.android.launcher3" },
        )
        installer.install()
        assertTrue(installer.isIconSuppressed)

        foreground = "com.android.launcher3"
        FloatingEntryBridge.ownAppChanged(false)
        assertFalse(installer.isIconSuppressed)

        foreground = "com.google.android.gm"
        FloatingEntryBridge.ownAppChanged(false)
        assertTrue(installer.isIconSuppressed)
    }

    @Test
    fun `freeing the gate clears suppression over another app`() {
        val gate = RunGate()
        assertTrue(gate.claim("write a message", RunSource.CHAT))
        connectService()
        val installer = installer(
            runGate = gate,
            foregroundPackage = { "com.google.android.gm" },
            homePackage = { "com.android.launcher3" },
        )
        installer.install()
        assertTrue(installer.isIconSuppressed)

        gate.finish()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertFalse(installer.isIconSuppressed)
    }

    @Test
    fun `working turn without a claim suppresses the icon over a driven app`() {
        val gate = RunGate()
        gate.beginTurn()
        connectService()
        val installer = installer(
            runGate = gate,
            foregroundPackage = { "com.google.android.gm" },
            homePackage = { "com.android.launcher3" },
        )

        installer.install()

        assertTrue(installer.isIconSuppressed)

        gate.endTurn()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertFalse(installer.isIconSuppressed)
    }

    @Test
    fun `blank foreground stays visible while busy`() {
        val gate = RunGate()
        assertTrue(gate.claim("write a message", RunSource.CHAT))
        connectService()
        val installer = installer(
            runGate = gate,
            foregroundPackage = { "" },
            homePackage = { "com.android.launcher3" },
        )

        installer.install()

        assertTrue(installer.isAttached)
        assertFalse(installer.isIconSuppressed)
    }
}
