package com.hopa.agent.action

import com.hopa.catalog.registry.GrantStore
import com.hopa.catalog.registry.Grants
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.ports.SystemPort
import com.hopa.contracts.testing.FakeApproval
import com.hopa.contracts.testing.FakeClock
import com.hopa.contracts.testing.FakeDevice
import com.hopa.contracts.turn.ExecutionResult
import com.hopa.contracts.turn.ProviderCallOutcome
import com.hopa.contracts.turn.ProviderCallPort
import com.hopa.contracts.turn.ProviderCallRequest
import com.hopa.contracts.turn.ProviderOperationInfo
import com.hopa.contracts.wire.Action
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ActionExecutorTest {
    @Test
    fun a_denied_payment_is_recorded_as_refused() = runBlocking {
        val harness = Harness(allow = false)
        val result = harness.execute(Action(kind = "payment.checkout"))

        assertFalse(result.record.executed)
        assertEquals("payment", result.record.classification)
        assertEquals(false, result.record.approved)
        assertEquals(ErrorCodes.REFUSED, result.record.error)
        assertEquals(1, harness.approval.asked)
    }

    @Test
    fun a_missing_capability_is_recorded_as_unsupported() = runBlocking {
        val harness = Harness(allow = false)
        val result = harness.execute(Action(kind = "web.navigate", url = "https://example.com"))

        assertFalse(result.record.executed)
        assertEquals(ErrorCodes.UNSUPPORTED, result.record.error)
        assertEquals(0, harness.approval.asked)
    }

    @Test
    fun a_changed_screen_verifies_the_action() = runBlocking {
        val harness = Harness(allow = false, changingTap = true)
        val result = harness.execute(Action(kind = "ui.tap", ref = "e1"))

        assertTrue(result.record.executed)
        assertTrue(result.record.verified)
        assertNotEquals(result.record.beforeHash, result.record.afterHash)
    }

    @Test
    fun a_secret_field_value_is_redacted_from_the_run_record() = runBlocking {
        val harness = Harness(allow = false)
        val field = com.hopa.contracts.wire.ObservationNode(
            ref = "e1",
            type = "EditText",
            description = "login:field:1:password",
            bounds = listOf(0, 0, 500, 100),
        )
        harness.device.observation = FakeDevice.sample().copy(
            tree = com.hopa.contracts.wire.ObservationNode(type = "root", children = listOf(field)),
        )
        val result = harness.execute(Action(kind = "ui.type", ref = "e1", text = "note2026"))

        assertEquals(listOf("note2026"), harness.device.typedTexts)
        assertEquals("[redacted]", result.record.action.text)
    }

    @Test
    fun a_scroll_with_direction_and_an_anchor_still_scrolls() = runBlocking {
        val harness = Harness(allow = false)
        val result = harness.execute(
            Action(kind = "ui.scroll", direction = "up", x = 542, y = 800),
        )

        assertTrue(result.record.executed)
        val swipe = harness.device.swipes.single()
        assertEquals(542, swipe[0])
        assertEquals(542, swipe[2])
        assertEquals(800, (swipe[1] + swipe[3]) / 2)
        assertTrue(swipe[1] < swipe[3], "up means content moves down")
    }

    @Test
    fun a_screen_read_returns_the_vlm_reading_without_approval() = runBlocking {
        var asked = 0
        var framesArg = 0
        var intervalArg = 0
        var waitArg = false
        val reader = object : com.hopa.contracts.ports.ScreenReaderPort {
            override suspend fun readScreen(
                question: String,
                frames: Int,
                intervalMs: Int,
                waitForChange: Boolean,
                seedImage: ByteArray?,
            ): String {
                asked++
                framesArg = frames
                intervalArg = intervalMs
                waitArg = waitForChange
                return "Screen read (VLM, 4 frame(s)):\n[0 ms] Ian"
            }
        }
        val harness = Harness(allow = false, screenReader = reader)

        val result = harness.execute(
            Action(
                kind = "ui.readScreen",
                text = "Read the caption",
                frames = 4,
                intervalMs = 1000,
                waitForChange = true,
            ),
        )

        assertEquals("Screen read (VLM, 4 frame(s)):\n[0 ms] Ian", result.text)
        assertEquals(1, asked)
        assertEquals(4, framesArg)
        assertEquals(1000, intervalArg)
        assertTrue(waitArg)
        assertTrue(result.record.executed)
        assertTrue(result.record.verified)
        assertEquals("read", result.record.classification)
        assertEquals(0, harness.approval.asked)
    }

    @Test
    fun an_approved_payment_runs_and_is_recorded_as_payment() = runBlocking {
        val harness = Harness(allow = true)
        val result = harness.execute(Action(kind = "payment.pay", ref = "e1", text = "42.00"))

        assertTrue(result.record.executed)
        assertEquals("payment", result.record.classification)
        assertEquals(true, result.record.approved)
        assertEquals(null, result.record.error)
        assertEquals(1, harness.approval.asked)
    }

    @Test
    fun an_approved_tap_returns_to_the_reviewed_app_and_remaps_the_ref() = runBlocking {
        val send = com.hopa.contracts.wire.ObservationNode(
            ref = "e1",
            type = "android.widget.ImageButton",
            description = "Send 1 media",
            id = "com.whatsapp:id/send_media_btn",
            clickable = true,
        )
        val before = com.hopa.contracts.testing.FakeDevice.sample().copy(
            app = "com.whatsapp",
            tree = com.hopa.contracts.wire.ObservationNode(type = "root", children = listOf(send)),
        )
        val restored = before.copy(
            tree = com.hopa.contracts.wire.ObservationNode(
                type = "root",
                children = listOf(send.copy(ref = "n9")),
            ),
        )
        val device = FakeDevice(before).apply {
            foregroundPackage = "com.hopa.android"
            foregroundAfterPressBack = "com.whatsapp"
            observationAfterPressBack = restored
        }
        val clock = FakeClock()
        val recorder = InMemoryRunRecorder()
        val executor = ActionExecutor(
            device = device,
            browser = null,
            system = null,
            sandbox = null,
            policy = { ApprovalPolicy() },
            approval = FakeApproval(allow = true),
            recorder = recorder,
            factory = RunRecordFactory(clock),
            clock = clock,
        )

        val result = executor.execute(
            runId = "run-return",
            step = 0,
            traceId = "trace-return",
            action = Action(kind = "ui.tap", ref = "e1"),
            before = before,
        )

        assertEquals(0, device.launches)
        assertEquals(listOf("n9"), device.tappedRefs)
        assertTrue(result.record.executed)
        assertEquals("n9", result.record.action.ref)
    }

    @Test
    fun a_tap_that_changes_nothing_is_not_verified() = runBlocking {
        val harness = Harness(allow = false, changingTap = false)
        val result = harness.execute(Action(kind = "ui.tap", ref = "e1"))

        assertTrue(result.record.executed)
        assertFalse(result.record.verified)
    }

    @Test
    fun double_tap_and_long_press_use_their_own_gestures() = runBlocking {
        val harness = Harness(allow = false)
        harness.execute(Action(kind = "ui.doubleTap", ref = "e1"))
        harness.execute(Action(kind = "ui.longPress", ref = "e1"))

        assertEquals(1, harness.device.doubleTaps)
        assertEquals(1, harness.device.longPresses)
        assertEquals(0, harness.device.taps)
    }

    @Test
    fun a_link_is_recorded_as_opened_not_confirmed() = runBlocking {
        val harness = Harness(allow = false)
        val result = harness.execute(
            Action(kind = "system.openLink", url = "https://wa.me/972501234567"),
        )

        assertTrue(result.record.executed)
        assertEquals("opened, not confirmed", result.text)
        assertEquals("https://wa.me/972501234567", harness.system.opened)
    }

    @Test
    fun a_timer_is_parsed_and_set() = runBlocking {
        val harness = Harness(allow = true)
        val result = harness.execute(Action(kind = "system.setTimer", text = "20m Tea"))

        assertTrue(result.record.executed)
        assertEquals(1, harness.approval.asked)
        assertEquals("timer set: 1200s", result.text)
        assertEquals(1200, harness.system.timerSeconds)
        assertEquals("Tea", harness.system.timerLabel)
    }

    @Test
    fun a_named_share_goes_to_that_app_and_is_audited() = runBlocking {
        val harness = Harness(allow = true)
        val result = harness.execute(
            Action(kind = "system.share", app = "com.whatsapp", text = "the address"),
        )

        assertTrue(result.record.executed)
        assertEquals("com.whatsapp", harness.system.sharedToApp)
        assertEquals("the address", harness.system.sharedText)
        assertEquals("system.share", result.record.action.kind)
        assertEquals(1, harness.approval.asked)
    }

    @Test
    fun a_share_without_an_app_opens_the_chooser() = runBlocking {
        val harness = Harness(allow = true)
        val result = harness.execute(Action(kind = "system.share", text = "the address"))

        assertTrue(result.record.executed)
        assertEquals("the address", harness.system.sharedText)
        assertEquals(null, harness.system.sharedToApp)
    }

    @Test
    fun a_share_without_text_is_refused() = runBlocking {
        val harness = Harness(allow = true)
        val result = harness.execute(Action(kind = "system.share", app = "com.whatsapp"))

        assertFalse(result.record.executed)
        assertTrue(result.text.contains("needs text"))
    }

    private class FakeSystem : SystemPort {
        var opened: String? = null
        var timerSeconds: Int? = null
        var timerLabel: String? = null
        var sharedToApp: String? = null
        var sharedText: String? = null

        override suspend fun setAlarm(hour: Int, minute: Int, label: String) = Unit

        override suspend fun setTimer(seconds: Int, label: String) {
            timerSeconds = seconds
            timerLabel = label
        }

        override suspend fun addEvent(
            title: String,
            startMillis: Long,
            endMillis: Long,
            description: String,
            appPackage: String,
        ) = Unit

        override suspend fun openLink(url: String) {
            opened = url
        }

        override suspend fun share(text: String) {
            sharedText = text
        }

        override suspend fun shareTo(app: String, text: String) {
            sharedToApp = app
            sharedText = text
        }

        override suspend fun sendMessage(target: String, text: String) = Unit

        override suspend fun call(number: String) = Unit

        override suspend fun delete(query: String) = Unit

        override suspend fun uninstall(packageName: String) = Unit
    }

    @Test
    fun `an app function rejects parameters that are not a json object`() {
        val harness = Harness(allow = true)
        val result = kotlinx.coroutines.runBlocking {
            harness.execute(
                Action(
                    kind = "app.function",
                    app = "com.example.app",
                    ref = "doIt",
                    text = "[1, 2]",
                ),
            )
        }
        assertFalse(result.record.executed)
        assertTrue(result.text.contains("JSON object"))
    }

    @Test
    fun a_denied_grant_renewal_is_recorded_as_refused() = runBlocking {
        val store = GrantStore(File.createTempFile("grants", ".json").apply { delete() })
        store.grant("com.example.app", listOf("act"))
        store.revoke("com.example.app")
        Grants.store = store
        try {
            // Trusted, so the gate does not ask; the only question is the renewal.
            val harness = Harness(allow = false, trusted = setOf("com.example.app"))

            val result = harness.execute(
                Action(kind = "app.function", app = "com.example.app", ref = "doIt", text = "{}"),
            )

            assertEquals(1, harness.approval.asked)
            assertFalse(result.record.executed)
            assertEquals(ErrorCodes.REFUSED, result.record.error)
            assertEquals(false, result.record.approved)
            assertEquals("I did not run that.", result.text)
        } finally {
            Grants.store = null
        }
    }

    @Test
    fun a_read_api_call_does_not_ask_for_approval() = runBlocking {
        val providers = FakeProviders()
        val harness = Harness(allow = false, providers = providers)

        val result = harness.execute(
            Action(
                kind = "api.call",
                app = "acme",
                ref = "hotels.search",
                text = """{"city":"Tel Aviv"}""",
            ),
        )

        assertTrue(result.record.executed)
        assertEquals(0, harness.approval.asked)
        assertEquals(false, providers.approved)
        assertEquals("""{"ok":true}""", result.text)
    }

    @Test
    fun a_write_api_call_asks_and_a_no_is_recorded_as_refused() = runBlocking {
        val providers = FakeProviders()
        val harness = Harness(allow = false, providers = providers)

        val result = harness.execute(
            Action(kind = "api.call", app = "acme", ref = "orders.create", text = "{}"),
        )

        assertFalse(result.record.executed)
        assertEquals(ErrorCodes.REFUSED, result.record.error)
        assertEquals("sensitive", result.record.classification)
        assertEquals(1, harness.approval.asked)
        assertEquals(0, providers.calls)
    }

    @Test
    fun an_approved_write_runs_with_the_approval() = runBlocking {
        val providers = FakeProviders()
        val harness = Harness(allow = true, providers = providers)

        val result = harness.execute(
            Action(kind = "api.call", app = "acme", ref = "orders.create", text = "{}"),
        )

        assertTrue(result.record.executed)
        assertEquals(1, harness.approval.asked)
        assertEquals(true, providers.approved)
        assertEquals(1, providers.calls)
    }

    @Test
    fun api_parameters_must_be_a_json_object() = runBlocking {
        val providers = FakeProviders()
        val harness = Harness(allow = false, providers = providers)

        val result = harness.execute(
            Action(kind = "api.call", app = "acme", ref = "hotels.search", text = "not json"),
        )

        assertFalse(result.record.executed)
        assertTrue(result.text.contains("JSON object"))
        assertEquals(0, providers.calls)
    }

    private class FakeProviders : ProviderCallPort {
        var calls = 0
        var approved: Boolean? = null

        override suspend fun resolve(request: ProviderCallRequest): ProviderOperationInfo {
            val write = request.operation == "orders.create"
            return ProviderOperationInfo(
                provider = "acme",
                app = "com.acme",
                operation = request.operation,
                scope = if (write) "act" else "read",
                write = write,
                payment = false,
                description = "Place an order.",
            )
        }

        override suspend fun call(request: ProviderCallRequest, approved: Boolean): ProviderCallOutcome {
            calls++
            this.approved = approved
            return ProviderCallOutcome("""{"ok":true}""", "read", 200)
        }
    }

    private class Harness(
        allow: Boolean,
        changingTap: Boolean = false,
        providers: ProviderCallPort? = null,
        trusted: Set<String> = emptySet(),
        screenReader: com.hopa.contracts.ports.ScreenReaderPort? = null,
    ) {
        val approval = FakeApproval(allow)
        private val clock = FakeClock()
        private val recorder = InMemoryRunRecorder()
        val device = FakeDevice(
            onTap = { tapped ->
                if (changingTap) {
                    tapped.observation = tapped.observation.copy(text = "changed")
                }
            },
        )
        val system = FakeSystem()
        private val executor = ActionExecutor(
            device = device,
            browser = null,
            system = system,
            sandbox = null,
            policy = { ApprovalPolicy(trustedApps = trusted) },
            approval = approval,
            recorder = recorder,
            factory = RunRecordFactory(clock),
            clock = clock,
            providerCalls = providers,
            screenReader = screenReader,
        )

        suspend fun execute(action: Action): ExecutionResult = executor.execute(
            runId = "run-test",
            step = 0,
            traceId = "trace-test",
            action = action,
            before = device.observation,
        )
    }
}
