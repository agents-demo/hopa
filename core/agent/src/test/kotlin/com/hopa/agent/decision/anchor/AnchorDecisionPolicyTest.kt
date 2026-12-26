package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.AnchorEngine
import com.hopa.decision.anchor.AnchorGraph
import com.hopa.decision.anchor.AnchorRule
import com.hopa.decision.anchor.AnchorState
import com.hopa.decision.anchor.AnchorTransition
import com.hopa.decision.anchor.Condition
import com.hopa.decision.anchor.MissionParser
import com.hopa.decision.anchor.MissionSpec
import com.hopa.decision.anchor.ScreenMatcher
import com.hopa.decision.anchor.Selector
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * The anchors answer known Gmail screens themselves; anything they are not sure
 * of is NoPath, so the next rung (the model) takes that step.
 */
class AnchorDecisionPolicyTest {
    private companion object {
        const val EDIT = "android.widget.EditText"
        const val BUTTON = "android.widget.Button"
    }

    private val g = "com.google.android.gm:id/"
    private val gmail = "com.google.android.gm"
    private val app = AnchorCatalog.load(listOf("gmail")).single()
    private val send = "send an email to a@b.com with subject Lunch saying see you at 1"

    private fun screen(app: String, vararg nodes: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2340),
        app = app,
        tree = ObservationNode(ref = "e0", type = "root", children = nodes.toList()),
    )

    private fun inbox(vararg rows: ObservationNode) = screen(
        gmail,
        ObservationNode(ref = "d1", type = BUTTON, description = "Open navigation drawer", clickable = true),
        ObservationNode(ref = "e1", type = EDIT, id = g + "open_search", text = "Search in mail"),
        *rows,
        ObservationNode(ref = "e2", type = BUTTON, id = g + "compose_button", text = "Compose", clickable = true),
    )

    private fun draft(to: String, subject: String, body: String) = screen(
        gmail,
        ObservationNode(ref = "e3", type = BUTTON, id = g + "send", description = "Send", clickable = true),
        ObservationNode(ref = "e4", type = BUTTON, id = g + "peoplekit_chip", description = "Shira, $to"),
        ObservationNode(ref = "e5", type = EDIT, id = g + "subject", text = subject),
        ObservationNode(ref = "e6", type = EDIT, id = "editor", text = body),
    )

    private fun row(ref: String, from: String, subject: String, date: String) = ObservationNode(
        ref = ref,
        clickable = true,
        children = listOf(
            ObservationNode(id = g + "senders", text = from),
            ObservationNode(id = g + "subject", text = subject),
            ObservationNode(id = g + "date", text = date),
        ),
    )

    private fun results(query: String, vararg rows: ObservationNode) = screen(
        gmail,
        ObservationNode(ref = "e1", type = EDIT, id = g + "open_search", text = query, clickable = true),
        ObservationNode(text = "Search results showing"),
        ObservationNode(text = "From"),
        ObservationNode(text = "Date"),
        *rows,
        ObservationNode(ref = "e2", type = BUTTON, id = g + "compose_button", text = "Compose", clickable = true),
    )

    private fun policy(goal: String, approvals: AnchorApprovalStore? = null) =
        AnchorDecisionPolicy(goal, listOf(app), approvals = approvals)

    private fun AnchorDecisionPolicy.on(goal: String, observation: Observation?): Decision = runBlocking {
        decide(DecisionInput(context = TurnContext(goal = goal), observation = observation, step = 0)).decision
    }

    @Test
    fun `a send mission snapshots Sent before composing`() {
        val p = policy(send)
        // The first step of a send is the Sent snapshot: open the drawer on
        // the way to the Sent folder.
        val decision = p.on(send, inbox())
        assertTrue(decision is Decision.Act, "reason=${p.lastReason}")
        val act = decision as Decision.Act
        assertEquals("ui.tap", act.action.kind)
        assertEquals("d1", act.action.ref)
    }

    @Test
    fun `the snapshot drives to the Sent folder, back to the inbox and then opens mailto`() {
        val p = policy(send)
        // inbox -> drawer (s15) -> the Sent row (s16, the results screen
        // itself) -> read the rows -> back to the inbox -> mailto compose intent
        assertEquals("d1", (p.on(send, inbox()) as Decision.Act).action.ref)
        assertEquals("d1", (p.on(send, drawerScreen()) as Decision.Act).action.ref)
        // the folder list is already the results screen: look again, then read
        val sentFolder = folderScreen(row("r1", "me", "Old mail", "8:00"))
        assertEquals("ui.observe", (p.on(send, sentFolder) as Decision.Act).action.kind)
        assertEquals("ui.back", (p.on(send, sentFolder) as Decision.Act).action.kind)
        assertEquals("ui.back", (p.on(send, drawerScreen()) as Decision.Act).action.kind)
        val compose = p.on(send, inbox()) as Decision.Act
        assertEquals("system.openLink", compose.action.kind)
        assertEquals(
            "mailto:a%40b.com?subject=Lunch&body=see%20you%20at%201",
            compose.action.url,
        )
        // The mailto intent lands on the complete draft; the anchor taps Send
        // while the executor's approval card is the single question.
        val tap = p.on(send, draft("a@b.com", "Lunch", "see you at 1")) as Decision.Act
        assertEquals("ui.tap", tap.action.kind)
        assertEquals("e3", tap.action.ref)
        assertTrue(p.intentUsed)
    }

    @Test
    fun `a contact name falls back to the UI compose flow`() {
        // A contact name is not an RFC 6068 mailto recipient: no intent, the
        // anchor's UI steps open Compose instead.
        val goal = "send an email to Dana Cohen with subject Lunch saying see you at 1"
        val p = AnchorDecisionPolicy(goal, listOf(noProof))
        val decision = p.on(goal, inbox()) as Decision.Act
        assertEquals("ui.tap", decision.action.kind)
        assertEquals("e2", decision.action.ref)
    }

    private fun drawerScreen() = screen(
        gmail,
        ObservationNode(ref = "d1", id = g + "hub_drawer_label_title", text = "Sent", clickable = true),
        ObservationNode(id = g + "hub_drawer_label_container"),
    )

    private fun folderScreen(vararg rows: ObservationNode) = screen(
        gmail,
        ObservationNode(text = "Sent"),
        ObservationNode(id = g + "filtering_chip_group"),
        ObservationNode(id = g + "content_pane"),
        *rows,
        ObservationNode(ref = "e2", type = BUTTON, id = g + "compose_button", text = "Compose", clickable = true),
    )

    /** The shipped app without the Sent proof, so a test can reach the draft directly. */
    private val noProof = app.copy(verifySend = null)

    /** The app with its send marked approval-only (a delete stands in for it). */
    private fun approvalOnly(app: AnchorApp): AnchorApp {
        val states = app.graph.states.mapValues { (_, state) ->
            state.copy(
                transitions = state.transitions.map { tr ->
                    tr.copy(approval = tr.outward, outward = false)
                },
            )
        }
        return app.copy(graph = app.graph.copy(states = states), verifySend = null)
    }

    @Test
    fun `the finished draft taps Send without its own question`() {
        // The executor's card is the single question for the Send tap; the
        // anchor only taps once the draft's recipient matches the mission.
        val p = AnchorDecisionPolicy(send, listOf(noProof))
        val act = p.on(send, draft("a@b.com", "Lunch", "see you at 1")) as Decision.Act
        assertEquals("ui.tap", act.action.kind)
        assertEquals("e3", act.action.ref)
    }

    @Test
    fun `whatsapp send opens the wa me deep link and proves the sent bubble`() {
        val whatsapp = AnchorCatalog.load(listOf("whatsapp")).single()
        val goal = "Send a WhatsApp message to 14155550100 saying \"Running 10 minutes late\""
        val store = AnchorApprovalStore()
        val home = screen(
            "com.whatsapp",
            ObservationNode(id = "com.whatsapp:id/search_bar_inner_layout", clickable = true),
            ObservationNode(id = "com.whatsapp:id/fabText", text = "Send message", clickable = true),
            ObservationNode(id = "com.whatsapp:id/menuitem_overflow", clickable = true),
            ObservationNode(id = "com.whatsapp:id/navigation_bar_item_large_label_view", text = "Chats"),
        )
        val p = AnchorDecisionPolicy(goal, listOf(whatsapp), approvals = store)
        val link = p.on(goal, home) as Decision.Act
        assertEquals("system.openLink", link.action.kind)
        assertEquals("https://wa.me/14155550100?text=Running%2010%20minutes%20late", link.action.url)
        assertEquals("com.whatsapp", link.action.app)

        val draft = screen(
            "com.whatsapp",
            ObservationNode(id = "com.whatsapp:id/conversation_contact_name", text = "+1 (415) 555-0100"),
            ObservationNode(id = "com.whatsapp:id/entry", text = "Running 10 minutes late"),
            ObservationNode(
                ref = "send",
                id = "com.whatsapp:id/send",
                description = "Send",
                clickable = true,
            ),
        )
        // The Send tap is emitted for the executor's approval card.
        val tap = p.on(goal, draft) as Decision.Act
        assertEquals("ui.tap", tap.action.kind)
        assertEquals("send", tap.action.ref)

        val sent = screen(
            "com.whatsapp",
            ObservationNode(id = "com.whatsapp:id/conversation_contact_name", text = "+1 (415) 555-0100"),
            ObservationNode(text = "Running 10 minutes late"),
            ObservationNode(id = "com.whatsapp:id/entry", text = "Message"),
            ObservationNode(id = "com.whatsapp:id/voice_note_btn"),
        )
        val proof = p.on(goal, sent) as Decision.Say
        assertNull(proof.error)
        assertTrue(proof.answer.contains("Sent"), proof.answer)
    }

    @Test
    fun `a launched whatsapp conversation-list home is accepted and opens search`() {
        val whatsapp = AnchorCatalog.load(listOf("whatsapp")).single()
        val goal = "Send \"On my way\" to Yoni on WhatsApp"
        val parsed = MissionParser.parse(whatsapp, goal)
        val policy = AnchorDecisionPolicy(goal, listOf(whatsapp), mission = parsed)
        val launcher = screen("com.mi.android.globallauncher", ObservationNode(text = "Home"))
        val launch = policy.on(goal, launcher) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals("com.whatsapp", launch.action.app)
        val home = screen(
            "com.whatsapp",
            ObservationNode(ref = "search", id = "com.whatsapp:id/search_bar_inner_layout", clickable = true),
            ObservationNode(id = "com.whatsapp:id/conversations_row_contact_name", text = "Yoni"),
            ObservationNode(id = "com.whatsapp:id/fab", description = "New chat", clickable = true),
            ObservationNode(id = "com.whatsapp:id/menuitem_overflow", clickable = true),
            ObservationNode(id = "com.whatsapp:id/navigation_bar_item_large_label_view", text = "Chats"),
        )
        val tap = policy.on(goal, home) as Decision.Act
        assertEquals("ui.tap", tap.action.kind)
        assertEquals("search", tap.action.ref)
    }

    private fun whatsappChat(contact: String, vararg extra: ObservationNode) = screen(
        "com.whatsapp",
        ObservationNode(id = "com.whatsapp:id/conversation_contact_name", text = contact),
        ObservationNode(ref = "entry", id = "com.whatsapp:id/entry", text = "Message", clickable = true),
        ObservationNode(id = "com.whatsapp:id/voice_note_btn", clickable = true),
        ObservationNode(ref = "attach", id = "com.whatsapp:id/input_attach_button", clickable = true),
        *extra,
    )

    private fun whatsappHome() = screen(
        "com.whatsapp",
        ObservationNode(ref = "search", id = "com.whatsapp:id/search_bar_inner_layout", clickable = true),
        ObservationNode(id = "com.whatsapp:id/conversations_row_contact_name", text = "Yoni"),
        ObservationNode(id = "com.whatsapp:id/fab", description = "New chat", clickable = true),
        ObservationNode(id = "com.whatsapp:id/menuitem_overflow", clickable = true),
        ObservationNode(id = "com.whatsapp:id/navigation_bar_item_large_label_view", text = "Chats"),
    )

    @Test
    fun `a whatsapp photo mission backs out of another contact's chat`() {
        val whatsapp = AnchorCatalog.load(listOf("whatsapp")).single()
        val goal = "Send beach.jpg to Yoni on WhatsApp"
        val parsed = MissionParser.parse(whatsapp, goal)
        val policy = AnchorDecisionPolicy(goal, listOf(whatsapp), mission = parsed)

        val decision = policy.on(goal, whatsappChat("Dana")) as Decision.Act

        assertEquals("ui.back", decision.action.kind)
    }

    @Test
    fun `a whatsapp photo mission in the right chat opens attach`() {
        val whatsapp = AnchorCatalog.load(listOf("whatsapp")).single()
        val goal = "Send beach.jpg to Yoni on WhatsApp"
        val parsed = MissionParser.parse(whatsapp, goal)
        val policy = AnchorDecisionPolicy(goal, listOf(whatsapp), mission = parsed)

        val decision = policy.on(goal, whatsappChat("Yoni")) as Decision.Act

        assertEquals("ui.tap", decision.action.kind)
        assertEquals("attach", decision.action.ref)
    }

    @Test
    fun `a whatsapp photo preview for another contact is never asked about or sent`() {
        val whatsapp = AnchorCatalog.load(listOf("whatsapp")).single()
        val goal = "Send beach.jpg to Yoni on WhatsApp"
        val parsed = MissionParser.parse(whatsapp, goal)
        val policy = AnchorDecisionPolicy(goal, listOf(whatsapp), mission = parsed)
        // Reach the home state first, then land on a preview addressed to someone else.
        assertTrue(policy.on(goal, whatsappHome()) is Decision.Act)
        val preview = screen(
            "com.whatsapp",
            ObservationNode(id = "com.whatsapp:id/conversation_contact_name", text = "Dana"),
            ObservationNode(id = "com.whatsapp:id/gallery_selected_media"),
            ObservationNode(
                ref = "send_media",
                id = "com.whatsapp:id/send_media_btn",
                text = "Send 1 media",
                clickable = true,
            ),
        )

        // The transition out of Home expects the search screen; one settle
        // observation lets the policy identify the unexpected preview screen.
        assertTrue(policy.on(goal, preview) is Decision.Act)
        val decision = policy.on(goal, preview)

        assertEquals(Decision.NoPath, decision)
        assertTrue(policy.lastReason.contains("recipient does not match"), policy.lastReason)
    }

    @Test
    fun `gemini share taps Send for the executor's single approval card`() {
        val gemini = AnchorCatalog.load(listOf("gemini")).single()
        val goal = "share generated picture on WhatsApp to Yoni"
        val parsed = MissionParser.parse(gemini, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(gemini), mission = parsed)
        val preview = screen(
            "com.google.android.apps.bard",
            ObservationNode(ref = "thumb", id = "com.whatsapp:id/thumbnail"),
            ObservationNode(ref = "caption", id = "com.whatsapp:id/appended_message", text = ""),
            ObservationNode(ref = "to", id = "com.whatsapp:id/recipients", text = "Yoni"),
            ObservationNode(ref = "send", id = "com.whatsapp:id/send", clickable = true),
            ObservationNode(id = "com.whatsapp:id/footer_container"),
        )

        val tap = policy.on(goal, preview) as Decision.Act

        assertEquals("ui.tap", tap.action.kind)
        assertEquals("send", tap.action.ref)
    }

    @Test
    fun `the Gemini wait starts after the send action, not before an approval delay`() {
        val gemini = AnchorCatalog.load(listOf("gemini")).single()
        val pkg = "com.google.android.apps.bard"
        val id = "com.google.android.googlequicksearchbox:id/"
        val goal = "write prompt \"make it better\""
        val parsed = MissionParser.parse(gemini, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        var now = 0L
        val policy = AnchorDecisionPolicy(goal, listOf(gemini), mission = parsed, clock = { now })
        fun deep(step: Int, observation: Observation) = runBlocking {
            policy.decide(
                DecisionInput(
                    context = TurnContext(goal = goal),
                    observation = observation,
                    step = step,
                ),
            ).decision
        }

        val attached = screen(
            pkg,
            ObservationNode(id = id + "assistant_robin_atop_input_attachment_list"),
            ObservationNode(id = id + "assistant_robin_chat_input_box"),
            ObservationNode(id = id + "gemini_chat_input_plus_btn"),
        )
        val typed = deep(0, attached) as Decision.Act
        assertEquals("ui.type", typed.action.kind)
        assertEquals("make it better", typed.action.text)

        val ready = screen(
            pkg,
            ObservationNode(
                id = id + "assistant_robin_input_collapsed_text_half_sheet",
                type = EDIT,
                text = "make it better",
                focused = true,
            ),
            ObservationNode(
                ref = "send",
                id = id + "assistant_robin_input_send_button_compose",
                clickable = true,
                bounds = listOf(900, 2000, 1020, 2120),
            ),
        )
        val send = deep(1, ready) as Decision.Act
        assertEquals("ui.tap", send.action.kind)
        assertEquals("send", send.action.ref)

        // The generic send approval took 40 seconds; the 20-second Gemini wait
        // must still be available after the tap actually runs.
        now = 40_000
        val generating = screen(
            pkg,
            ObservationNode(id = id + "assistant_robin_stop_icon_button_compose"),
            ObservationNode(id = id + "assistant_robin_chat_input_container"),
        )
        val wait = deep(2, generating) as Decision.Act
        assertEquals("ui.wait", wait.action.kind)
        assertEquals(20_000, wait.action.timeoutMs)

        now = 60_000
        val complete = screen(
            pkg,
            ObservationNode(
                id = id + "assistant_robin_response_streaming_status_a11y",
                description = "Response complete",
            ),
            ObservationNode(id = id + "assistant_robin_chat_input_container"),
        )
        val say = deep(3, complete) as Decision.Say
        assertTrue(say.answer.contains("Gemini response complete"), say.answer)
    }

    @Test
    fun `a bare Yes typed elsewhere does not resume the approval`() {
        // The option strings are the approval identity: the person must answer
        // with the exact text the question offered, so a "Yes" sent in another
        // conversation (or as a fresh message) matches nothing.
        val guarded = approvalOnly(app)
        val store = AnchorApprovalStore()
        AnchorDecisionPolicy(send, listOf(guarded), approvals = store)
            .on(send, draft("a@b.com", "Lunch", "see you at 1")) as Decision.Ask
        val resumed = AnchorDecisionPolicy("Yes", listOf(guarded), approvals = store)
        assertEquals(Decision.NoPath, resumed.on("Yes", draft("a@b.com", "Lunch", "see you at 1")))
        // the approval is still pending: the exact answer still works
        val exact = AnchorDecisionPolicy("Yes, go ahead", listOf(guarded), approvals = store)
        val act = exact.on(
            "Yes, go ahead",
            draft("a@b.com", "Lunch", "see you at 1"),
        ) as Decision.Act
        assertEquals("ui.tap", act.action.kind)
    }

    @Test
    fun `the store hands the approval out exactly once`() {
        // take() is atomic: two concurrent resume turns can both peek, but only
        // one receives the approval; the other treats null as "already answered".
        val store = AnchorApprovalStore()
        store.offer(
            AnchorApproval(
                appName = "gmail",
                mission = send,
                kind = "send",
                variables = emptyMap(),
                state = "s8",
                transition = app.graph.states.getValue("s8").transitions.single(),
                sentBefore = null,
                yes = "Yes, send it",
                no = "No, don't send",
            ),
        )
        assertNotNull(store.take("Yes, send it"))
        assertNull(store.take("Yes, send it"))
        assertNull(store.peek("Yes, send it"))
    }

    @Test
    fun `a delete still needs the exact reviewed screen`() {
        val guarded = approvalOnly(app)
        val store = AnchorApprovalStore()
        AnchorDecisionPolicy(send, listOf(guarded), approvals = store)
            .on(send, draft("a@b.com", "Lunch", "see you at 1"))
        // The person says yes, but the screen moved: an approval (delete)
        // transition is never re-driven - the exact screen is the authority.
        val resumed = AnchorDecisionPolicy("Yes, go ahead", listOf(guarded), approvals = store)
        assertEquals(Decision.NoPath, resumed.on("Yes, go ahead", inbox()))
        assertTrue(resumed.lastReason.contains("screen changed"), resumed.lastReason)
    }

    @Test
    fun `a No consumes the question without acting`() {
        val guarded = approvalOnly(app)
        val store = AnchorApprovalStore()
        AnchorDecisionPolicy(send, listOf(guarded), approvals = store)
            .on(send, draft("a@b.com", "Lunch", "see you at 1"))
        val resumed = AnchorDecisionPolicy("No, cancel", listOf(guarded), approvals = store)
        assertEquals(Decision.NoPath, resumed.on("No, cancel", draft("a@b.com", "Lunch", "see you at 1")))
        // the No is consumed: the next Yes has nothing to resume
        val yes = AnchorDecisionPolicy("Yes, go ahead", listOf(guarded), approvals = store)
        assertEquals(Decision.NoPath, yes.on("Yes, go ahead", draft("a@b.com", "Lunch", "see you at 1")))
    }

    @Test
    fun `an approval transition is a question, never a tap`() {
        val guarded = approvalOnly(app)
        val decision = AnchorDecisionPolicy(send, listOf(guarded)).on(send, draft("a@b.com", "Lunch", "see you at 1"))
        val ask = decision as Decision.Ask
        assertTrue(ask.answer.contains("Nothing was done"))
    }

    @Test
    fun `a redacted recipient chip is still the mission's draft`() {
        // The observation producer redacts addresses to "[email]" before the
        // anchor sees the tree: the chip the anchor resolved itself must not
        // be rejected for being redacted - the Send tap goes ahead, and the
        // executor gate is the one question.
        val p = AnchorDecisionPolicy(send, listOf(noProof))
        val decision = p.on(send, draft("[email]", "Lunch", "see you at 1"))
        assertTrue(decision is Decision.Act, "decision=$decision reason=${p.lastReason}")
        assertEquals("e3", (decision as Decision.Act).action.ref)
    }

    @Test
    fun `an unredacted draft for another recipient is not asked about`() {
        val p = AnchorDecisionPolicy(send, listOf(noProof))
        val decision = p.on(send, draft("dana@b.com", "Lunch", "see you at 1"))
        assertEquals(Decision.NoPath, decision)
        assertTrue(p.lastReason.contains("recipient does not match"), p.lastReason)
    }

    @Test
    fun `a similar recipient is not the draft`() {
        // A draft restored for another address is backed out of first (the
        // send mission starts from the inbox for its Sent snapshot): the send
        // question is never asked for the wrong recipient's draft.
        val decision = policy(send).on(send, draft("dana@b.com", "Lunch", "see you at 1"))
        assertFalse(decision is Decision.Ask)
        assertEquals("ui.back", (decision as Decision.Act).action.kind)
    }

    @Test
    fun `the anchor never launches - the model decides which app to open`() {
        val p = policy(send)
        // Another app in front: the anchor has no claim. Which app to launch
        // is the model's decision, made through the agent loop.
        assertEquals(Decision.NoPath, p.on(send, screen("com.android.launcher")))
        assertTrue(p.lastReason.contains("no anchor app is in front"), p.lastReason)
        // Once Gmail is in front (the model launched it), the send mission
        // claims the goal and starts with the Sent snapshot: the drawer tap.
        val decision = p.on(send, inbox()) as Decision.Act
        assertEquals("ui.tap", decision.action.kind)
        assertEquals("d1", decision.action.ref)
    }

    @Test
    fun `an unknown prompt is NoPath`() {
        val goal = "reply to the last email"
        assertEquals(Decision.NoPath, policy(goal).on(goal, inbox()))
    }

    @Test
    fun `an ambiguous prompt is NoPath, so the model gets it before the person`() {
        val goal = "send an email to a@b.com with subject Notes saying he kept saying no"
        val p = policy(goal)
        assertEquals(Decision.NoPath, p.on(goal, inbox()))
        assertTrue(p.lastReason.startsWith("ambiguous prompt"), p.lastReason)
    }

    @Test
    fun `an unknown screen is NoPath`() {
        val other = screen(gmail, ObservationNode(ref = "e9", text = "Something else"))
        assertEquals(Decision.NoPath, policy(send).on(send, other))
        // the mission loop (not the Sent snapshot) says why: the screen
        // matches no state in the graph, so nothing is planned from a guess
        val plain = AnchorDecisionPolicy(send, listOf(noProof))
        assertEquals(Decision.NoPath, plain.on(send, other))
        assertTrue(plain.lastReason.startsWith("unknown screen"), plain.lastReason)
    }

    @Test
    fun `the step the model takes says why the anchors passed it on`() = runBlocking {
        val model = object : com.hopa.agent.decision.DecisionPolicy {
            override val name = "model"

            override suspend fun decide(input: DecisionInput) = com.hopa.agent.decision.DecisionOutcome(
                Decision.Act(com.hopa.contracts.wire.Action(kind = "ui.back")),
                policy = name,
            )
        }
        val other = screen(gmail, ObservationNode(ref = "e9", text = "Something else"))
        val chain = com.hopa.agent.decision.graph.ChainDecisionPolicy(listOf(policy(send), model))

        val outcome = chain.decide(DecisionInput(context = TurnContext(goal = send), observation = other, step = 0))

        assertEquals("model", outcome.policy)
        assertEquals(listOf("anchors: unknown screen: the screen matches no state in the graph"), outcome.handoffs)
    }

    @Test
    fun `a step the anchors take carries no handoff`() = runBlocking {
        val input = DecisionInput(context = TurnContext(goal = send), observation = inbox(), step = 0)
        val outcome = policy(send).decide(input)
        assertEquals("anchors", outcome.policy)
        assertTrue(outcome.handoffs.isEmpty())
    }

    @Test
    fun `no screen is NoPath`() {
        assertEquals(Decision.NoPath, policy(send).on(send, null))
    }

    @Test
    fun `a search reads every result, scrolling until nothing new shows`() {
        val goal = "find emails from Google"
        val page = results(
            "Google",
            row("r1", "Google", "Security alert", "8:24"),
            row("r2", "Google Play", "Receipt", "7:00"),
        )
        val p = policy(goal)
        assertEquals("ui.scroll", (p.on(goal, page) as Decision.Act).action.kind)
        val say = p.on(goal, page) as Decision.Say
        assertTrue(say.answer.contains("2 email(s)"), say.answer)
        assertTrue(say.answer.contains("Google Play · Receipt · 7:00"), say.answer)
    }

    @Test
    fun `check my gmail lists the inbox`() {
        val goal = "Check my gmail"
        val page = inbox(row("r1", "me", "Anchor test", "8:40"))
        val p = policy(goal)
        assertEquals("ui.scroll", (p.on(goal, page) as Decision.Act).action.kind)
        val say = p.on(goal, page) as Decision.Say
        assertTrue(say.answer.contains("me · Anchor test · 8:40"), say.answer)
    }

    @Test
    fun `a folder prompt maps to the name Gmail shows`() {
        assertEquals(mapOf("folder" to "All mail"), MissionParser.parse(app, "all mails in gmail").variables)
        assertEquals(mapOf("folder" to "Drafts"), MissionParser.parse(app, "View email drafts").variables)
        // AitW prompts carry tabs: they are layout, not "non-English text"
        assertEquals("OK", MissionParser.parse(app, "Search for all emails from 'a@b.com'\t").status)
        assertEquals("most_recent", MissionParser.parse(app, "Open the most recent email from 'a@b.com'").kind)
    }

    @Test
    fun `recipient is picked by exact address or exact name only`() {
        fun rows(vararg pairs: Pair<String, String>) = ScreenMatcher.flatten(
            ObservationNode(
                ref = "e0",
                children = pairs.mapIndexed { i, (name, address) ->
                    ObservationNode(
                        ref = "r$i",
                        clickable = true,
                        children = listOf(
                            ObservationNode(id = g + "peoplekit_listview_contact_name", text = name),
                            ObservationNode(id = g + "peoplekit_listview_contact_method", text = address),
                        ),
                    )
                },
            ),
        )
        fun pick(wanted: String, vararg pairs: Pair<String, String>) =
            ScreenMatcher.resolveRecipient(rows(*pairs), wanted)
        assertEquals("a@b.com", pick("a@b.com", "Dana" to "dana@b.com", "Add recipient" to "a@b.com").second)
        assertEquals("dana@b.com", pick("dana cohen", "Dana Cohen" to "dana@b.com").second)
        assertNull(pick("Dana", "Add recipient" to "Dana").first)
        assertNull(pick("Dana", "Dana Cohen" to "dana@b.com").first)
        assertNull(pick("Dana Cohen", "Dana Cohen" to "d@b.com", "Dana Cohen" to "d@work.com").first)
        assertFalse("a@b.com" in ScreenMatcher.addresses("Dana, dana@b.com"))
    }

    // ── Synthetic apps: the gates the graphs exercise on real screens ────────

    private fun node(ref: String, text: String? = null, clickable: Boolean = false) = ObservationNode(
        ref = ref,
        text = text.orEmpty(),
        clickable = clickable,
    )

    private fun tap(to: String, target: String) = AnchorTransition(
        to = to,
        op = "click",
        target = target,
        find = Selector(by = "text", value = target),
        text = null,
        key = null,
        approval = false,
    )

    private fun state(id: String, label: String, text: String, priority: Int, final: Boolean = false) = AnchorState(
        id = id,
        label = label,
        final = final,
        priority = priority,
        conditions = listOf(Condition(kind = "text", values = listOf(text))),
        transitions = emptyList(),
    )

    /** start (Z) -> mid (X) -> end (E, final), one rule per step. */
    private fun syntheticApp(requiresTyped: Map<String, String> = emptyMap()) = AnchorApp(
        name = "synthetic",
        packageName = "com.synthetic",
        homeState = "start",
        missions = listOf(
            MissionSpec(
                kind = "go",
                pattern = Regex("^go$", RegexOption.IGNORE_CASE),
                groups = emptyList(),
                uniqueWords = emptyList(),
                fields = emptyMap(),
            ),
        ),
        finishStates = emptySet(),
        outcomes = emptyMap(),
        labelCues = emptyMap(),
        graph = AnchorGraph(
            states = mapOf(
                "start" to state("start", "start", "Z", 1).copy(transitions = listOf(tap("mid", "go"))),
                "mid" to state("mid", "mid", "X", 5).copy(transitions = listOf(tap("end", "next"))),
                "end" to state("end", "end", "E", 1, final = true),
            ),
        ),
        rules = listOf(
            AnchorRule("r1", "mid", "task_word", listOf("go"), "last_call", "start", 0.9, "go on"),
            AnchorRule("r2", "end", "task_word", listOf("go"), "last_call", "mid", 0.9, "next"),
            AnchorRule("r3", AnchorEngine.FINISH, "task_word", listOf("go"), "last_call", "end", 0.9, "done"),
        ),
        requiresTyped = requiresTyped,
    )

    @Test
    fun `an app the model brought in off its home state is backed home first`() {
        // The model launched the app (the anchor never launches a goal-derived
        // mission): maps restores its last route screen, so the anchor must not
        // plan the mission from it. When the app was not in front at the turn's
        // start, it backs out of the restored screen until the home state shows
        // (the Python driver's ensure_home, without the force-stop).
        val app = syntheticApp()
        val p = AnchorDecisionPolicy("go", listOf(app))
        val launcher = screen("com.android.launcher", ObservationNode(ref = "l", text = "Launcher"))
        val midScreen = screen("com.synthetic", node("m", text = "X"), node("n", text = "next", clickable = true))
        val startScreen = screen("com.synthetic", node("z", text = "Z"), node("g", text = "go", clickable = true))
        // The launcher is in front: no claim, the model decides the launch.
        assertEquals(Decision.NoPath, p.on("go", launcher))
        // The app restored a non-home screen: back out of it before the mission
        assertEquals("ui.back", (p.on("go", midScreen) as Decision.Act).action.kind)
        // one settle re-observation, then the mission starts from the home state
        assertEquals("ui.observe", (p.on("go", startScreen) as Decision.Act).action.kind)
        assertEquals("ui.tap", (p.on("go", startScreen) as Decision.Act).action.kind)
    }

    @Test
    fun `an unknown restored screen is backed out too`() {
        // Gmail restores a draft conversation, which matches no state in the
        // graph. The model brought the app in, so the anchor must back out of
        // the unknown screen instead of passing the step on at the first look.
        val app = syntheticApp()
        val p = AnchorDecisionPolicy("go", listOf(app))
        val launcher = screen("com.android.launcher", ObservationNode(ref = "l", text = "Launcher"))
        val unknown = screen("com.synthetic", node("u", text = "Something else"))
        val startScreen = screen("com.synthetic", node("z", text = "Z"), node("g", text = "go", clickable = true))
        assertEquals(Decision.NoPath, p.on("go", launcher))
        // a cold launch gets a few re-observations before the unknown screen is
        // treated as a restored screen
        repeat(4) {
            assertEquals("ui.observe", (p.on("go", unknown) as Decision.Act).action.kind)
        }
        assertEquals("ui.back", (p.on("go", unknown) as Decision.Act).action.kind)
        // one settle re-observation, then the mission starts from the home state
        assertEquals("ui.observe", (p.on("go", startScreen) as Decision.Act).action.kind)
        assertEquals("ui.tap", (p.on("go", startScreen) as Decision.Act).action.kind)
    }

    @Test
    fun `only the anchor app in front may claim - a greedy pattern never launches`() {
        // Maps' greedy pattern matches a hotel-booking goal too, but the claim
        // follows the app in front, never the catalog order: with the launcher
        // in front nothing is claimed and nothing is launched.
        val greedy = syntheticApp().copy(name = "maps", packageName = "com.maps")
        val other = syntheticApp().copy(name = "agoda", packageName = "com.agoda")
        val p = AnchorDecisionPolicy("go", listOf(greedy, other))
        val launcher = screen("com.android.launcher", ObservationNode(ref = "l", text = "Launcher"))
        assertEquals(Decision.NoPath, p.on("go", launcher))
        assertTrue(p.lastReason.contains("no anchor app is in front"), p.lastReason)
        // Agoda in front: Agoda claims even though Maps is first in the list.
        // The claim is visible because the model brought the app in this turn,
        // so the non-home prelude backs out of the restored screen first.
        val restored = screen("com.agoda", node("m", text = "X"), node("n", text = "next", clickable = true))
        assertEquals("ui.back", (p.on("go", restored) as Decision.Act).action.kind)
        val startScreen = screen("com.agoda", node("z", text = "Z"), node("g", text = "go", clickable = true))
        assertEquals("ui.observe", (p.on("go", startScreen) as Decision.Act).action.kind)
        assertEquals("ui.tap", (p.on("go", startScreen) as Decision.Act).action.kind)
    }

    @Test
    fun `a non-anchor goal in an anchor app is not claimed`() {
        // "what is the weather today" matches Maps' greedy search pattern, but
        // Gmail is in front and its patterns do not cover it: no claim, no
        // launch - the model answers through the agent loop.
        val p = AnchorDecisionPolicy("what is the weather today", AnchorCatalog.load())
        assertEquals(Decision.NoPath, p.on("what is the weather today", inbox()))
        assertTrue(p.lastReason.startsWith("no anchor mission"), p.lastReason)
    }

    @Test
    fun `an app already in front starts from the screen it shows`() {
        // a resumed approval (or the person leaving the app mid-flow): the
        // anchor never backs out of a screen it did not open itself.
        val app = syntheticApp()
        val p = AnchorDecisionPolicy("go", listOf(app))
        val midScreen = screen("com.synthetic", node("m", text = "X"), node("n", text = "next", clickable = true))
        val first = p.on("go", midScreen) as Decision.Act
        assertEquals("ui.tap", first.action.kind)
        assertEquals("n", first.action.ref)
    }

    @Test
    fun `a selector with tap_point taps at the fraction of the node bounds`() {
        // Google Maps' swap button: the centre is covered by an invisible
        // touch consumer, so the graph declares tap_point [0.5, 0.75] and the
        // anchor taps at that fraction of the resolved node's bounds.
        val app = syntheticApp().copy(
            graph = AnchorGraph(
                states = mapOf(
                    "start" to state("start", "start", "Z", 1).copy(
                        transitions = listOf(
                            AnchorTransition(
                                to = "mid",
                                op = "click",
                                target = "go",
                                find = Selector(by = "text", value = "go", tapPoint = 0.5f to 0.75f),
                                text = null,
                                key = null,
                                approval = false,
                            ),
                        ),
                    ),
                    "mid" to state("mid", "mid", "X", 5).copy(transitions = listOf(tap("end", "next"))),
                    "end" to state("end", "end", "E", 1, final = true),
                ),
            ),
        )
        val p = AnchorDecisionPolicy("go", listOf(app))
        val startScreen = screen(
            "com.synthetic",
            ObservationNode(ref = "z", text = "Z"),
            ObservationNode(ref = "g", text = "go", clickable = true, bounds = listOf(902, 147, 1028, 273)),
        )
        val act = p.on("go", startScreen) as Decision.Act
        assertEquals("ui.tap", act.action.kind)
        // [0.5, 0.75] of [902,147][1028,273] = (965, 241); a ref tap would have
        // hit the dead centre (965, 210)
        assertEquals(965, act.action.x)
        assertEquals(241, act.action.y)
        assertNull(act.action.ref)
    }

    @Test
    fun `a strictly higher-priority match overrides the tracked state`() {
        // low holds text X at priority 5; high holds X+Y at priority 9. A screen
        // with both must resolve to high, the resolve_actual rule in Python.
        val app = syntheticApp().copy(
            graph = AnchorGraph(
                states = mapOf(
                    "start" to state("start", "start", "Z", 1).copy(transitions = listOf(tap("low", "go"))),
                    "low" to state("low", "low", "X", 5),
                    "high" to state("high", "high", "Y", 9, final = true).copy(
                        conditions = listOf(
                            Condition(kind = "text", values = listOf("X")),
                            Condition(kind = "text", values = listOf("Y")),
                        ),
                    ),
                ),
            ),
            rules = listOf(
                AnchorRule("r1", "low", "task_word", listOf("go"), "last_call", "start", 0.9, "go on"),
            ),
        )
        val p = AnchorDecisionPolicy("go", listOf(app))
        val start = screen(
            "com.synthetic",
            node("z", text = "Z"),
            node("g", text = "go", clickable = true),
        )
        assertEquals("ui.tap", (p.on("go", start) as Decision.Act).action.kind)
        val both = screen(
            "com.synthetic",
            node("x", text = "X"),
            node("y", text = "Y"),
        )
        // the settle round sees the tracked low first, then the re-observation
        assertEquals("ui.observe", (p.on("go", both) as Decision.Act).action.kind)
        val say = p.on("go", both) as Decision.Say
        assertTrue(say.answer.contains("high"), say.answer)
    }

    @Test
    fun `a finish needs the typed state in the call history`() {
        val startScreen = screen("com.synthetic", node("z", text = "Z"), node("g", text = "go", clickable = true))
        val midScreen = screen("com.synthetic", node("m", text = "X"), node("n", text = "next", clickable = true))
        val endScreen = screen("com.synthetic", node("e", text = "E"))

        // mid is the state that proves the mission's data made it on screen.
        val typed = AnchorDecisionPolicy("go", listOf(syntheticApp(requiresTyped = mapOf("go" to "mid"))))
        assertEquals("ui.tap", (typed.on("go", startScreen) as Decision.Act).action.kind)
        assertEquals("ui.tap", (typed.on("go", midScreen) as Decision.Act).action.kind)
        val say = typed.on("go", endScreen) as Decision.Say
        assertTrue(say.answer.contains("end"), say.answer)

        // without the required state in the history, a finish is refused.
        val untyped = AnchorDecisionPolicy("go", listOf(syntheticApp(requiresTyped = mapOf("go" to "never"))))
        assertEquals("ui.tap", (untyped.on("go", startScreen) as Decision.Act).action.kind)
        assertEquals("ui.tap", (untyped.on("go", midScreen) as Decision.Act).action.kind)
        assertEquals(Decision.NoPath, untyped.on("go", endScreen))
        assertTrue(untyped.lastReason.startsWith("finish at"), untyped.lastReason)
    }

    @Test
    fun `requires_typed gates a kind terminal too`() {
        // Agoda's list_hotels_sorted: s5 is the kind terminal, but the sort
        // sheet (s6) must appear in the calls first - a finish at the terminal
        // without it is refused, like the Python finish_accepted.
        val app = syntheticApp().copy(
            kindTerminals = mapOf("go" to setOf("end")),
            requiresTyped = mapOf("go" to "sort"),
        )
        val startScreen = screen("com.synthetic", node("z", text = "Z"), node("g", text = "go", clickable = true))
        val midScreen = screen("com.synthetic", node("m", text = "X"), node("n", text = "next", clickable = true))
        val endScreen = screen("com.synthetic", node("e", text = "E"))
        val p = AnchorDecisionPolicy("go", listOf(app))
        assertEquals("ui.tap", (p.on("go", startScreen) as Decision.Act).action.kind)
        assertEquals("ui.tap", (p.on("go", midScreen) as Decision.Act).action.kind)
        // end is the kind terminal, but "sort" never ran: no finish.
        assertEquals(Decision.NoPath, p.on("go", endScreen))
        assertTrue(p.lastReason.startsWith("finish at"), p.lastReason)
    }

    @Test
    fun `an impossible Agoda range hands the whole turn to the model`() {
        val agoda = AnchorCatalog.load(listOf("agoda")).single()
        val goal = "list available hotels in Tel Aviv from 12/12/2026 to 12/10/2026"
        val p = AnchorDecisionPolicy(goal, listOf(agoda), now = LocalDate.of(2026, 12, 3))
        val decision = p.on(goal, screen("com.agoda.mobile.consumer", node("a", text = "Agoda")))
        assertEquals(Decision.NoPath, decision)
        assertTrue(p.lastReason.startsWith("unusable dates"), p.lastReason)
    }

    @Test
    fun `a screen that does not react is not tapped forever`() {
        // start -> mid is a single tap; the screen never leaves start. One
        // re-plan (after the settle re-observation) is allowed, the second
        // ineffective round ends the step honestly - the same guard the
        // Python driver's `repeats` carries.
        val app = syntheticApp()
        val startScreen = screen("com.synthetic", node("z", text = "Z"), node("g", text = "go", clickable = true))
        val p = AnchorDecisionPolicy("go", listOf(app))
        assertEquals("ui.tap", (p.on("go", startScreen) as Decision.Act).action.kind)
        // the settle round looks again before re-planning
        assertEquals("ui.observe", (p.on("go", startScreen) as Decision.Act).action.kind)
        // one re-plan is allowed (the screen may have been settling)
        assertEquals("ui.tap", (p.on("go", startScreen) as Decision.Act).action.kind)
        assertEquals("ui.observe", (p.on("go", startScreen) as Decision.Act).action.kind)
        // still stuck: the step ends honestly with a visible answer - no third tap
        val say = p.on("go", startScreen) as Decision.Say
        assertNotNull(say.error)
        assertTrue(say.answer.contains("did not react"), say.answer)
        assertTrue(p.lastReason.startsWith("the same step failed twice"), p.lastReason)
    }

    @Test
    fun `a step that lands clears the repeat guard`() {
        val app = syntheticApp()
        val startScreen = screen("com.synthetic", node("z", text = "Z"), node("g", text = "go", clickable = true))
        val midScreen = screen("com.synthetic", node("m", text = "X"), node("n", text = "next", clickable = true))
        val p = AnchorDecisionPolicy("go", listOf(app))
        assertEquals("ui.tap", (p.on("go", startScreen) as Decision.Act).action.kind)
        assertEquals("ui.observe", (p.on("go", startScreen) as Decision.Act).action.kind)
        assertEquals("ui.tap", (p.on("go", startScreen) as Decision.Act).action.kind)
        // the second tap finally lands on mid: the mission continues to end
        val next = p.on("go", midScreen) as Decision.Act
        assertEquals("ui.tap", next.action.kind)
        assertEquals("n", next.action.ref)
    }

    private val c = "com.google.android.contacts:id/"
    private val contactsGoal = "Create a new contact for Hugo Pereira. Their number is +13920741751."

    private fun contactsPolicy(): AnchorDecisionPolicy {
        val contacts = AnchorCatalog.load(listOf("contacts")).single()
        val parsed = MissionParser.parse(contacts, contactsGoal)
        assertEquals("OK", parsed.status, parsed.reason)
        return AnchorDecisionPolicy(contactsGoal, listOf(contacts), mission = parsed)
    }

    private fun contactsList() = screen(
        "com.google.android.contacts",
        ObservationNode(
            ref = "fab",
            type = BUTTON,
            id = c + "floating_action_button",
            description = "Create contact",
            clickable = true,
        ),
        ObservationNode(type = EDIT, id = c + "open_search_bar", text = "Search contacts", clickable = true),
        ObservationNode(id = c + "nav_manage", description = "Fix & manage", clickable = true),
    )

    private fun contactsEditor(
        first: String = "First name",
        last: String = "Last name",
        phone: String = "Phone",
        focused: String = "",
        phoneFilled: Boolean = false,
        label: String? = null,
        labelMenu: Boolean = false,
        emptyPhoneField: Boolean = false,
    ) = screen(
        "com.google.android.contacts",
        ObservationNode(ref = "save", type = BUTTON, id = c + "toolbar_button", text = "Save", clickable = true),
        ObservationNode(id = c + "contact_editor_fragment"),
        ObservationNode(text = "Create contact"),
        ObservationNode(
            ref = "first",
            type = EDIT,
            text = first,
            clickable = true,
            focused = focused == "first",
        ),
        ObservationNode(
            ref = "last",
            type = EDIT,
            text = last,
            clickable = true,
            focused = focused == "last",
        ),
        ObservationNode(
            ref = "phone",
            type = EDIT,
            text = phone,
            clickable = true,
            focused = focused == "phone",
        ),
        *if (phoneFilled) arrayOf(ObservationNode(id = c + "delete_button")) else emptyArray(),
        *if (label != null) {
            arrayOf(
                ObservationNode(
                    ref = "spinner",
                    type = "android.widget.Spinner",
                    text = label,
                    description = "$label Phone",
                    clickable = true,
                ),
            )
        } else {
            emptyArray()
        },
        *if (labelMenu) {
            arrayOf(
                ObservationNode(
                    ref = "menu-mobile",
                    type = "android.widget.CheckedTextView",
                    id = "android:id/text1",
                    text = "Mobile",
                    clickable = true,
                ),
                ObservationNode(
                    ref = "menu-home",
                    type = "android.widget.CheckedTextView",
                    id = "android:id/text1",
                    text = "Home",
                    clickable = true,
                ),
                ObservationNode(
                    ref = "menu-work",
                    type = "android.widget.CheckedTextView",
                    id = "android:id/text1",
                    text = "Work",
                    clickable = true,
                ),
            )
        } else {
            emptyArray()
        },
        *if (emptyPhoneField) {
            arrayOf(ObservationNode(ref = "phone-2", type = EDIT, text = "Phone", clickable = true))
        } else {
            emptyArray()
        },
    )

    private fun contactsDetail(name: String) = screen(
        "com.google.android.contacts",
        ObservationNode(id = c + "menu_insert_or_edit", description = "Edit contact", clickable = true),
        ObservationNode(id = c + "contact_card"),
        ObservationNode(id = c + "large_title", text = name),
    )

    @Test
    fun `contacts add mission walks the list, the editor and the detail page`() {
        val p = contactsPolicy()
        // The scenario step launches the app from wherever the phone is.
        val launch =
            p.on(contactsGoal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals("com.google.android.contacts", launch.action.app)

        val fab = p.on(contactsGoal, contactsList()) as Decision.Act
        assertEquals("ui.tap", fab.action.kind)
        assertEquals("fab", fab.action.ref)

        assertEquals("first", (p.on(contactsGoal, contactsEditor()) as Decision.Act).action.ref)
        val first = p.on(contactsGoal, contactsEditor(focused = "first")) as Decision.Act
        assertEquals("ui.type", first.action.kind)
        assertEquals("Hugo", first.action.text)
        assertEquals("first", first.action.ref)

        assertEquals("last", (p.on(contactsGoal, contactsEditor(first = "Hugo")) as Decision.Act).action.ref)
        val last = p.on(contactsGoal, contactsEditor(first = "Hugo", focused = "last")) as Decision.Act
        assertEquals("ui.type", last.action.kind)
        assertEquals("Pereira", last.action.text)
        assertEquals("last", last.action.ref)

        assertEquals(
            "phone",
            (p.on(contactsGoal, contactsEditor(first = "Hugo", last = "Pereira")) as Decision.Act).action.ref,
        )
        val phone =
            p.on(contactsGoal, contactsEditor(first = "Hugo", last = "Pereira", focused = "phone")) as Decision.Act
        assertEquals("ui.type", phone.action.kind)
        assertEquals("+13920741751", phone.action.text)
        assertEquals("phone", phone.action.ref)

        // The app shows the number formatted; the field's delete button marks it filled.
        val save = p.on(
            contactsGoal,
            contactsEditor(
                first = "Hugo",
                last = "Pereira",
                phone = "+1 392-074-1751",
                phoneFilled = true,
            ),
        ) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("save", save.action.ref)

        val done = p.on(contactsGoal, contactsDetail("Hugo Pereira")) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("Contact detail page"), done.answer)
    }

    @Test
    fun `contacts first-run prompt and notification ask lead back to the list`() {
        val p = contactsPolicy()
        p.on(contactsGoal, screen("com.android.launcher", ObservationNode(text = "Home")))
        val promo = screen(
            "com.google.android.contacts",
            ObservationNode(id = "android:id/product_lockup", clickable = true),
            ObservationNode(id = "android:id/product_name", text = "Contacts"),
            ObservationNode(ref = "skip", type = BUTTON, id = "android:id/button2", text = "Skip", clickable = true),
            ObservationNode(id = "android:id/button1", type = BUTTON, text = "Sign in", clickable = true),
        )
        assertEquals("skip", (p.on(contactsGoal, promo) as Decision.Act).action.ref)

        val q = contactsPolicy()
        q.on(contactsGoal, screen("com.android.launcher", ObservationNode(text = "Home")))
        val ask = screen(
            "com.google.android.permissioncontroller",
            ObservationNode(id = "com.android.permissioncontroller:id/grant_dialog", clickable = true),
            ObservationNode(
                ref = "allow",
                type = BUTTON,
                id = "com.android.permissioncontroller:id/permission_allow_button",
                text = "Allow",
                clickable = true,
            ),
            ObservationNode(
                ref = "deny",
                type = BUTTON,
                id = "com.android.permissioncontroller:id/permission_deny_button",
                text = "Don\u2019t allow",
                clickable = true,
            ),
            ObservationNode(
                id = "com.android.permissioncontroller:id/permission_message",
                text = "Allow Contacts to send you notifications?",
            ),
        )
        assertEquals("deny", (q.on(contactsGoal, ask) as Decision.Act).action.ref)
    }

    @Test
    fun `contacts draft mission selects the phone label and stops before save`() {
        val goal = "Go to the new contact screen and enter the following details: " +
            "First Name: Grace, Last Name: Taylor, Phone: 799-802-1530, " +
            "Phone Label: Work. Do NOT hit save."
        val contacts = AnchorCatalog.load(listOf("contacts")).single()
        val parsed = MissionParser.parse(contacts, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val p = AnchorDecisionPolicy(goal, listOf(contacts), mission = parsed)
        p.on(goal, screen("com.android.launcher", ObservationNode(text = "Home")))
        p.on(goal, contactsList())
        assertEquals("first", (p.on(goal, contactsEditor()) as Decision.Act).action.ref)
        assertEquals("ui.type", (p.on(goal, contactsEditor(focused = "first")) as Decision.Act).action.kind)
        assertEquals("last", (p.on(goal, contactsEditor(first = "Grace")) as Decision.Act).action.ref)
        assertEquals(
            "ui.type",
            (p.on(goal, contactsEditor(first = "Grace", focused = "last")) as Decision.Act).action.kind,
        )
        assertEquals(
            "phone",
            (p.on(goal, contactsEditor(first = "Grace", last = "Taylor")) as Decision.Act).action.ref,
        )
        assertEquals(
            "ui.type",
            (p.on(goal, contactsEditor(first = "Grace", last = "Taylor", focused = "phone")) as Decision.Act)
                .action.kind,
        )
        val filled = contactsEditor(
            first = "Grace",
            last = "Taylor",
            phone = "799-802-1530",
            phoneFilled = true,
            label = "Mobile",
        )
        // The phone label defaults to Mobile; the draft mission opens its menu.
        val spin = p.on(goal, filled) as Decision.Act
        assertEquals("ui.tap", spin.action.kind)
        assertEquals("spinner", spin.action.ref)
        // The popup rows are android:id/text1 CheckedTextViews in the tree.
        val menu = contactsEditor(
            first = "Grace",
            last = "Taylor",
            phone = "799-802-1530",
            phoneFilled = true,
            label = "Mobile",
            labelMenu = true,
        )
        val pick = p.on(goal, menu) as Decision.Act
        assertEquals("ui.tap", pick.action.kind)
        assertEquals("menu-work", pick.action.ref)
        // The editor shows the Work label and never taps Save.
        val final = contactsEditor(
            first = "Grace",
            last = "Taylor",
            phone = "799-802-1530",
            phoneFilled = true,
            label = "Work",
            emptyPhoneField = true,
        )
        val done = p.on(goal, final) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("not saved"), done.answer)
    }

    private val cam = "com.android.camera2"
    private val camId = "com.android.camera2:id/"

    private fun cameraPhoto() = screen(
        cam,
        ObservationNode(id = camId + "preview_content"),
        ObservationNode(
            ref = "shutter",
            type = BUTTON,
            id = camId + "shutter_button",
            description = "Shutter",
            clickable = true,
            bounds = listOf(0, 2022, 1080, 2337),
        ),
        ObservationNode(id = camId + "progress_overlay"),
        ObservationNode(
            ref = "mode-toggle",
            type = BUTTON,
            id = camId + "accessibility_mode_toggle_button",
            text = "MODE LIST",
            description = "Toggle mode list",
            clickable = true,
            bounds = listOf(0, 128, 248, 254),
        ),
    )

    private fun cameraModeList() = screen(
        cam,
        ObservationNode(id = camId + "mode_list_layout"),
        ObservationNode(id = camId + "mode_list"),
        ObservationNode(id = camId + "settings_cling"),
        ObservationNode(
            ref = "settings",
            id = camId + "settings_button",
            description = "Settings",
            clickable = true,
            bounds = listOf(900, 1800, 1050, 1950),
        ),
        ObservationNode(
            ref = "video-row",
            type = "FrameLayout",
            description = "Switch to Video Camera",
            clickable = true,
            bounds = listOf(0, 1302, 411, 1465),
        ),
        ObservationNode(
            type = "FrameLayout",
            description = "Switch to Camera Mode",
            clickable = true,
            bounds = listOf(0, 1139, 411, 1302),
        ),
        ObservationNode(id = camId + "selector_text", text = "Camera"),
        ObservationNode(id = camId + "selector_text", text = "Video"),
    )

    private fun cameraVideo() = screen(
        cam,
        ObservationNode(id = camId + "preview_content"),
        ObservationNode(
            ref = "shutter",
            type = BUTTON,
            id = camId + "shutter_button",
            description = "Shutter",
            clickable = true,
            bounds = listOf(0, 2022, 1080, 2337),
        ),
        ObservationNode(id = camId + "recording_time_rect"),
    )

    private fun cameraRecording() = screen(
        cam,
        ObservationNode(id = camId + "preview_content"),
        ObservationNode(
            ref = "shutter",
            type = BUTTON,
            id = camId + "shutter_button",
            description = "Shutter",
            clickable = true,
            bounds = listOf(0, 2022, 1080, 2337),
        ),
        ObservationNode(id = camId + "recording_time_rect"),
        ObservationNode(id = camId + "recording_time", text = "00:07"),
    )

    private fun AnchorDecisionPolicy.anchorOn(goal: String, observation: Observation): Decision = runBlocking {
        decide(DecisionInput(context = TurnContext(goal = goal), observation = observation, step = 0)).decision
    }

    @Test
    fun `camera photo and video missions drive the Pixel camera modes`() {
        val camera = AnchorCatalog.load(listOf("camera")).single()
        val launcher = screen("com.android.launcher", ObservationNode(text = "Home"))

        val photoGoal = "Take one photo."
        val photoMission = MissionParser.parse(camera, photoGoal)
        assertEquals("OK", photoMission.status, photoMission.reason)
        var now = 0L
        val photo = AnchorDecisionPolicy(photoGoal, listOf(camera), mission = photoMission, clock = { now })
        val launch = photo.anchorOn(photoGoal, launcher) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(cam, launch.action.app)
        val shotDecision = photo.anchorOn(photoGoal, cameraPhoto())
        assertTrue(shotDecision is Decision.Act, "reason=${photo.lastReason}")
        val shot = shotDecision as Decision.Act
        assertEquals("ui.tap", shot.action.kind)
        // The shutter declares tap_point [0.5, 0.5] of its bounds, so the action
        // carries point coordinates instead of the node ref.
        assertNull(shot.action.ref)
        assertEquals(540, shot.action.x)
        assertEquals(2179, shot.action.y)
        val shotWait = photo.anchorOn(photoGoal, cameraPhoto()) as Decision.Act
        assertEquals("ui.wait", shotWait.action.kind)
        assertEquals(1500, shotWait.action.timeoutMs)
        now += 1500
        val photoDone = photo.anchorOn(photoGoal, cameraPhoto()) as Decision.Say
        assertNull(photoDone.error)
        assertTrue(photoDone.answer.contains("Photo captured"), photoDone.answer)

        val videoGoal = "Take 7 seconds video."
        val videoMission = MissionParser.parse(camera, videoGoal)
        assertEquals("OK", videoMission.status, videoMission.reason)
        var videoNow = 0L
        val video = AnchorDecisionPolicy(videoGoal, listOf(camera), mission = videoMission, clock = { videoNow })
        assertEquals("ui.launch", (video.anchorOn(videoGoal, launcher) as Decision.Act).action.kind)
        val toggle = video.anchorOn(videoGoal, cameraPhoto()) as Decision.Act
        assertEquals("ui.tap", toggle.action.kind)
        assertEquals("mode-toggle", toggle.action.ref)
        val pick = video.anchorOn(videoGoal, cameraModeList()) as Decision.Act
        assertEquals("ui.tap", pick.action.kind)
        assertEquals("video-row", pick.action.ref)
        val switchWait = video.anchorOn(videoGoal, cameraVideo()) as Decision.Act
        assertEquals("ui.wait", switchWait.action.kind)
        assertEquals(4000, switchWait.action.timeoutMs)
        videoNow += 4000
        val start = video.anchorOn(videoGoal, cameraVideo()) as Decision.Act
        assertEquals("ui.tap", start.action.kind)
        assertNull(start.action.ref)
        assertEquals(540, start.action.x)
        assertEquals(2179, start.action.y)
        val recordWait = video.anchorOn(videoGoal, cameraRecording()) as Decision.Act
        assertEquals("ui.wait", recordWait.action.kind)
        assertEquals(7000, recordWait.action.timeoutMs)
        videoNow += 7000
        val stop = video.anchorOn(videoGoal, cameraRecording()) as Decision.Act
        assertEquals("ui.tap", stop.action.kind)
        assertNull(stop.action.ref)
        assertEquals(540, stop.action.x)
        assertEquals(2179, stop.action.y)
        val stopWait = video.anchorOn(videoGoal, cameraVideo()) as Decision.Act
        assertEquals("ui.wait", stopWait.action.kind)
        assertEquals(2500, stopWait.action.timeoutMs)
        videoNow += 2500
        val videoDone = video.anchorOn(videoGoal, cameraVideo()) as Decision.Say
        assertNull(videoDone.error)
        assertTrue(videoDone.answer.contains("Video captured"), videoDone.answer)
    }

    private val markor = "net.gsantner.markor"
    private val markorId = "net.gsantner.markor:id/"

    private fun markorFiles() = screen(
        markor,
        ObservationNode(text = "Markor"),
        ObservationNode(
            ref = "fab",
            type = "ImageButton",
            id = markorId + "fab_add_new_item",
            description = "Create a new file or folder",
            clickable = true,
            bounds = listOf(891, 2001, 1038, 2148),
        ),
        ObservationNode(id = markorId + "ui__filesystem_dialog__list"),
        ObservationNode(id = markorId + "nav_notebook"),
    )

    private fun markorDialog(
        name: String = "my_note",
        focused: Boolean = false,
        ext: String = ".md",
        extFocused: Boolean = false,
    ) = screen(
        markor,
        ObservationNode(
            ref = "name",
            type = EDIT,
            id = markorId + "new_file_dialog__name",
            text = name,
            clickable = true,
            focused = focused,
            bounds = listOf(84, 498, 663, 606),
        ),
        ObservationNode(
            ref = "ext",
            type = EDIT,
            id = markorId + "new_file_dialog__ext",
            text = ext,
            clickable = true,
            focused = extFocused,
            bounds = listOf(663, 498, 912, 606),
        ),
        ObservationNode(
            ref = "folder",
            type = BUTTON,
            id = "android:id/button3",
            text = "FOLDER",
            clickable = true,
            bounds = listOf(74, 1451, 269, 1593),
        ),
        ObservationNode(
            ref = "ok",
            type = BUTTON,
            id = "android:id/button1",
            text = "OK",
            clickable = true,
            bounds = listOf(838, 1451, 1006, 1593),
        ),
    )

    private fun markorEditor(name: String, text: String = "") = screen(
        markor,
        ObservationNode(
            ref = "title",
            id = markorId + "note__activity__text_note_title",
            text = name,
        ),
        ObservationNode(
            ref = "save",
            type = "TextView",
            id = markorId + "action_save",
            description = "Save",
            clickable = true,
            bounds = listOf(765, 138, 870, 264),
        ),
        ObservationNode(
            ref = "editor",
            type = EDIT,
            id = markorId + "document__fragment__edit__highlighting_editor",
            text = text,
            focused = true,
            bounds = listOf(0, 275, 1080, 1396),
        ),
    )

    @Test
    fun `markor create-folder mission names and creates the folder`() {
        val anchor = AnchorCatalog.load(listOf("markor")).single()
        val goal = "Create a new folder in Markor named WorkNotes."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(markor, launch.action.app)

        val open = policy.anchorOn(goal, markorFiles()) as Decision.Act
        assertEquals("ui.tap", open.action.kind)
        assertEquals("fab", open.action.ref)

        val focus = policy.anchorOn(goal, markorDialog()) as Decision.Act
        assertEquals("ui.tap", focus.action.kind)
        assertEquals("name", focus.action.ref)

        val type = policy.anchorOn(goal, markorDialog(focused = true)) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals("WorkNotes", type.action.text)

        val create = policy.anchorOn(goal, markorDialog(name = "WorkNotes", focused = true)) as Decision.Act
        assertEquals("ui.tap", create.action.kind)
        assertEquals("folder", create.action.ref)

        val done = policy.anchorOn(goal, markorFilesWithFolder("WorkNotes")) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("Folder created"), done.answer)
    }

    @Test
    fun `markor create-note mission sets the extension, types the text and saves`() {
        val anchor = AnchorCatalog.load(listOf("markor")).single()
        val cases = listOf(
            Pair(
                "Create a new note in Markor named lunch.md with the following text: soup",
                Pair(".md", "soup"),
            ),
            Pair(
                "Create a new note in Markor named todo.txt with the following text: Milk, bread.",
                Pair(".txt", "Milk, bread."),
            ),
        )
        for ((goal, expected) in cases) {
            val parsed = MissionParser.parse(anchor, goal)
            assertEquals("OK", parsed.status, parsed.reason)
            val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
            assertEquals(
                "ui.launch",
                (policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act)
                    .action.kind,
            )
            assertEquals("fab", (policy.anchorOn(goal, markorFiles()) as Decision.Act).action.ref)
            val name = parsed.variables["name"].orEmpty()
            val afterOpen = policy.anchorOn(goal, markorDialog(focused = true))
            val nameTyped = if ((afterOpen as? Decision.Act)?.action?.kind == "ui.observe") {
                // Expected s2 but the live dialog already focuses Name (s3): one settle look.
                policy.anchorOn(goal, markorDialog(focused = true)) as Decision.Act
            } else {
                afterOpen as Decision.Act
            }
            assertEquals("ui.type", nameTyped.action.kind)
            assertEquals(name, nameTyped.action.text)
            val focusExt = policy.anchorOn(goal, markorDialog(name = name, focused = true)) as Decision.Act
            assertEquals("ui.tap", focusExt.action.kind)
            assertEquals("ext", focusExt.action.ref)
            val extTyped =
                (policy.anchorOn(goal, markorDialog(name = name, extFocused = true)) as Decision.Act)
            assertEquals("ui.type", extTyped.action.kind)
            assertEquals(expected.first, extTyped.action.text)
            val ok = policy.anchorOn(
                goal,
                markorDialog(name = name, ext = expected.first, extFocused = true),
            ) as Decision.Act
            assertEquals("ui.tap", ok.action.kind)
            assertEquals("ok", ok.action.ref)
            val textTyped = (policy.anchorOn(goal, markorEditor(name)) as Decision.Act)
            assertEquals("ui.type", textTyped.action.kind)
            assertEquals(expected.second, textTyped.action.text)
            val save = policy.anchorOn(goal, markorEditor(name, expected.second)) as Decision.Act
            assertEquals("ui.tap", save.action.kind)
            assertEquals("save", save.action.ref)
            val done = policy.anchorOn(goal, markorEditor(name, expected.second)) as Decision.Say
            assertNull(done.error)
            assertTrue(done.answer.contains("Note saved"), done.answer)
        }
    }

    private fun markorListWithNote(name: String) = screen(
        markor,
        ObservationNode(text = "Markor"),
        ObservationNode(
            ref = "fab",
            type = "ImageButton",
            id = markorId + "fab_add_new_item",
            description = "Create a new file or folder",
            clickable = true,
            bounds = listOf(891, 2001, 1038, 2148),
        ),
        ObservationNode(id = markorId + "ui__filesystem_dialog__list"),
        ObservationNode(id = markorId + "nav_notebook"),
        ObservationNode(
            ref = "row",
            type = "LinearLayout",
            id = markorId + "opoc_filesystem_item__root",
            description = "File $name ",
            clickable = true,
            bounds = listOf(0, 563, 1080, 683),
            children = listOf(
                ObservationNode(
                    ref = "title",
                    type = "TextView",
                    id = markorId + "opoc_filesystem_item__title",
                    text = name,
                ),
            ),
        ),
    )

    private fun markorFilesWithFolder(name: String) = screen(
        markor,
        ObservationNode(text = "Markor"),
        ObservationNode(
            ref = "fab",
            type = "ImageButton",
            id = markorId + "fab_add_new_item",
            description = "Create a new file or folder",
            clickable = true,
            bounds = listOf(891, 2001, 1038, 2148),
        ),
        ObservationNode(id = markorId + "ui__filesystem_dialog__list"),
        ObservationNode(id = markorId + "nav_notebook"),
        ObservationNode(
            ref = "folder-row",
            type = "LinearLayout",
            id = markorId + "opoc_filesystem_item__root",
            description = "Folder $name ",
            clickable = true,
            bounds = listOf(0, 563, 1080, 683),
            children = listOf(
                ObservationNode(
                    ref = "folder-title",
                    type = "TextView",
                    id = markorId + "opoc_filesystem_item__title",
                    text = name,
                ),
            ),
        ),
    )

    private fun markorListWithDecoy(decoy: String) = screen(
        markor,
        ObservationNode(text = "Markor"),
        ObservationNode(
            ref = "fab",
            type = "ImageButton",
            id = markorId + "fab_add_new_item",
            description = "Create a new file or folder",
            clickable = true,
            bounds = listOf(891, 2001, 1038, 2148),
        ),
        ObservationNode(id = markorId + "ui__filesystem_dialog__list"),
        ObservationNode(id = markorId + "nav_notebook"),
        ObservationNode(
            ref = "decoy-row",
            type = "LinearLayout",
            id = markorId + "opoc_filesystem_item__root",
            description = "File $decoy ",
            clickable = true,
            bounds = listOf(0, 563, 1080, 683),
            children = listOf(
                ObservationNode(
                    ref = "decoy-title",
                    type = "TextView",
                    id = markorId + "opoc_filesystem_item__title",
                    text = decoy,
                ),
            ),
        ),
    )

    private fun markorSelected(name: String) = screen(
        markor,
        ObservationNode(
            ref = "delete",
            type = "TextView",
            id = markorId + "action_delete_selected_items",
            description = "Delete",
            clickable = true,
            bounds = listOf(870, 138, 975, 264),
        ),
        ObservationNode(
            ref = "rename",
            type = "TextView",
            id = markorId + "action_rename_selected_item",
            description = "Rename",
            clickable = true,
            bounds = listOf(660, 138, 765, 264),
        ),
        ObservationNode(
            ref = "favourite",
            type = "TextView",
            id = markorId + "action_favourite",
            description = "Favourite",
            clickable = true,
            bounds = listOf(555, 138, 660, 264),
        ),
        ObservationNode(
            ref = "more",
            type = "ImageView",
            description = "More options",
            clickable = true,
            bounds = listOf(975, 138, 1080, 264),
        ),
        // The target row is still listed under the selection toolbar; s9's
        // higher priority must keep the selection state in charge.
        ObservationNode(
            ref = "row",
            type = "LinearLayout",
            id = markorId + "opoc_filesystem_item__root",
            description = "File $name ",
            clickable = true,
            bounds = listOf(0, 563, 1080, 683),
            children = listOf(
                ObservationNode(
                    ref = "title",
                    type = "TextView",
                    id = markorId + "opoc_filesystem_item__title",
                    text = name,
                ),
            ),
        ),
    )

    private fun markorConfirmDelete(name: String) = screen(
        markor,
        ObservationNode(
            type = "TextView",
            id = markorId + "alertTitle",
            text = "Confirm Delete",
        ),
        ObservationNode(
            type = "TextView",
            id = "android:id/message",
            text = "Do you really want to delete this Document?\n/storage/emulated/0/Documents/Markor/$name",
        ),
        ObservationNode(
            ref = "ok",
            type = BUTTON,
            id = "android:id/button1",
            text = "OK",
            clickable = true,
            bounds = listOf(718, 1406, 886, 1548),
        ),
        ObservationNode(
            type = BUTTON,
            id = "android:id/button2",
            text = "CANCEL",
            clickable = true,
            bounds = listOf(516, 1406, 718, 1548),
        ),
    )

    @Test
    fun `markor delete-note mission long-presses the note and confirms`() {
        val anchor = AnchorCatalog.load(listOf("markor")).single()
        val goal = "Delete the note in Markor named bold_king_edited."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val store = AnchorApprovalStore()
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, approvals = store)
        assertEquals(
            "ui.launch",
            (
                policy.anchorOn(
                    goal,
                    screen("com.android.launcher", ObservationNode(text = "Home")),
                ) as Decision.Act
                ).action.kind,
        )
        // A decoy whose name contains the target is not the target; the hidden
        // target row keeps the anchor scrolling until the exact title shows.
        val scroll = policy.anchorOn(
            goal,
            markorListWithDecoy("2023_04_18_bold_king_edited.md"),
        ) as Decision.Act
        assertEquals("ui.swipe", scroll.action.kind)
        val afterScroll = policy.anchorOn(goal, markorListWithNote("bold_king_edited"))
        val pick = if ((afterScroll as? Decision.Act)?.action?.kind == "ui.observe") {
            policy.anchorOn(goal, markorListWithNote("bold_king_edited")) as Decision.Act
        } else {
            afterScroll as Decision.Act
        }
        assertEquals("ui.longPress", pick.action.kind)
        assertEquals("row", pick.action.ref)
        val delete = policy.anchorOn(goal, markorSelected("bold_king_edited")) as Decision.Act
        assertEquals("ui.tap", delete.action.kind)
        assertEquals("delete", delete.action.ref)
        // Deleting is approval-gated: no tap until the person says yes.
        val confirm = policy.anchorOn(goal, markorConfirmDelete("bold_king_edited"))
        val ask = confirm as Decision.Ask
        assertTrue(ask.needsApproval)
        assertTrue(ask.answer.contains("Confirm Delete"), ask.answer)
        assertEquals(listOf("Yes, go ahead", "No, cancel"), ask.options)
        val resumed = AnchorDecisionPolicy("Yes, go ahead", listOf(anchor), approvals = store)
        val ok = resumed.anchorOn("Yes, go ahead", markorConfirmDelete("bold_king_edited")) as Decision.Act
        assertEquals("ui.tap", ok.action.kind)
        assertEquals("ok", ok.action.ref)
        val done = resumed.anchorOn("Yes, go ahead", markorFiles()) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("Note deleted"), done.answer)
    }

    private val clockPkg = "com.google.android.deskclock"
    private val clockId = "com.google.android.deskclock:id/"

    private fun clockHome() = screen(
        clockPkg,
        ObservationNode(id = clockId + "action_bar_title", text = "Clock"),
        ObservationNode(
            ref = "stopwatch-tab",
            type = "FrameLayout",
            id = clockId + "tab_menu_stopwatch",
            description = "Stopwatch",
            clickable = true,
            bounds = listOf(648, 2127, 864, 2337),
        ),
    )

    private fun clockPaused() = screen(
        clockPkg,
        ObservationNode(id = clockId + "action_bar_title", text = "Stopwatch"),
        ObservationNode(id = clockId + "stopwatch_time_wrapper"),
        ObservationNode(
            ref = "fab",
            type = BUTTON,
            id = clockId + "fab",
            description = "Start",
            clickable = true,
            bounds = listOf(414, 1833, 666, 2085),
        ),
    )

    private fun clockRunning() = screen(
        clockPkg,
        ObservationNode(id = clockId + "action_bar_title", text = "Stopwatch"),
        ObservationNode(id = clockId + "stopwatch_time_wrapper"),
        ObservationNode(
            ref = "fab",
            type = BUTTON,
            id = clockId + "fab",
            description = "Pause",
            clickable = true,
            bounds = listOf(414, 1833, 666, 2085),
        ),
        ObservationNode(description = "Lap", clickable = true),
    )

    @Test
    fun `clock stopwatch missions open the tab, start or pause`() {
        val anchor = AnchorCatalog.load(listOf("clock")).single()
        val launcher = screen("com.android.launcher", ObservationNode(text = "Home"))

        val runGoal = "Run the stopwatch."
        val runParsed = MissionParser.parse(anchor, runGoal)
        assertEquals("OK", runParsed.status, runParsed.reason)
        val run = AnchorDecisionPolicy(runGoal, listOf(anchor), mission = runParsed)
        assertEquals(
            "ui.launch",
            (run.anchorOn(runGoal, launcher) as Decision.Act).action.kind,
        )
        val tab = run.anchorOn(runGoal, clockHome()) as Decision.Act
        assertEquals("ui.tap", tab.action.kind)
        assertEquals("stopwatch-tab", tab.action.ref)
        val start = run.anchorOn(runGoal, clockPaused()) as Decision.Act
        assertEquals("ui.tap", start.action.kind)
        assertEquals("fab", start.action.ref)
        val running = run.anchorOn(runGoal, clockRunning()) as Decision.Say
        assertNull(running.error)
        assertTrue(running.answer.contains("Stopwatch running"), running.answer)

        val pauseGoal = "Pause the stopwatch."
        val pauseParsed = MissionParser.parse(anchor, pauseGoal)
        assertEquals("OK", pauseParsed.status, pauseParsed.reason)
        val pause = AnchorDecisionPolicy(pauseGoal, listOf(anchor), mission = pauseParsed)
        assertEquals("ui.launch", (pause.anchorOn(pauseGoal, launcher) as Decision.Act).action.kind)
        val pauseTab = pause.anchorOn(pauseGoal, clockHome()) as Decision.Act
        assertEquals("stopwatch-tab", pauseTab.action.ref)
        val paused = pause.anchorOn(pauseGoal, clockPaused()) as Decision.Say
        assertNull(paused.error)
        assertTrue(paused.answer.contains("Stopwatch paused"), paused.answer)
    }

    private val audioPkg = "com.dimowner.audiorecorder"
    private val audioId = "com.dimowner.audiorecorder:id/"

    private fun audioWelcome() = screen(
        audioPkg,
        ObservationNode(
            id = audioId + "txt_details",
            text = "Welcome to a simple and fast application",
        ),
        ObservationNode(
            ref = "get-started",
            type = BUTTON,
            id = audioId + "btn_action",
            text = "Get started",
            clickable = true,
            bounds = listOf(356, 2085, 723, 2211),
        ),
    )

    private fun audioSetup() = screen(
        audioPkg,
        ObservationNode(text = "Setup"),
        ObservationNode(
            ref = "apply",
            type = BUTTON,
            id = audioId + "btn_apply",
            text = "Apply",
            clickable = true,
            bounds = listOf(556, 2190, 1059, 2316),
        ),
        ObservationNode(id = audioId + "name_format"),
    )

    private fun audioMain() = screen(
        audioPkg,
        ObservationNode(id = audioId + "placeholder"),
        ObservationNode(
            ref = "record",
            type = "ImageButton",
            id = audioId + "btn_record",
            description = "Recording: %s",
            clickable = true,
            bounds = listOf(429, 2074, 650, 2295),
        ),
        ObservationNode(ref = "records", id = audioId + "btn_records_list", clickable = true),
        ObservationNode(ref = "settings", id = audioId + "btn_settings", clickable = true),
    )

    private fun audioPermissionAsk() = screen(
        "com.android.permissioncontroller",
        ObservationNode(id = "com.android.permissioncontroller:id/grant_dialog"),
        ObservationNode(
            id = "com.android.permissioncontroller:id/permission_message",
            text = "Allow Audio Recorder to send you notifications?",
        ),
        ObservationNode(
            ref = "deny",
            type = BUTTON,
            id = "com.android.permissioncontroller:id/permission_deny_button",
            text = "Don\u2019t allow",
            clickable = true,
            bounds = listOf(133, 1388, 947, 1535),
        ),
    )

    private fun audioRecording() = screen(
        audioPkg,
        ObservationNode(
            ref = "stop",
            type = "ImageButton",
            id = audioId + "btn_record_stop",
            clickable = true,
            bounds = listOf(671, 2113, 813, 2255),
        ),
        ObservationNode(ref = "delete", id = audioId + "btn_record_delete", clickable = true),
        ObservationNode(id = audioId + "txt_name", text = "Recording\u2026"),
        ObservationNode(id = audioId + "txt_record_info", text = "0.15 Mb, M4a, 44.1kHz"),
    )

    private fun audioSaveDialog(name: String = "Record-1") = screen(
        audioPkg,
        ObservationNode(id = audioId + "dialog_title", text = "New name"),
        ObservationNode(
            ref = "input",
            type = EDIT,
            id = audioId + "input_name",
            text = name,
            clickable = true,
            focused = true,
            bounds = listOf(123, 681, 957, 799),
        ),
        ObservationNode(
            ref = "save",
            type = BUTTON,
            id = audioId + "dialog_positive_btn",
            text = "Save",
            clickable = true,
            bounds = listOf(705, 936, 936, 1062),
        ),
    )

    private fun audioSaved(name: String = "Record-1") = screen(
        audioPkg,
        ObservationNode(id = audioId + "txt_name", text = name),
        ObservationNode(ref = "play", id = audioId + "btn_play", clickable = true),
        ObservationNode(
            ref = "record",
            id = audioId + "btn_record",
            clickable = true,
            bounds = listOf(429, 2074, 650, 2295),
        ),
        ObservationNode(id = audioId + "btn_records_list", clickable = true),
    )

    private fun markorListWithNotes(vararg names: String) = screen(
        markor,
        ObservationNode(text = "Markor"),
        ObservationNode(ref = "fab", type = "ImageButton", id = markorId + "fab_add_new_item"),
        ObservationNode(id = markorId + "ui__filesystem_dialog__list"),
        ObservationNode(id = markorId + "nav_notebook"),
        *names.mapIndexed { index, name ->
            ObservationNode(
                ref = if (index == 0) "first-row" else "row-$index",
                type = "LinearLayout",
                id = markorId + "opoc_filesystem_item__root",
                description = "File $name 10/15/2023, 15:34",
                clickable = true,
                bounds = listOf(0, 563 + index * 144, 1080, 683 + index * 144),
                children = listOf(
                    ObservationNode(
                        type = "TextView",
                        id = markorId + "opoc_filesystem_item__title",
                        text = name,
                    ),
                ),
            )
        }.toTypedArray(),
    )

    @Test
    fun `markor delete-all loops approval-gated deletes until no notes remain`() {
        val anchor = AnchorCatalog.load(listOf("markor")).single()
        val goal = "Delete all my notes in Markor."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val store = AnchorApprovalStore()
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, approvals = store)
        assertEquals(
            "ui.launch",
            (
                policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
                ).action.kind,
        )
        val firstList = markorListWithNotes("first_note.md", "second_note.md")
        val pick = policy.anchorOn(goal, firstList) as Decision.Act
        assertEquals("ui.longPress", pick.action.kind)
        assertEquals("first-row", pick.action.ref)
        val delete = policy.anchorOn(goal, markorSelected("first_note.md")) as Decision.Act
        assertEquals("delete", delete.action.ref)
        val ask = policy.anchorOn(goal, markorConfirmDelete("first_note.md")) as Decision.Ask
        assertTrue(ask.needsApproval)
        assertTrue(ask.answer.contains("Confirm Delete"), ask.answer)
        val resumed = AnchorDecisionPolicy("Yes, go ahead", listOf(anchor), approvals = store)
        val ok = resumed.anchorOn("Yes, go ahead", markorConfirmDelete("first_note.md")) as Decision.Act
        assertEquals("ok", ok.action.ref)
        // One note remains: the same loop picks it and asks again.
        val secondList = markorListWithNotes("second_note.md")
        val pickAgain = resumed.anchorOn("Yes, go ahead", secondList) as Decision.Act
        assertEquals("ui.longPress", pickAgain.action.kind)
        assertEquals("first-row", pickAgain.action.ref)
        assertEquals(
            "delete",
            (resumed.anchorOn("Yes, go ahead", markorSelected("second_note.md")) as Decision.Act).action.ref,
        )
        val askAgain = resumed.anchorOn("Yes, go ahead", markorConfirmDelete("second_note.md")) as Decision.Ask
        assertTrue(askAgain.needsApproval)
        val resumedAgain = AnchorDecisionPolicy("Yes, go ahead", listOf(anchor), approvals = store)
        val okAgain = resumedAgain.anchorOn("Yes, go ahead", markorConfirmDelete("second_note.md")) as Decision.Act
        assertEquals("ok", okAgain.action.ref)
        // The expected next state was s15 while the last delete emptied the
        // list (s16): one settling observe, then the terminal.
        val settled = resumedAgain.anchorOn("Yes, go ahead", markorFiles())
        val done = if ((settled as? Decision.Act)?.action?.kind == "ui.observe") {
            resumedAgain.anchorOn("Yes, go ahead", markorFiles()) as Decision.Say
        } else {
            settled as Decision.Say
        }
        assertNull(done.error)
        assertTrue(done.answer.contains("no note rows remain"), done.answer)
    }

    @Test
    fun `markor delete-newest picks the first note row and asks approval once`() {
        val anchor = AnchorCatalog.load(listOf("markor")).single()
        val goal = "Delete the newest note in Markor."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val store = AnchorApprovalStore()
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, approvals = store)
        assertEquals(
            "ui.launch",
            (
                policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
                ).action.kind,
        )
        val pick = policy.anchorOn(goal, markorListWithNotes("newest.md", "older.md")) as Decision.Act
        assertEquals("ui.longPress", pick.action.kind)
        assertEquals("first-row", pick.action.ref)
        assertEquals(
            "delete",
            (policy.anchorOn(goal, markorSelected("newest.md")) as Decision.Act).action.ref,
        )
        val ask = policy.anchorOn(goal, markorConfirmDelete("newest.md")) as Decision.Ask
        assertTrue(ask.needsApproval)
        val resumed = AnchorDecisionPolicy("Yes, go ahead", listOf(anchor), approvals = store)
        val ok = resumed.anchorOn("Yes, go ahead", markorConfirmDelete("newest.md")) as Decision.Act
        assertEquals("ok", ok.action.ref)
        val done = resumed.anchorOn(
            "Yes, go ahead",
            markorListWithNotes("older.md"),
        ) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("newest note deleted"), done.answer)
    }

    private fun markorExistingEditor(base: String, text: String) = screen(
        markor,
        ObservationNode(
            ref = "editor",
            type = EDIT,
            id = markorId + "document__fragment__edit__highlighting_editor",
            text = text,
            clickable = true,
            focused = true,
        ),
        ObservationNode(
            ref = "save",
            type = "TextView",
            id = markorId + "action_save",
            description = "Save",
            clickable = true,
        ),
        ObservationNode(
            type = "TextView",
            id = markorId + "note__activity__text_note_title",
            text = base,
        ),
    )

    private fun markorRenameDialog(name: String) = screen(
        markor,
        ObservationNode(type = "TextView", id = markorId + "alertTitle", text = "Rename"),
        ObservationNode(id = markorId + "dialog_message"),
        ObservationNode(
            ref = "new-name",
            type = EDIT,
            id = markorId + "new_name",
            text = name,
            clickable = true,
            focused = true,
        ),
        ObservationNode(
            type = BUTTON,
            id = "android:id/button2",
            text = "CANCEL",
            clickable = true,
        ),
        ObservationNode(
            ref = "ok",
            type = BUTTON,
            id = "android:id/button1",
            text = "OK",
            clickable = true,
        ),
    )

    @Test
    fun `markor change-content replaces the note, saves, and renames it`() {
        val anchor = AnchorCatalog.load(listOf("markor")).single()
        val goal = "Update the content of strong_jacket_h1hZ.txt to \"inNqu8UNNtyXBHCZpYp7\" in Markor " +
            "and change its name to lively_fox_2023_03_22.md."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        assertEquals(
            "ui.launch",
            (
                policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
                ).action.kind,
        )
        val open = policy.anchorOn(goal, markorListWithNotes("strong_jacket_h1hZ.txt", "noise.md")) as Decision.Act
        assertEquals("ui.tap", open.action.kind)
        assertEquals("first-row", open.action.ref)
        val typeContent = policy.anchorOn(
            goal,
            markorExistingEditor("strong_jacket_h1hZ", "oldcontent"),
        ) as Decision.Act
        assertEquals("ui.type", typeContent.action.kind)
        assertEquals("inNqu8UNNtyXBHCZpYp7", typeContent.action.text)
        val save = policy.anchorOn(
            goal,
            markorExistingEditor("strong_jacket_h1hZ", "inNqu8UNNtyXBHCZpYp7"),
        ) as Decision.Act
        assertEquals("save", save.action.ref)
        // Save leaves the same editor on screen; Back returns to the list.
        assertEquals(
            "ui.back",
            (
                policy.anchorOn(
                    goal,
                    markorExistingEditor("strong_jacket_h1hZ", "inNqu8UNNtyXBHCZpYp7"),
                ) as Decision.Act
                ).action.kind,
        )
        val reload = policy.anchorOn(goal, markorListWithNotes("strong_jacket_h1hZ.txt", "noise.md")) as Decision.Act
        assertEquals("ui.longPress", reload.action.kind)
        assertEquals("first-row", reload.action.ref)
        val rename = policy.anchorOn(goal, markorSelected("strong_jacket_h1hZ.txt")) as Decision.Act
        assertEquals("rename", rename.action.ref)
        val typeName = policy.anchorOn(
            goal,
            markorRenameDialog("strong_jacket_h1hZ.txt"),
        ) as Decision.Act
        assertEquals("ui.type", typeName.action.kind)
        assertEquals("lively_fox_2023_03_22.md", typeName.action.text)
        val ok = policy.anchorOn(
            goal,
            markorRenameDialog("lively_fox_2023_03_22.md"),
        ) as Decision.Act
        assertEquals("ok", ok.action.ref)
        val done = policy.anchorOn(
            goal,
            markorListWithNotes("lively_fox_2023_03_22.md", "noise.md"),
        ) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("renamed note"), done.answer)
    }

    @Test
    fun `markor add-header prepends the header to the visible note text and renames`() {
        val anchor = AnchorCatalog.load(listOf("markor")).single()
        val goal = "Update the Markor note 2023_08_10_neat_wolf.txt by adding the following text, along with a " +
            "new blank line before the existing content: \"RnI8sP34yDzJQbvkfplR\", and rename it to " +
            "busy_wolf_2023_07_23.txt."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        assertEquals(
            "ui.launch",
            (
                policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
                ).action.kind,
        )
        val open = policy.anchorOn(
            goal,
            markorListWithNotes("2023_08_10_neat_wolf.txt", "noise.md"),
        ) as Decision.Act
        assertEquals("ui.tap", open.action.kind)
        val old = "Weekend plans: Hiking trip to Blue Mountain.\n"
        val type = policy.anchorOn(
            goal,
            markorExistingEditor("2023_08_10_neat_wolf", old),
        ) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals("RnI8sP34yDzJQbvkfplR\n\n$old", type.action.text)
        val prepended = "RnI8sP34yDzJQbvkfplR\n\n$old"
        val save = policy.anchorOn(
            goal,
            markorExistingEditor("2023_08_10_neat_wolf", prepended),
        ) as Decision.Act
        assertEquals("save", save.action.ref)
        assertEquals(
            "ui.back",
            (
                policy.anchorOn(
                    goal,
                    markorExistingEditor("2023_08_10_neat_wolf", prepended),
                ) as Decision.Act
                ).action.kind,
        )
        val reload = policy.anchorOn(
            goal,
            markorListWithNotes("2023_08_10_neat_wolf.txt", "noise.md"),
        ) as Decision.Act
        assertEquals("ui.longPress", reload.action.kind)
        assertEquals(
            "rename",
            (policy.anchorOn(
                goal,
                markorSelected("2023_08_10_neat_wolf.txt"),
            ) as Decision.Act).action.ref,
        )
        val typeName = policy.anchorOn(
            goal,
            markorRenameDialog("2023_08_10_neat_wolf.txt"),
        ) as Decision.Act
        assertEquals("busy_wolf_2023_07_23.txt", typeName.action.text)
        val ok = policy.anchorOn(
            goal,
            markorRenameDialog("busy_wolf_2023_07_23.txt"),
        ) as Decision.Act
        assertEquals("ok", ok.action.ref)
        val done = policy.anchorOn(
            goal,
            markorListWithNotes("busy_wolf_2023_07_23.txt", "noise.md"),
        ) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("renamed note"), done.answer)
    }

    @Test
    fun `markor edit-note edits top bottom or replaces and saves`() {
        val anchor = AnchorCatalog.load(listOf("markor")).single()
        val old = "Actions speak louder than words.\n"
        val cases = listOf(
            Triple(
                "Edit note_SiFbv.txt in Markor. Add to the top of the note Hello, World!",
                "Hello, World!\n$old",
                "Hello, World!\n$old",
            ),
            Triple(
                "Edit note_X36Lr.txt in Markor. Add to the bottom of the note It's a bird, it's a plane.",
                "$old\nIt's a bird, it's a plane.",
                "$old\nIt's a bird, it's a plane.",
            ),
            Triple(
                "Edit note_X36Lr.txt in Markor. Replace the text with New content.",
                "New content.",
                "New content.",
            ),
        )
        for ((goal, expectedType, typedText) in cases) {
            val parsed = MissionParser.parse(anchor, goal)
            assertEquals("OK", parsed.status, parsed.reason)
            val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
            assertEquals(
                "ui.launch",
                (
                    policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
                    ).action.kind,
            )
            val fileName = if (goal.contains("SiFbv")) "note_SiFbv.txt" else "note_X36Lr.txt"
            val base = fileName.removeSuffix(".txt")
            val open = policy.anchorOn(goal, markorListWithNotes(fileName, "noise.md")) as Decision.Act
            assertEquals("ui.tap", open.action.kind)
            val type = policy.anchorOn(goal, markorExistingEditor(base, old)) as Decision.Act
            assertEquals("ui.type", type.action.kind)
            assertEquals(expectedType, type.action.text)
            val save = policy.anchorOn(goal, markorExistingEditor(base, typedText)) as Decision.Act
            assertEquals("save", save.action.ref)
            val done = policy.anchorOn(goal, markorExistingEditor(base, typedText)) as Decision.Say
            assertNull(done.error, goal)
            assertTrue(done.answer.contains("Note editor"), "$goal answer=${done.answer}")
        }
    }

    private fun markorPastePopup() = screen(
        markor,
        ObservationNode(
            ref = "paste",
            type = "LinearLayout",
            description = "Paste",
            clickable = true,
        ),
    )

    @Test
    fun `markor clipboard note creates the file, pastes, and saves`() {
        val anchor = AnchorCatalog.load(listOf("markor")).single()
        val goal = "Create a note in Markor named 2023_09_08_active_umbrella.txt. " +
            "Perform a paste operation in the note and save the note."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        assertEquals(
            "ui.launch",
            (
                policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
                ).action.kind,
        )
        assertEquals("fab", (policy.anchorOn(goal, markorFiles()) as Decision.Act).action.ref)
        val name = parsed.variables["name"].orEmpty()
        val focus = policy.anchorOn(goal, markorDialog()) as Decision.Act
        assertEquals("name", focus.action.ref)
        val typeName = policy.anchorOn(goal, markorDialog(focused = true)) as Decision.Act
        assertEquals("ui.type", typeName.action.kind)
        assertEquals(name, typeName.action.text)
        val focusExt = policy.anchorOn(goal, markorDialog(name = name, focused = true)) as Decision.Act
        assertEquals("ext", focusExt.action.ref)
        val typeExt = policy.anchorOn(goal, markorDialog(name = name, extFocused = true)) as Decision.Act
        assertEquals(".txt", typeExt.action.text)
        val ok = policy.anchorOn(
            goal,
            markorDialog(name = name, ext = ".txt", extFocused = true),
        ) as Decision.Act
        assertEquals("ok", ok.action.ref)
        val longPress = policy.anchorOn(goal, markorEditor(name)) as Decision.Act
        assertEquals("ui.longPress", longPress.action.kind)
        assertEquals("editor", longPress.action.ref)
        val paste = policy.anchorOn(goal, markorPastePopup()) as Decision.Act
        assertEquals("ui.tap", paste.action.kind)
        assertEquals("paste", paste.action.ref)
        val save = policy.anchorOn(goal, markorEditor(name, "ILRmaKdNIH")) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("save", save.action.ref)
        val done = policy.anchorOn(goal, markorEditor(name, "ILRmaKdNIH")) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("clipboard note saved"), done.answer)
    }

    private fun markorFolderRow(ref: String, name: String) = ObservationNode(
        ref = ref,
        type = "LinearLayout",
        id = markorId + "opoc_filesystem_item__root",
        description = "Folder $name ",
        clickable = true,
        bounds = listOf(0, 563, 1080, 683),
        children = listOf(
            ObservationNode(type = "TextView", id = markorId + "opoc_filesystem_item__title", text = name),
        ),
    )

    private fun markorRootFolders(source: String, destination: String) = screen(
        markor,
        ObservationNode(text = "Markor"),
        ObservationNode(ref = "fab", type = "ImageButton", id = markorId + "fab_add_new_item"),
        ObservationNode(id = markorId + "ui__filesystem_dialog__list"),
        ObservationNode(id = markorId + "nav_notebook"),
        markorFolderRow("source-folder", source),
        markorFolderRow("dest-folder", destination),
    )

    private fun markorFolderList(folder: String, target: String?, decoy: String? = null) = screen(
        markor,
        ObservationNode(ref = "fab", type = "ImageButton", id = markorId + "fab_add_new_item"),
        ObservationNode(id = markorId + "ui__filesystem_dialog__list"),
        ObservationNode(id = markorId + "nav_notebook"),
        ObservationNode(type = "TextView", text = "> $folder"),
        *if (target == null) emptyArray() else arrayOf(
            ObservationNode(
                ref = "file-row",
                type = "LinearLayout",
                id = markorId + "opoc_filesystem_item__root",
                description = "File $target 10/15/2023, 15:35",
                clickable = true,
                bounds = listOf(0, 707, 1080, 827),
                children = listOf(
                    ObservationNode(
                        type = "TextView",
                        id = markorId + "opoc_filesystem_item__title",
                        text = target,
                    ),
                ),
            ),
        ),
        *if (decoy == null) emptyArray() else arrayOf(
            ObservationNode(
                ref = "decoy-row",
                type = "LinearLayout",
                id = markorId + "opoc_filesystem_item__root",
                description = "File $decoy 10/15/2023, 15:34",
                clickable = true,
                bounds = listOf(0, 419, 1080, 539),
                children = listOf(
                    ObservationNode(
                        type = "TextView",
                        id = markorId + "opoc_filesystem_item__title",
                        text = decoy,
                    ),
                ),
            ),
        ),
    )

    private fun markorSelectionMenu() = screen(
        markor,
        ObservationNode(
            ref = "move-item",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(type = "TextView", id = markorId + "title", text = "Move")),
        ),
        ObservationNode(
            ref = "copy-item",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(type = "TextView", id = markorId + "title", text = "Copy")),
        ),
    )

    private fun markorMoveDialog(title: String, rows: List<Pair<String, String>>) = screen(
        markor,
        ObservationNode(id = markorId + "ui__filesystem_dialog__root"),
        ObservationNode(type = "TextView", id = markorId + "ui__filesystem_dialog__title", text = title),
        ObservationNode(id = markorId + "ui__filesystem_dialog__list"),
        *rows.map { (ref, name) ->
            ObservationNode(
                ref = ref,
                type = "LinearLayout",
                id = markorId + "opoc_filesystem_item__root",
                description = "Folder $name ",
                clickable = true,
                children = listOf(
                    ObservationNode(type = "TextView", id = markorId + "opoc_filesystem_item__title", text = name),
                ),
            )
        }.toTypedArray(),
        ObservationNode(
            ref = "cancel",
            type = "Button",
            id = markorId + "ui__filesystem_dialog__button_cancel",
            text = "CANCEL",
            clickable = true,
        ),
        ObservationNode(
            ref = "ok",
            type = "Button",
            id = markorId + "ui__filesystem_dialog__button_ok",
            text = "SELECT THIS FOLDER",
            clickable = true,
        ),
    )

    @Test
    fun `markor move-note reveals the exact row, uses the Move dialog, and proves the destination`() {
        val anchor = AnchorCatalog.load(listOf("markor")).single()
        val goal = "In Markor, move the note shy_king_copy.md from StudyGuides to MeetingMinutes."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        assertEquals(
            "ui.launch",
            (
                policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
                ).action.kind,
        )
        assertEquals(
            "source-folder",
            (
                policy.anchorOn(goal, markorRootFolders("StudyGuides", "MeetingMinutes")) as Decision.Act
                ).action.ref,
        )
        // Decoy prefix row is rejected; the anchor scrolls to reveal the exact row.
        val noTarget = markorFolderList("StudyGuides", target = null, decoy = "BlJB_shy_king_copy.md")
        val afterOpen = policy.anchorOn(goal, noTarget)
        val scroll = if ((afterOpen as? Decision.Act)?.action?.kind == "ui.observe") {
            policy.anchorOn(goal, noTarget) as Decision.Act
        } else {
            afterOpen as Decision.Act
        }
        assertEquals("ui.swipe", scroll.action.kind)
        val revealed = markorFolderList(
            "StudyGuides",
            target = "shy_king_copy.md",
            decoy = "BlJB_shy_king_copy.md",
        )
        val afterSwipe = policy.anchorOn(goal, revealed)
        val select = if ((afterSwipe as? Decision.Act)?.action?.kind == "ui.observe") {
            policy.anchorOn(goal, revealed) as Decision.Act
        } else {
            afterSwipe as Decision.Act
        }
        assertEquals("ui.longPress", select.action.kind)
        assertEquals("file-row", select.action.ref)
        assertEquals("more", (policy.anchorOn(goal, markorSelected("shy_king_copy.md")) as Decision.Act).action.ref)
        assertEquals("move-item", (policy.anchorOn(goal, markorSelectionMenu()) as Decision.Act).action.ref)
        assertEquals(
            "up-row",
            (
                policy.anchorOn(
                    goal,
                    markorMoveDialog("Move \u2192 StudyGuides", listOf("up-row" to "..")),
                ) as Decision.Act
                ).action.ref,
        )
        assertEquals(
            "dest-folder",
            (
                policy.anchorOn(
                    goal,
                    markorMoveDialog(
                        "Move \u2192 markor",
                        listOf("up-row" to "..", "dest-folder" to "MeetingMinutes"),
                    ),
                ) as Decision.Act
                ).action.ref,
        )
        assertEquals(
            "ok",
            (
                policy.anchorOn(
                    goal,
                    markorMoveDialog("Move \u2192 MeetingMinutes", listOf("up-row" to "..")),
                ) as Decision.Act
                ).action.ref,
        )
        assertEquals(
            "ui.back",
            (
                policy.anchorOn(goal, markorFolderList("StudyGuides", target = null)) as Decision.Act
                ).action.kind,
        )
        val reopen = policy.anchorOn(goal, markorRootFolders("StudyGuides", "MeetingMinutes")) as Decision.Act
        assertEquals("dest-folder", reopen.action.ref)
        val done = policy.anchorOn(
            goal,
            markorFolderList("MeetingMinutes", target = "shy_king_copy.md"),
        ) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("Destination folder list"), done.answer)
    }

    private val simplePkg = "com.simplemobiletools.draw.pro"
    private val simpleId = simplePkg + ":id/"
    private val docsPkg = "com.google.android.documentsui"
    private val docsId = docsPkg + ":id/"

    private fun simpleEditor() = screen(
        simplePkg,
        ObservationNode(
            ref = "save-toolbar",
            type = "Button",
            id = simpleId + "menu_save",
            description = "Save",
            clickable = true,
        ),
        ObservationNode(type = "Button", id = simpleId + "clear", description = "Clear", clickable = true),
        ObservationNode(type = "Button", id = simpleId + "my_canvas", clickable = true),
    )

    private fun simpleSaveDialog(name: String, focused: Boolean, checkedExt: String) = screen(
        simplePkg,
        ObservationNode(type = "TextView", id = simpleId + "alertTitle", text = "Save as"),
        ObservationNode(
            ref = "filename",
            type = EDIT,
            id = simpleId + "save_image_filename",
            description = "filename",
            text = name,
            clickable = true,
            focused = focused,
        ),
        ObservationNode(
            ref = "radio-png",
            type = "RadioButton",
            id = simpleId + "save_image_radio_png",
            text = ".png",
            clickable = true,
            checked = checkedExt == "png",
        ),
        ObservationNode(
            ref = "radio-svg",
            type = "RadioButton",
            id = simpleId + "save_image_radio_svg",
            text = ".svg",
            clickable = true,
            checked = checkedExt == "svg",
        ),
        ObservationNode(
            ref = "radio-jpg",
            type = "RadioButton",
            id = simpleId + "save_image_radio_jpg",
            text = ".jpg",
            clickable = true,
            checked = checkedExt == "jpg",
        ),
        ObservationNode(type = BUTTON, id = "android:id/button2", text = "Cancel", clickable = true),
        ObservationNode(ref = "ok", type = BUTTON, id = "android:id/button1", text = "OK", clickable = true),
    )

    private fun docsRootsButton() = ObservationNode(
        ref = "roots",
        type = "Button",
        description = "Show roots",
        clickable = true,
        bounds = listOf(0, 128, 147, 254),
    )

    private fun docsSaveButton() = ObservationNode(
        ref = "save-picker",
        type = "Button",
        id = "android:id/button1",
        text = "SAVE",
        clickable = true,
    )

    private fun simplePickerFolder(header: String, file: String? = null) = screen(
        docsPkg,
        ObservationNode(id = docsId + "dir_list"),
        ObservationNode(id = docsId + "container_save"),
        ObservationNode(id = docsId + "header_title", text = header),
        docsRootsButton(),
        *if (file == null) emptyArray() else arrayOf(
            ObservationNode(type = "TextView", id = "android:id/title", text = file),
        ),
        docsSaveButton(),
    )

    private fun simplePickerRoots() = screen(
        docsPkg,
        ObservationNode(id = docsId + "drawer_roots"),
        ObservationNode(id = docsId + "roots_list"),
        ObservationNode(id = docsId + "container_save"),
        ObservationNode(
            ref = "storage-root",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = "android:id/title", text = "sdk_gphone64_x86_64")),
        ),
        docsSaveButton(),
    )

    private fun simplePickerStorage() = screen(
        docsPkg,
        ObservationNode(id = docsId + "dir_list"),
        ObservationNode(id = docsId + "container_save"),
        ObservationNode(id = docsId + "header_title", text = "Files on sdk_gphone64_x86_64"),
        ObservationNode(
            ref = "pictures-row",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = "android:id/title", text = "Pictures")),
        ),
        docsSaveButton(),
    )

    @Test
    fun `simple draw pro saves a named SVG drawing into Pictures`() {
        val anchor = AnchorCatalog.load(listOf("simpledrawpro")).single()
        val goal = "Create a new drawing in Simple Draw Pro. Name it sketch.svg. Save it in the " +
            "Pictures folder within the sdk_gphone_x86_64 storage area."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(simplePkg, launch.action.app)
        assertEquals("save-toolbar", (policy.anchorOn(goal, simpleEditor()) as Decision.Act).action.ref)
        val type = policy.anchorOn(goal, simpleSaveDialog("image_2023", focused = true, checkedExt = "png")) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals("sketch", type.action.text)
        val format = policy.anchorOn(
            goal,
            simpleSaveDialog("sketch", focused = true, checkedExt = "png"),
        ) as Decision.Act
        assertEquals("ui.tap", format.action.kind)
        assertEquals("radio-svg", format.action.ref)
        val ok = policy.anchorOn(
            goal,
            simpleSaveDialog("sketch", focused = false, checkedExt = "svg"),
        ) as Decision.Act
        assertEquals("ok", ok.action.ref)
        assertEquals("roots", (policy.anchorOn(goal, simplePickerFolder("Files in Downloads")) as Decision.Act).action.ref)
        assertEquals("storage-root", (policy.anchorOn(goal, simplePickerRoots()) as Decision.Act).action.ref)
        assertEquals("pictures-row", (policy.anchorOn(goal, simplePickerStorage()) as Decision.Act).action.ref)
        val save = policy.anchorOn(
            goal,
            simplePickerFolder("Files in Pictures", file = "sketch.svg"),
        ) as Decision.Act
        assertEquals("save-picker", save.action.ref)
        assertNotNull(save.then)
        assertTrue(save.then.orEmpty().contains("drawing saved"), save.then.orEmpty())
    }

    private val galleryPkg = "com.simplemobiletools.gallery.pro"
    private val galleryId = galleryPkg + ":id/"

    private fun galleryHome() = screen(
        galleryPkg,
        ObservationNode(id = galleryId + "directories_coordinator"),
        ObservationNode(
            ref = "dcim-row",
            type = "RelativeLayout",
            id = galleryId + "dir_holder",
            clickable = true,
            children = listOf(
                ObservationNode(id = galleryId + "dir_name", text = "DCIM"),
            ),
        ),
    )

    private fun galleryGrid(
        searchText: String,
        focused: Boolean = false,
        items: Int = 1,
        selected: Boolean = false,
    ) = screen(
        galleryPkg,
        ObservationNode(id = galleryId + "media_coordinator"),
        ObservationNode(id = galleryId + "media_grid"),
        ObservationNode(
            ref = "search",
            type = EDIT,
            id = galleryId + "top_toolbar_search",
            text = searchText,
            clickable = true,
            focused = focused,
        ),
        *Array(items) { index ->
            ObservationNode(
                ref = if (index == 0) "media-item" else "media-item-$index",
                type = "RelativeLayout",
                id = galleryId + "media_item_holder",
                clickable = true,
            )
        },
        *if (!selected) emptyArray() else arrayOf(
            ObservationNode(id = galleryId + "action_mode_bar"),
            ObservationNode(
                ref = "done",
                type = "ImageView",
                id = galleryId + "action_mode_close_button",
                description = "Done",
                clickable = true,
            ),
            ObservationNode(id = galleryId + "actionbar_title", text = "1 / 1"),
            ObservationNode(ref = "delete", type = "TextView", id = galleryId + "cab_delete", description = "Delete"),
            ObservationNode(ref = "share", type = "TextView", id = galleryId + "cab_share", description = "Share"),
            ObservationNode(ref = "more", type = "ImageView", description = "More options", clickable = true),
            ObservationNode(type = "ImageView", description = "More options", clickable = true),
        ),
    )

    private fun galleryOverflowMenu() = screen(
        galleryPkg,
        ObservationNode(
            ref = "copy-to",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = galleryId + "title", text = "Copy to")),
        ),
        ObservationNode(
            ref = "move-to",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = galleryId + "title", text = "Move to")),
        ),
    )

    private fun galleryDestinationDialog() = screen(
        galleryPkg,
        ObservationNode(type = "TextView", id = galleryId + "alertTitle", text = "Select destination"),
        ObservationNode(id = galleryId + "dir_holder", clickable = true),
        ObservationNode(ref = "other", type = BUTTON, id = "android:id/button3", text = "Other folder", clickable = true),
        ObservationNode(type = BUTTON, id = "android:id/button2", text = "Cancel", clickable = true),
        ObservationNode(type = BUTTON, id = "android:id/button1", text = "OK", clickable = true),
    )

    private fun galleryFolderPicker(
        insideDcim: Boolean = false,
        insideDownload: Boolean = false,
        rows: List<Pair<String, String>> = emptyList(),
    ) = screen(
        galleryPkg,
        ObservationNode(type = "TextView", id = galleryId + "alertTitle", text = "Select a folder"),
        ObservationNode(id = galleryId + "filepicker_breadcrumbs"),
        ObservationNode(
            ref = "internal-crumb",
            type = "TextView",
            id = galleryId + "breadcrumb_text",
            text = "Internal",
            clickable = true,
        ),
        *if (insideDcim) arrayOf(
            ObservationNode(id = galleryId + "breadcrumb_text", text = "> DCIM", clickable = true),
        ) else if (insideDownload) arrayOf(
            ObservationNode(id = galleryId + "breadcrumb_text", text = "> Download", clickable = true),
        ) else emptyArray(),
        ObservationNode(id = galleryId + "filepicker_list"),
        *rows.map { (ref, name) ->
            ObservationNode(
                ref = ref,
                type = "LinearLayout",
                id = galleryId + "list_item_holder",
                clickable = true,
                children = listOf(ObservationNode(id = galleryId + "list_item_name", text = name)),
            )
        }.toTypedArray(),
        ObservationNode(type = BUTTON, id = "android:id/button2", text = "Cancel", clickable = true),
        ObservationNode(ref = "ok", type = BUTTON, id = "android:id/button1", text = "OK", clickable = true),
    )

    @Test
    fun `simple gallery copies the searched DCIM file into Download`() {
        val anchor = AnchorCatalog.load(listOf("simplegallerypro")).single()
        val file = "receipt_2023_01_22_sure_frog.jpg"
        val goal = "In Simple Gallery Pro, copy $file in DCIM and save a copy with the same name in Download"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(galleryPkg, launch.action.app)
        assertEquals("dcim-row", (policy.anchorOn(goal, galleryHome()) as Decision.Act).action.ref)
        assertEquals(
            "search",
            (policy.anchorOn(goal, galleryGrid("Search in DCIM", items = 2)) as Decision.Act).action.ref,
        )
        val type = policy.anchorOn(
            goal,
            galleryGrid("Search in DCIM", focused = true, items = 2),
        ) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals(file, type.action.text)
        val select = policy.anchorOn(goal, galleryGrid(file, items = 1)) as Decision.Act
        assertEquals("ui.longPress", select.action.kind)
        assertEquals("media-item", select.action.ref)
        val more = policy.anchorOn(goal, galleryGrid(file, items = 1, selected = true)) as Decision.Act
        assertEquals("ui.tap", more.action.kind)
        assertEquals(1027, more.action.x)
        assertEquals(212, more.action.y)
        assertEquals(
            "copy-to",
            (policy.anchorOn(goal, galleryOverflowMenu()) as Decision.Act).action.ref,
        )
        assertEquals(
            "other",
            (policy.anchorOn(goal, galleryDestinationDialog()) as Decision.Act).action.ref,
        )
        assertEquals(
            "internal-crumb",
            (
                policy.anchorOn(
                    goal,
                    galleryFolderPicker(insideDcim = true),
                ) as Decision.Act
                ).action.ref,
        )
        assertEquals(
            "download-row",
            (
                policy.anchorOn(
                    goal,
                    galleryFolderPicker(rows = listOf("download-row" to "Download")),
                ) as Decision.Act
                ).action.ref,
        )
        assertEquals(
            "ok",
            (
                policy.anchorOn(
                    goal,
                    galleryFolderPicker(insideDownload = true),
                ) as Decision.Act
                ).action.ref,
        )
        val done = policy.anchorOn(
            goal,
            galleryGrid(file, items = 1, selected = true),
        ) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("copied to Download"), done.answer)
    }

    private val settingsPkg = "com.android.settings"

    private fun settingsHome() = screen(
        settingsPkg,
        ObservationNode(id = "settings_homepage_container"),
        ObservationNode(id = "homepage_title", text = "Settings"),
        ObservationNode(ref = "search", id = "com.android.settings:id/search_action_bar", clickable = true),
        ObservationNode(
            ref = "net-row",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = "android:id/title", text = "Network & internet")),
        ),
        ObservationNode(
            ref = "connected-row",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = "android:id/title", text = "Connected devices")),
        ),
    )

    private fun settingsNetwork() = screen(
        settingsPkg,
        ObservationNode(id = "android:id/action_bar"),
        ObservationNode(
            ref = "internet-row",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = "android:id/title", text = "Internet")),
        ),
        ObservationNode(type = "TextView", id = "android:id/title", text = "Airplane mode"),
    )

    private fun settingsWifiSwitch(checked: Boolean) = screen(
        settingsPkg,
        ObservationNode(id = "android:id/action_bar"),
        ObservationNode(type = "TextView", id = "android:id/title", text = "Wi-Fi"),
        ObservationNode(
            ref = "switch",
            type = "Switch",
            id = "android:id/switch_widget",
            checked = checked,
        ),
    )

    private fun settingsConnected() = screen(
        settingsPkg,
        ObservationNode(description = "Connected devices"),
        ObservationNode(
            ref = "prefs-row",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = "android:id/title", text = "Connection preferences")),
        ),
        ObservationNode(type = "TextView", id = "android:id/title", text = "Pair new device"),
    )

    private fun settingsConnPrefs() = screen(
        settingsPkg,
        ObservationNode(
            ref = "bt-row",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = "android:id/title", text = "Bluetooth")),
        ),
        ObservationNode(type = "TextView", id = "android:id/title", text = "Cast"),
        ObservationNode(type = "TextView", id = "android:id/title", text = "Nearby Share"),
    )

    private fun settingsBluetoothSwitch(checked: Boolean) = screen(
        settingsPkg,
        ObservationNode(type = "TextView", text = "Use Bluetooth"),
        ObservationNode(
            ref = "switch",
            type = "Switch",
            id = "android:id/switch_widget",
            checked = checked,
        ),
    )

    @Test
    fun `settings toggles wifi and bluetooth only when the switch differs from the goal`() {
        val anchor = AnchorCatalog.load(listOf("settings")).single()
        val cases = listOf(
            Quad("Turn wifi on.", true, true),
            Quad("Turn wifi off.", false, true),
            Quad("Turn bluetooth on.", true, false),
            Quad("Turn bluetooth off.", false, false),
        )
        val now = longArrayOf(0)
        fun settle(p: AnchorDecisionPolicy, goal: String, obs: Observation): Decision {
            var decision = p.anchorOn(goal, obs)
            var rounds = 0
            while (decision is Decision.Act && rounds++ < 4 &&
                (decision.action.kind == "ui.observe" || decision.action.kind == "ui.wait")
            ) {
                if (decision.action.kind == "ui.wait") now[0] += decision.action.timeoutMs.toLong()
                decision = p.anchorOn(goal, obs)
            }
            return decision
        }
        for ((goal, targetOn, wifi) in cases) {
            val parsed = MissionParser.parse(anchor, goal)
            assertEquals("OK", parsed.status, parsed.reason)
            val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, clock = { now[0] })
            assertEquals(
                "ui.launch",
                (
                    policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
                    ).action.kind,
            )
            val homeTap = policy.anchorOn(goal, settingsHome()) as Decision.Act
            assertEquals(if (wifi) "net-row" else "connected-row", homeTap.action.ref, goal)
            if (wifi) {
                assertEquals(
                    "internet-row",
                    (policy.anchorOn(goal, settingsNetwork()) as Decision.Act).action.ref,
                )
                val flip = settle(policy, goal, settingsWifiSwitch(checked = !targetOn)) as Decision.Act
                assertEquals("ui.tap", flip.action.kind, goal)
                assertEquals(965, flip.action.x, goal)
                assertEquals(889, flip.action.y, goal)
                val done = settle(policy, goal, settingsWifiSwitch(checked = targetOn)) as Decision.Say
                assertNull(done.error, goal)
                assertTrue(done.answer.contains(if (targetOn) "ON" else "OFF"), "$goal answer=${done.answer}")
            } else {
                assertEquals(
                    "prefs-row",
                    (policy.anchorOn(goal, settingsConnected()) as Decision.Act).action.ref,
                )
                assertEquals(
                    "bt-row",
                    (policy.anchorOn(goal, settingsConnPrefs()) as Decision.Act).action.ref,
                )
                val flip = settle(policy, goal, settingsBluetoothSwitch(checked = !targetOn)) as Decision.Act
                assertEquals("ui.tap", flip.action.kind, goal)
                assertEquals(912, flip.action.x, goal)
                assertEquals(738, flip.action.y, goal)
                val done = policy.anchorOn(goal, settingsBluetoothSwitch(checked = targetOn)) as Decision.Say
                assertNull(done.error, goal)
                assertTrue(done.answer.contains(if (targetOn) "ON" else "OFF"), "$goal answer=${done.answer}")
            }
            // Verify variant: already in the target state -> finish without tapping the switch.
            val verify = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, clock = { now[0] })
            verify.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home")))
            verify.anchorOn(goal, settingsHome())
            if (wifi) {
                verify.anchorOn(goal, settingsNetwork())
                val already = settle(verify, goal, settingsWifiSwitch(checked = targetOn))
                assertTrue(already is Decision.Say, "$goal verify=$already")
            } else {
                verify.anchorOn(goal, settingsConnected())
                verify.anchorOn(goal, settingsConnPrefs())
                val already = settle(verify, goal, settingsBluetoothSwitch(checked = targetOn))
                assertTrue(already is Decision.Say, "$goal verify=$already")
            }
        }
    }

    private data class Quad(val goal: String, val targetOn: Boolean, val wifi: Boolean)

    private val intelligencePkg = "com.google.android.settings.intelligence"
    private val systemUiPkg = "com.android.systemui"

    private fun settingsSearchOverlay(text: String = "", focused: Boolean = true) = screen(
        intelligencePkg,
        ObservationNode(
            ref = "search-field",
            type = EDIT,
            id = "open_search_view_edit_text",
            text = text,
            focused = focused,
            clickable = true,
        ),
    )

    private fun settingsSearchBrightness() = screen(
        intelligencePkg,
        ObservationNode(id = "open_search_view_edit_text", text = "brightness"),
        ObservationNode(
            ref = "brightness-row",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = "android:id/title", text = "Brightness level")),
        ),
    )

    private fun settingsDisplayPage() = screen(
        settingsPkg,
        ObservationNode(id = "android:id/action_bar"),
        ObservationNode(description = "Display"),
        ObservationNode(
            ref = "brightness-level-row",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = "android:id/title", text = "Brightness level")),
        ),
        ObservationNode(type = "TextView", id = "android:id/title", text = "Dark theme"),
    )

    private fun settingsBrightnessOverlay() = screen(
        systemUiPkg,
        ObservationNode(
            id = systemUiPkg + ":id/brightness_slider",
            description = "Display brightness",
        ),
        ObservationNode(
            type = "SeekBar",
            id = systemUiPkg + ":id/slider",
            description = "Display brightness",
        ),
    )

    @Test
    fun `settings brightness max and min swipe the SystemUI slider to the edge`() {
        val anchor = AnchorCatalog.load(listOf("settings")).single()
        for ((goal, max) in listOf(
            Pair("Turn brightness to the max value.", true),
            Pair("Turn brightness to the min value.", false),
        )) {
            val parsed = MissionParser.parse(anchor, goal)
            assertEquals("OK", parsed.status, parsed.reason)
            val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
            assertEquals(
                "ui.launch",
                (
                    policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
                    ).action.kind,
            )
            assertEquals("search", (policy.anchorOn(goal, settingsHome()) as Decision.Act).action.ref)
            val type = policy.anchorOn(goal, settingsSearchOverlay()) as Decision.Act
            assertEquals("ui.type", type.action.kind)
            assertEquals("brightness", type.action.text)
            assertEquals(
                "brightness-row",
                (
                    policy.anchorOn(goal, settingsSearchBrightness()) as Decision.Act
                    ).action.ref,
            )
            assertEquals(
                "brightness-level-row",
                (
                    policy.anchorOn(goal, settingsDisplayPage()) as Decision.Act
                    ).action.ref,
            )
            val swipe = policy.anchorOn(goal, settingsBrightnessOverlay()) as Decision.Act
            assertEquals("ui.swipe", swipe.action.kind)
            if (max) {
                assertEquals(60, swipe.action.x)
                assertEquals(212, swipe.action.y)
                assertEquals(1079, swipe.action.toX)
                assertEquals(212, swipe.action.toY)
                assertTrue(swipe.then.orEmpty().contains("max"), swipe.then.orEmpty())
            } else {
                assertEquals(1030, swipe.action.x)
                assertEquals(212, swipe.action.y)
                assertEquals(40, swipe.action.toX)
                assertEquals(212, swipe.action.toY)
                assertTrue(swipe.then.orEmpty().contains("min"), swipe.then.orEmpty())
            }
        }
    }

    @Test
    fun `settings turns wifi off then enables bluetooth through the back stack`() {
        val anchor = AnchorCatalog.load(listOf("settings")).single()
        val goal = "Turn off WiFi, then enable bluetooth"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        var now = 0L
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, clock = { now })
        fun advance(obs: Observation): Decision {
            var decision = policy.anchorOn(goal, obs)
            var rounds = 0
            while (decision is Decision.Act && rounds++ < 4 &&
                (decision.action.kind == "ui.observe" || decision.action.kind == "ui.wait")
            ) {
                if (decision.action.kind == "ui.wait") now += decision.action.timeoutMs.toLong()
                decision = policy.anchorOn(goal, obs)
            }
            return decision
        }
        assertEquals(
            "ui.launch",
            (
                policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
                ).action.kind,
        )
        assertEquals("net-row", (policy.anchorOn(goal, settingsHome()) as Decision.Act).action.ref)
        assertEquals("internet-row", (policy.anchorOn(goal, settingsNetwork()) as Decision.Act).action.ref)
        val off = policy.anchorOn(goal, settingsWifiSwitch(checked = true)) as Decision.Act
        assertEquals("ui.tap", off.action.kind)
        assertEquals(965, off.action.x)
        assertEquals(889, off.action.y)
        // After the WiFi switch is OFF, Back to Network, Back to home, then Bluetooth.
        assertEquals(
            "ui.back",
            (advance(settingsWifiSwitch(checked = false)) as Decision.Act).action.kind,
        )
        assertEquals(
            "ui.back",
            (policy.anchorOn(goal, settingsNetwork()) as Decision.Act).action.kind,
        )
        assertEquals(
            "connected-row",
            (policy.anchorOn(goal, settingsHome()) as Decision.Act).action.ref,
        )
        assertEquals("prefs-row", (policy.anchorOn(goal, settingsConnected()) as Decision.Act).action.ref)
        assertEquals("bt-row", (policy.anchorOn(goal, settingsConnPrefs()) as Decision.Act).action.ref)
        val afterBtPage = policy.anchorOn(goal, settingsBluetoothSwitch(checked = false))
        val on = if ((afterBtPage as? Decision.Act)?.action?.kind == "ui.observe") {
            policy.anchorOn(goal, settingsBluetoothSwitch(checked = false)) as Decision.Act
        } else {
            afterBtPage as Decision.Act
        }
        assertEquals("ui.tap", on.action.kind)
        assertEquals(912, on.action.x)
        assertEquals(738, on.action.y)
        val done = policy.anchorOn(goal, settingsBluetoothSwitch(checked = true)) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("ON"), done.answer)
    }

    private val calPkg = "com.simplemobiletools.calendar.pro"
    private val calId = calPkg + ":id/"

    private fun simpleCalMonth() = screen(
        calPkg,
        ObservationNode(id = calId + "month_calendar_holder"),
        ObservationNode(id = calId + "month_view"),
        ObservationNode(
            ref = "search",
            type = "TextView",
            id = calId + "top_toolbar_search",
            text = "Search",
            clickable = true,
        ),
        ObservationNode(ref = "fab", type = "ImageButton", id = calId + "calendar_fab", clickable = true),
    )

    private fun simpleCalEditor(title: String, description: String) = screen(
        calPkg,
        ObservationNode(id = calId + "event_coordinator"),
        ObservationNode(
            ref = "save",
            type = "ImageButton",
            id = calId + "save",
            description = "Save",
            clickable = true,
        ),
        ObservationNode(
            type = EDIT,
            id = calId + "event_title",
            text = title,
            clickable = true,
        ),
        ObservationNode(
            type = EDIT,
            id = calId + "event_description",
            text = description,
        ),
        ObservationNode(
            ref = "repetition-row",
            type = "TextView",
            id = calId + "event_repetition",
            text = "No repetition",
            clickable = true,
        ),
    )

    private fun simpleCalDisclaimer() = screen(
        calPkg,
        ObservationNode(type = "TextView", id = calId + "alertTitle", text = "Disclaimer"),
        ObservationNode(id = calId + "reminder_warning"),
        ObservationNode(ref = "ok", type = BUTTON, id = "android:id/button1", text = "OK", clickable = true),
    )

    @Test
    fun `simple calendar add-event uses the addEvent channel and saves the prefilled event`() {
        val anchor = AnchorCatalog.load(listOf("simplecalendarpro")).single()
        val goal = "In Simple Calendar Pro, create a calendar event on 2023-10-29 at 13h with the title " +
            "'Call with the Team' and the description 'We will understand upcoming project milestones.'. " +
            "The event should last for 60 mins."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(calPkg, launch.action.app)
        val add = policy.anchorOn(goal, simpleCalMonth()) as Decision.Act
        assertEquals("system.addEvent", add.action.kind)
        assertEquals(
            "Call with the Team|2023-10-29T13:00|60m|We will understand upcoming project milestones.",
            add.action.text,
        )
        val save = policy.anchorOn(
            goal,
            simpleCalEditor(
                "Call with the Team",
                "We will understand upcoming project milestones.",
            ),
        ) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("save", save.action.ref)
        val confirm = policy.anchorOn(goal, simpleCalDisclaimer()) as Decision.Act
        assertEquals("ui.tap", confirm.action.kind)
        assertEquals("ok", confirm.action.ref)
        assertNotNull(confirm.then)
        assertTrue(confirm.then.orEmpty().contains("calendar event saved"), confirm.then.orEmpty())
    }

    @Test
    fun `simple calendar computes tomorrow, two-week and this-weekday event dates`() {
        val anchor = AnchorCatalog.load(listOf("simplecalendarpro")).single()
        val cases = listOf(
            CalCase(
                "In Simple Calendar Pro, create a calendar event for tomorrow at 11h with the title " +
                    "'Call with Bob' and the description 'Discuss roadmap.'. The event should last for 60 mins.",
                "Call with Bob|tomorrow 11:00|60m|Discuss roadmap.",
                "Call with Bob",
                "Discuss roadmap.",
            ),
            CalCase(
                "In Simple Calendar Pro, create a calendar event in two weeks from today at 9h with the title " +
                    "'Review' and the description 'Quarterly review.'. The event should last for 30 mins.",
                "Review|2023-10-29T9:00|30m|Quarterly review.",
                "Review",
                "Quarterly review.",
            ),
            CalCase(
                "In Simple Calendar Pro, create a calendar event for this Monday at 14h with the title " +
                    "'Standup' and the description 'Team sync.'. The event should last for 15 mins.",
                "Standup|2023-10-16T14:00|15m|Team sync.",
                "Standup",
                "Team sync.",
            ),
        )
        for ((goal, expectedText, title, description) in cases) {
            val parsed = MissionParser.parse(anchor, goal)
            assertEquals("OK", parsed.status, parsed.reason)
            val policy = AnchorDecisionPolicy(
                goal,
                listOf(anchor),
                mission = parsed,
                now = java.time.LocalDate.of(2023, 10, 15),
            )
            val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
            assertEquals("ui.launch", launch.action.kind)
            val add = policy.anchorOn(goal, simpleCalMonth()) as Decision.Act
            assertEquals("system.addEvent", add.action.kind, goal)
            assertEquals(expectedText, add.action.text, goal)
            val save = policy.anchorOn(goal, simpleCalEditor(title, description)) as Decision.Act
            assertEquals("save", save.action.ref, goal)
            val confirm = policy.anchorOn(goal, simpleCalDisclaimer()) as Decision.Act
            assertEquals("ok", confirm.action.ref, goal)
            assertTrue(confirm.then.orEmpty().contains("calendar event saved"), goal)
        }
    }

    private data class CalCase(
        val goal: String,
        val text: String,
        val title: String,
        val description: String,
    )

    private fun simpleCalRepeatDialog() = screen(
        calPkg,
        ObservationNode(id = calId + "dialog_radio_group"),
        ObservationNode(ref = "no-rep", type = "RadioButton", text = "No repetition", clickable = true),
        ObservationNode(ref = "daily", type = "RadioButton", text = "Daily", clickable = true),
        ObservationNode(ref = "weekly", type = "RadioButton", text = "Weekly", clickable = true),
        ObservationNode(type = "RadioButton", text = "Monthly", clickable = true),
        ObservationNode(type = "RadioButton", text = "Yearly", clickable = true),
        ObservationNode(type = "RadioButton", text = "Custom", clickable = true),
    )

    private fun simpleCalRepeatingEditor(
        title: String,
        description: String,
        repeatRule: String = "Weekly",
    ) = screen(
        calPkg,
        ObservationNode(id = calId + "event_coordinator"),
        ObservationNode(ref = "save", type = "ImageButton", id = calId + "save", description = "Save", clickable = true),
        ObservationNode(type = EDIT, id = calId + "event_title", text = title, clickable = true),
        ObservationNode(type = EDIT, id = calId + "event_description", text = description),
        ObservationNode(
            ref = "repetition-row",
            type = "TextView",
            id = calId + "event_repetition",
            text = repeatRule,
            clickable = true,
        ),
        ObservationNode(type = "TextView", id = calId + "event_repetition_limit", text = "Forever"),
    )

    @Test
    fun `simple calendar repeating event picks weekly then saves`() {
        val anchor = AnchorCatalog.load(listOf("simplecalendarpro")).single()
        val goal = "In Simple Calendar Pro, create a recurring calendar event titled " +
            "'Review session for Budget Planning' starting on 2023-10-15 at 14h. The event recurs " +
            "weekly, forever, and lasts for 60 minutes each occurrence. The event description should be " +
            "'We will understand business objectives. Remember to confirm attendance.'."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(
            goal,
            listOf(anchor),
            mission = parsed,
            now = java.time.LocalDate.of(2023, 10, 15),
        )
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        val add = policy.anchorOn(goal, simpleCalMonth()) as Decision.Act
        assertEquals("system.addEvent", add.action.kind)
        assertEquals(
            "Review session for Budget Planning|2023-10-15T14:00|60m|" +
                "We will understand business objectives. Remember to confirm attendance.",
            add.action.text,
        )
        val openRepeat = policy.anchorOn(
            goal,
            simpleCalEditor(
                "Review session for Budget Planning",
                "We will understand business objectives. Remember to confirm attendance.",
            ),
        ) as Decision.Act
        assertEquals("ui.tap", openRepeat.action.kind)
        assertEquals("repetition-row", openRepeat.action.ref)
        val choose = policy.anchorOn(goal, simpleCalRepeatDialog()) as Decision.Act
        assertEquals("ui.tap", choose.action.kind)
        assertEquals("weekly", choose.action.ref)
        val save = policy.anchorOn(
            goal,
            simpleCalRepeatingEditor(
                "Review session for Budget Planning",
                "We will understand business objectives. Remember to confirm attendance.",
            ),
        ) as Decision.Act
        assertEquals("save", save.action.ref)
        val confirm = policy.anchorOn(goal, simpleCalDisclaimer()) as Decision.Act
        assertEquals("ok", confirm.action.ref)
        assertTrue(confirm.then.orEmpty().contains("calendar event saved"))
    }

    private fun simpleCalSearchFocused() = screen(
        calPkg,
        ObservationNode(id = calId + "search_holder"),
        ObservationNode(
            ref = "search",
            type = EDIT,
            id = calId + "top_toolbar_search",
            text = "Search",
            focused = true,
            clickable = true,
        ),
    )

    private fun simpleCalSearchResult(title: String) = screen(
        calPkg,
        ObservationNode(id = calId + "search_results_list"),
        ObservationNode(
            ref = "event-row",
            type = "LinearLayout",
            id = calId + "event_item_holder",
            clickable = true,
            children = listOf(
                ObservationNode(type = "TextView", id = calId + "event_item_title", text = title),
            ),
        ),
        ObservationNode(type = "TextView", id = calId + "event_item_time", text = "23:00 - 23:30"),
    )

    private fun simpleCalSearchSelected(title: String) = screen(
        calPkg,
        ObservationNode(id = calId + "search_results_list"),
        ObservationNode(type = EDIT, id = calId + "top_toolbar_search", text = title),
        ObservationNode(id = calId + "action_mode_bar"),
        ObservationNode(id = calId + "action_mode_close_button"),
        ObservationNode(ref = "delete", type = "Button", id = calId + "cab_delete", clickable = true),
        ObservationNode(id = calId + "cab_share", clickable = true),
    )

    private fun simpleCalDeleteConfirm() = screen(
        calPkg,
        ObservationNode(
            type = "TextView",
            id = calId + "delete_event_description",
            text = "Are you sure you want to proceed with the deletion?",
        ),
        ObservationNode(type = BUTTON, id = "android:id/button2", text = "No", clickable = true),
        ObservationNode(ref = "yes", type = BUTTON, id = "android:id/button1", text = "Yes", clickable = true),
    )

    @Test
    fun `simple calendar delete-one searches the exact title and asks approval before Yes`() {
        val anchor = AnchorCatalog.load(listOf("simplecalendarpro")).single()
        val goal = "In Simple Calendar Pro, delete the calendar event on 2023-10-24 at 23h with the title " +
            "'Workshop on Project X'"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val store = AnchorApprovalStore()
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, approvals = store)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(calPkg, launch.action.app)
        assertEquals("search", (policy.anchorOn(goal, simpleCalMonth()) as Decision.Act).action.ref)
        val type = policy.anchorOn(goal, simpleCalSearchFocused()) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals("Workshop on Project X", type.action.text)
        val select = policy.anchorOn(goal, simpleCalSearchResult("Workshop on Project X")) as Decision.Act
        assertEquals("ui.longPress", select.action.kind)
        assertEquals("event-row", select.action.ref)
        assertEquals(
            "delete",
            (policy.anchorOn(goal, simpleCalSearchSelected("Workshop on Project X")) as Decision.Act).action.ref,
        )
        val ask = policy.anchorOn(goal, simpleCalDeleteConfirm()) as Decision.Ask
        assertTrue(ask.needsApproval)
        val resumed = AnchorDecisionPolicy("Yes, go ahead", listOf(anchor), approvals = store)
        val yes = resumed.anchorOn("Yes, go ahead", simpleCalDeleteConfirm()) as Decision.Act
        assertEquals("ui.tap", yes.action.kind)
        assertEquals("yes", yes.action.ref)
        assertNotNull(yes.then)
        assertTrue(yes.then.orEmpty().contains("calendar event deleted"), yes.then.orEmpty())
    }

    private val smsPkg = "com.simplemobiletools.smsmessenger"
    private val smsId = smsPkg + ":id/"

    private fun smsHome() = screen(
        smsPkg,
        ObservationNode(
            ref = "start",
            type = "TextView",
            id = smsId + "no_conversations_placeholder_2",
            text = "Start a conversation",
            clickable = true,
        ),
    )

    private fun smsNewConversation(number: String? = null) = screen(
        smsPkg,
        ObservationNode(id = smsId + "new_conversation_coordinator"),
        ObservationNode(
            ref = "address",
            type = EDIT,
            id = smsId + "new_conversation_address",
            text = number ?: "Add contact or number\u2026",
            focused = number == null,
            clickable = true,
        ),
        *if (number == null) emptyArray() else arrayOf(
            ObservationNode(
                ref = "confirm",
                type = "ImageView",
                id = smsId + "new_conversation_confirm",
                clickable = true,
            ),
        ),
    )

    private fun smsThread(number: String, typed: String? = null, sent: String? = null) = screen(
        smsPkg,
        ObservationNode(id = smsId + "thread_coordinator"),
        ObservationNode(type = "TextView", text = number),
        *if (sent == null) emptyArray() else arrayOf(
            ObservationNode(ref = "bubble", type = "TextView", id = smsId + "thread_message_body", text = sent),
        ),
        ObservationNode(
            ref = "message",
            type = EDIT,
            id = smsId + "thread_type_message",
            text = typed ?: "Type a message\u2026",
            focused = typed != null,
            clickable = true,
        ),
        ObservationNode(
            ref = "send",
            type = "Button",
            id = smsId + "thread_send_message",
            text = "SMS",
            description = "OK",
            clickable = true,
        ),
    )

    @Test
    fun `simple sms sends a new conversation message and proves the sent bubble`() {
        val anchor = AnchorCatalog.load(listOf("simplesms")).single()
        val number = "+16597910719"
        val message = "Beauty is in the eye of the beholder."
        val goal = "Send a text message using Simple SMS Messenger to $number with message: $message"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        var now = 0L
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, clock = { now })
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(smsPkg, launch.action.app)
        assertEquals("start", (policy.anchorOn(goal, smsHome()) as Decision.Act).action.ref)
        val typeNumber = policy.anchorOn(goal, smsNewConversation()) as Decision.Act
        assertEquals("ui.type", typeNumber.action.kind)
        assertEquals(number, typeNumber.action.text)
        assertEquals("confirm", (policy.anchorOn(goal, smsNewConversation(number)) as Decision.Act).action.ref)
        val typeMessage = policy.anchorOn(goal, smsThread(number)) as Decision.Act
        assertEquals("ui.type", typeMessage.action.kind)
        assertEquals(message, typeMessage.action.text)
        val send = policy.anchorOn(goal, smsThread(number, typed = message)) as Decision.Act
        assertEquals("ui.tap", send.action.kind)
        assertEquals("send", send.action.ref)
        var done = policy.anchorOn(goal, smsThread(number, sent = message))
        var guard = 0
        while (done is Decision.Act && guard++ < 3 &&
            (done.action.kind == "ui.wait" || done.action.kind == "ui.observe")
        ) {
            if (done.action.kind == "ui.wait") now += done.action.timeoutMs.toLong()
            done = policy.anchorOn(goal, smsThread(number, sent = message))
        }
        assertTrue(done is Decision.Say, "done=$done")
        assertTrue((done as Decision.Say).answer.contains("sent message bubble"), done.answer)
    }

    private fun smsHomeConversations(number: String) = screen(
        smsPkg,
        ObservationNode(id = smsId + "conversations_list"),
        ObservationNode(ref = "fab", type = "ImageButton", id = smsId + "conversations_fab", clickable = true),
        ObservationNode(
            ref = "conv-recent",
            type = "FrameLayout",
            id = smsId + "conversation_holder",
            clickable = true,
            children = listOf(
                ObservationNode(
                    ref = "recent-frame",
                    type = "FrameLayout",
                    id = smsId + "conversation_frame",
                    clickable = true,
                    children = listOf(
                        ObservationNode(type = "TextView", id = smsId + "conversation_address", text = number),
                    ),
                ),
            ),
        ),
        ObservationNode(
            ref = "conv-other",
            type = "FrameLayout",
            id = smsId + "conversation_holder",
            clickable = true,
            children = listOf(
                ObservationNode(
                    ref = "other-frame",
                    type = "FrameLayout",
                    id = smsId + "conversation_frame",
                    clickable = true,
                    children = listOf(
                        ObservationNode(type = "TextView", id = smsId + "conversation_address", text = "+15550001111"),
                    ),
                ),
            ),
        ),
    )

    @Test
    fun `simple sms replies to a number or the most recent conversation`() {
        val anchor = AnchorCatalog.load(listOf("simplesms")).single()
        val cases = listOf(
            Triple(
                "Reply to +16597910719 with message: On my way. in Simple SMS Messenger",
                "+16597910719",
                "recent-frame",
            ),
            Triple(
                "Reply to the most recent text message using Simple SMS Messenger with message: Thanks!",
                "+16597910719",
                "conv-recent",
            ),
        )
        for ((goal, number, expectedRow) in cases) {
            val parsed = MissionParser.parse(anchor, goal)
            assertEquals("OK", parsed.status, parsed.reason)
            val message = parsed.variables["message"].orEmpty()
            var now = 0L
            val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, clock = { now })
            val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
            assertEquals("ui.launch", launch.action.kind)
            val open = policy.anchorOn(goal, smsHomeConversations(number)) as Decision.Act
            assertEquals("ui.tap", open.action.kind, goal)
            assertEquals(expectedRow, open.action.ref, goal)
            val type = policy.anchorOn(goal, smsThread(number)) as Decision.Act
            assertEquals("ui.type", type.action.kind, goal)
            assertEquals(message, type.action.text, goal)
            val send = policy.anchorOn(goal, smsThread(number, typed = message)) as Decision.Act
            assertEquals("ui.tap", send.action.kind, goal)
            assertEquals("send", send.action.ref, goal)
            var done = policy.anchorOn(goal, smsThread(number, sent = message))
            var guard = 0
            while (done is Decision.Act && guard++ < 3 &&
                (done.action.kind == "ui.wait" || done.action.kind == "ui.observe")
            ) {
                if (done.action.kind == "ui.wait") now += done.action.timeoutMs.toLong()
                done = policy.anchorOn(goal, smsThread(number, sent = message))
            }
            assertTrue(done is Decision.Say, "$goal done=$done")
            assertTrue((done as Decision.Say).answer.contains("sent message bubble"), done.answer)
        }
    }

    private val broccoliPkg = "com.flauschcode.broccoli"
    private val broccoliId = broccoliPkg + ":id/"

    private fun broccoliList(title: String) = screen(
        broccoliPkg,
        ObservationNode(id = broccoliId + "recycler_view"),
        ObservationNode(ref = "fab", type = "ImageButton", id = broccoliId + "fab_recipes", clickable = true),
        ObservationNode(
            ref = "recipe-card",
            type = "CardView",
            clickable = true,
            children = listOf(
                ObservationNode(type = "TextView", id = broccoliId + "card_text_view_title", text = title),
            ),
        ),
    )

    private fun broccoliDetail(title: String) = screen(
        broccoliPkg,
        ObservationNode(id = broccoliId + "toolbar"),
        ObservationNode(type = "ImageView", id = broccoliId + "action_details_like", clickable = true),
        ObservationNode(ref = "more", type = "ImageView", description = "More options", clickable = true),
        ObservationNode(type = "TextView", id = broccoliId + "details_title", text = title),
    )

    private fun broccoliMenu() = screen(
        broccoliPkg,
        ObservationNode(
            ref = "share",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = broccoliId + "title", text = "Share")),
        ),
        ObservationNode(
            ref = "edit",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = broccoliId + "title", text = "Edit")),
        ),
        ObservationNode(
            ref = "delete-item",
            type = "LinearLayout",
            clickable = true,
            children = listOf(ObservationNode(id = broccoliId + "title", text = "Delete")),
        ),
    )

    private fun broccoliConfirm() = screen(
        broccoliPkg,
        ObservationNode(type = "TextView", id = "android:id/message", text = "Delete this recipe?"),
        ObservationNode(type = BUTTON, id = "android:id/button2", text = "CANCEL", clickable = true),
        ObservationNode(ref = "delete", type = BUTTON, id = "android:id/button1", text = "DELETE", clickable = true),
    )

    @Test
    fun `broccoli deletes one recipe and asks approval before DELETE`() {
        val anchor = AnchorCatalog.load(listOf("broccoli")).single()
        val title = "Thai Peanut Noodle Salad"
        val goal = "Delete the following recipes from Broccoli app: $title."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val store = AnchorApprovalStore()
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, approvals = store)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(broccoliPkg, launch.action.app)
        assertEquals("recipe-card", (policy.anchorOn(goal, broccoliList(title)) as Decision.Act).action.ref)
        assertEquals("more", (policy.anchorOn(goal, broccoliDetail(title)) as Decision.Act).action.ref)
        assertEquals("delete-item", (policy.anchorOn(goal, broccoliMenu()) as Decision.Act).action.ref)
        val ask = policy.anchorOn(goal, broccoliConfirm()) as Decision.Ask
        assertTrue(ask.needsApproval)
        val resumed = AnchorDecisionPolicy("Yes, go ahead", listOf(anchor), approvals = store)
        val yes = resumed.anchorOn("Yes, go ahead", broccoliConfirm()) as Decision.Act
        assertEquals("ui.tap", yes.action.kind)
        assertEquals("delete", yes.action.ref)
        assertNotNull(yes.then)
        assertTrue(yes.then.orEmpty().contains("recipe deleted"), yes.then.orEmpty())
    }

    private fun broccoliSearchList() = screen(
        broccoliPkg,
        ObservationNode(id = broccoliId + "recycler_view"),
        ObservationNode(id = broccoliId + "fab_recipes"),
        ObservationNode(ref = "search", id = broccoliId + "action_search", clickable = true),
    )

    private fun broccoliSearchFocused() = screen(
        broccoliPkg,
        ObservationNode(id = broccoliId + "recycler_view"),
        ObservationNode(
            ref = "search",
            type = EDIT,
            id = broccoliId + "search_src_text",
            text = "Search in ALL RECIPES",
            focused = true,
            clickable = true,
        ),
    )

    private fun broccoliSearchResult(title: String) = screen(
        broccoliPkg,
        ObservationNode(id = broccoliId + "search_src_text", text = title),
        ObservationNode(id = broccoliId + "recycler_view"),
        ObservationNode(
            ref = "recipe-card",
            type = "CardView",
            clickable = true,
            children = listOf(
                ObservationNode(type = "TextView", id = broccoliId + "card_text_view_title", text = title),
            ),
        ),
    )

    @Test
    fun `broccoli noisy recipe list reaches the card through search`() {
        val anchor = AnchorCatalog.load(listOf("broccoli")).single()
        val title = "Thai Peanut Noodle Salad"
        val goal = "Delete the following recipes from Broccoli app: $title."
        val parsed = MissionParser.parse(anchor, goal)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals("search", (policy.anchorOn(goal, broccoliSearchList()) as Decision.Act).action.ref)
        val type = policy.anchorOn(goal, broccoliSearchFocused()) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals(title, type.action.text)
        assertEquals(
            "recipe-card",
            (policy.anchorOn(goal, broccoliSearchResult(title)) as Decision.Act).action.ref,
        )
        assertEquals("more", (policy.anchorOn(goal, broccoliDetail(title)) as Decision.Act).action.ref)
    }

    private fun smsPastePopup() = screen(
        smsPkg,
        ObservationNode(
            ref = "paste",
            type = "LinearLayout",
            description = "Paste",
            clickable = true,
        ),
    )

    @Test
    fun `simple sms clipboard mission pastes and sends with approval`() {
        val anchor = AnchorCatalog.load(listOf("simplesms")).single()
        val number = "+15459061746"
        val clipboard = "I think, therefore I am."
        val goal = "Send a message to $number with the clipboard content in Simple SMS Messenger"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        var now = 0L
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, clock = { now })
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals("start", (policy.anchorOn(goal, smsHome()) as Decision.Act).action.ref)
        assertEquals(number, (policy.anchorOn(goal, smsNewConversation()) as Decision.Act).action.text)
        assertEquals("confirm", (policy.anchorOn(goal, smsNewConversation(number)) as Decision.Act).action.ref)
        val longPress = policy.anchorOn(goal, smsThread(number)) as Decision.Act
        assertEquals("ui.longPress", longPress.action.kind)
        assertEquals("message", longPress.action.ref)
        val paste = policy.anchorOn(goal, smsPastePopup()) as Decision.Act
        assertEquals("ui.tap", paste.action.kind)
        assertEquals("paste", paste.action.ref)
        val send = policy.anchorOn(goal, smsThread(number, typed = clipboard)) as Decision.Act
        assertEquals("ui.tap", send.action.kind)
        assertEquals("send", send.action.ref)
        assertNotNull(send.then)
        assertTrue(send.then.orEmpty().contains("sent clipboard message bubble"), send.then.orEmpty())
    }

    @Test
    fun `open app missions launch each AndroidWorld app and finish on its home`() {
        val goals = mapOf(
            "camera" to "com.android.camera2",
            "clock" to "com.google.android.deskclock",
            "contacts" to "com.google.android.contacts",
            "settings" to "com.android.settings",
            "dialer" to "com.google.android.dialer",
        )
        for ((app, pkg) in goals) {
            val anchor = AnchorCatalog.load(listOf(app)).single()
            val goal = "Open the $app app. Clear any pop-ups that may appear by granting all " +
                "permissions that are required."
            val parsed = MissionParser.parse(anchor, goal)
            assertEquals("OK", parsed.status, "$app ${parsed.reason}")
            val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
            val launch = policy.anchorOn(
                goal,
                screen("com.android.launcher", ObservationNode(text = "Home")),
            ) as Decision.Act
            assertEquals("ui.launch", launch.action.kind, app)
            assertEquals(pkg, launch.action.app, app)
            val home = when (app) {
                "camera" -> screen(
                    pkg,
                    ObservationNode(id = "com.android.camera2:id/preview_content"),
                    ObservationNode(
                        id = "com.android.camera2:id/shutter_button",
                        description = "Shutter",
                    ),
                    ObservationNode(id = "com.android.camera2:id/progress_overlay"),
                )
                "clock" -> screen(
                    pkg,
                    ObservationNode(
                        id = "com.google.android.deskclock:id/action_bar_title",
                        text = "Clock",
                    ),
                    ObservationNode(id = "com.google.android.deskclock:id/tab_menu_stopwatch"),
                )
                "contacts" -> screen(
                    pkg,
                    ObservationNode(id = "com.google.android.contacts:id/floating_action_button"),
                    ObservationNode(id = "com.google.android.contacts:id/open_search_bar"),
                    ObservationNode(id = "com.google.android.contacts:id/nav_manage"),
                )
                "settings" -> screen(
                    pkg,
                    ObservationNode(id = "com.android.settings:id/settings_homepage_container"),
                    ObservationNode(id = "com.android.settings:id/homepage_title", text = "Settings"),
                    ObservationNode(id = "com.android.settings:id/search_action_bar"),
                    ObservationNode(text = "Network & internet"),
                    ObservationNode(text = "Connected devices"),
                )
                else -> screen(
                    pkg,
                    ObservationNode(id = "com.google.android.dialer:id/dialpad_fab"),
                    ObservationNode(id = "com.google.android.dialer:id/tab_speed_dial"),
                    ObservationNode(id = "com.google.android.dialer:id/tab_call_history"),
                    ObservationNode(id = "com.google.android.dialer:id/tab_contacts"),
                    ObservationNode(id = "com.google.android.dialer:id/open_search_bar"),
                )
            }
            val done = policy.anchorOn(goal, home)
            assertTrue(done is Decision.Say, "$app done=$done")
            assertTrue((done as Decision.Say).answer.startsWith("Done:"), "$app ${done.answer}")
        }
    }

    @Test
    fun `chrome copies requested text to the clipboard`() {
        val anchor = AnchorCatalog.load(listOf("chrome")).single()
        val text = "Tracking #: 5K672F4C"
        val goal = "Copy the following text to the clipboard: $text"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals("com.android.chrome", launch.action.app)
        val home = screen(
            "com.android.chrome",
            ObservationNode(id = "com.android.chrome:id/search_box"),
            ObservationNode(ref = "search", id = "com.android.chrome:id/search_box_text", clickable = true),
        )
        assertEquals("search", (policy.anchorOn(goal, home) as Decision.Act).action.ref)
        val focused = screen(
            "com.android.chrome",
            ObservationNode(
                ref = "url",
                type = EDIT,
                id = "com.android.chrome:id/url_bar",
                text = "Search or type web address",
                focused = true,
                clickable = true,
            ),
        )
        val type = policy.anchorOn(goal, focused) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals(text, type.action.text)
        val typed = screen(
            "com.android.chrome",
            ObservationNode(
                ref = "url",
                type = EDIT,
                id = "com.android.chrome:id/url_bar",
                text = text,
                focused = true,
                clickable = true,
            ),
        )
        val longPress = policy.anchorOn(goal, typed) as Decision.Act
        assertEquals("ui.longPress", longPress.action.kind)
        assertEquals("url", longPress.action.ref)
        val popup = screen(
            "com.android.chrome",
            ObservationNode(ref = "copy", type = "LinearLayout", description = "copy", clickable = true),
        )
        val copy = policy.anchorOn(goal, popup) as Decision.Act
        assertEquals("ui.tap", copy.action.kind)
        assertEquals("copy", copy.action.ref)
        assertNotNull(copy.then)
        assertTrue(copy.then.orEmpty().contains("text copied to the clipboard"), copy.then.orEmpty())
    }

    private val expensePkg = "com.arduia.expense"
    private val expenseId = expensePkg + ":id/"

    private fun expenseHome(name: String) = screen(
        expensePkg,
        ObservationNode(id = expenseId + "rv_recent_lists"),
        ObservationNode(
            ref = "row",
            type = "RelativeLayout",
            id = expenseId + "cd_expense",
            clickable = true,
            children = listOf(
                ObservationNode(type = "TextView", id = expenseId + "tv_name", text = name),
            ),
        ),
    )

    private fun expenseDetail(name: String) = screen(
        expensePkg,
        ObservationNode(id = expenseId + "tv_expense_detail", text = "Expense Detail"),
        ObservationNode(id = expenseId + "tv_name_value", text = name),
        ObservationNode(ref = "delete", type = "ImageView", id = expenseId + "btn_delete", clickable = true),
    )

    private fun expenseConfirm() = screen(
        expensePkg,
        ObservationNode(id = expenseId + "tv_delete_item", text = "Delete Items"),
        ObservationNode(id = expenseId + "tv_delete_description", text = "will be deleted!"),
        ObservationNode(ref = "confirm", type = BUTTON, id = expenseId + "btn_confirm", text = "CONFIRM", clickable = true),
    )

    @Test
    fun `pro expense deletes one expense and asks approval before CONFIRM`() {
        val anchor = AnchorCatalog.load(listOf("expense")).single()
        val name = "Rental Income"
        val goal = "Delete the following expenses from pro expense: $name."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val store = AnchorApprovalStore()
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, approvals = store)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(expensePkg, launch.action.app)
        assertEquals("row", (policy.anchorOn(goal, expenseHome(name)) as Decision.Act).action.ref)
        assertEquals("delete", (policy.anchorOn(goal, expenseDetail(name)) as Decision.Act).action.ref)
        val ask = policy.anchorOn(goal, expenseConfirm()) as Decision.Ask
        assertTrue(ask.needsApproval)
        val resumed = AnchorDecisionPolicy("Yes, go ahead", listOf(anchor), approvals = store)
        val yes = resumed.anchorOn("Yes, go ahead", expenseConfirm()) as Decision.Act
        assertEquals("ui.tap", yes.action.kind)
        assertEquals("confirm", yes.action.ref)
        assertNotNull(yes.then)
        assertTrue(yes.then.orEmpty().contains("expense deleted"), yes.then.orEmpty())
    }

    private val osmandPkg = "net.osmand"
    private val osmandId = osmandPkg + ":id/"

    @Test
    fun `osmand adds a favorite to the searched location`() {
        val anchor = AnchorCatalog.load(listOf("osmand")).single()
        val location = "47.1303814, 9.5930117"
        val goal = "Add a favorite location marker for $location in the OsmAnd maps app."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(osmandPkg, launch.action.app)
        val map = screen(
            osmandPkg,
            ObservationNode(ref = "search", id = osmandId + "map_search_button", clickable = true),
            ObservationNode(id = osmandId + "map_layers_button"),
            ObservationNode(id = osmandId + "map_zoom_in_button"),
        )
        assertEquals("search", (policy.anchorOn(goal, map) as Decision.Act).action.ref)
        val focused = screen(
            osmandPkg,
            ObservationNode(
                ref = "query",
                type = EDIT,
                id = osmandId + "searchEditText",
                text = "Type to search all",
                focused = true,
                clickable = true,
            ),
        )
        val typed = policy.anchorOn(goal, focused) as Decision.Act
        assertEquals("ui.type", typed.action.kind)
        assertEquals(location, typed.action.text)
        val results = screen(
            osmandPkg,
            ObservationNode(id = osmandId + "searchEditText", text = location),
            ObservationNode(id = osmandId + "searchListItemLayout"),
            ObservationNode(
                ref = "result",
                type = "TextView",
                id = osmandId + "title",
                text = "47.13038° N, 9.59301° E",
                bounds = listOf(147, 475, 838, 532),
            ),
            ObservationNode(
                type = "TextView",
                id = osmandId + "title",
                text = "INCREASE SEARCH RADIUS",
                bounds = listOf(42, 631, 1038, 715),
            ),
        )
        assertEquals("result", (policy.anchorOn(goal, results) as Decision.Act).action.ref)
        val menu = screen(
            osmandPkg,
            ObservationNode(id = osmandId + "context_menu_layout"),
            ObservationNode(text = "DETAILS"),
            ObservationNode(text = "NAVIGATION"),
            ObservationNode(
                ref = "add",
                type = "LinearLayout",
                clickable = true,
                children = listOf(ObservationNode(type = "TextView", text = "Add")),
            ),
        )
        assertEquals("add", (policy.anchorOn(goal, menu) as Decision.Act).action.ref)
        val form = screen(
            osmandPkg,
            ObservationNode(id = osmandId + "point_edit_layout"),
            ObservationNode(
                ref = "name",
                type = EDIT,
                id = osmandId + "name_edit",
                text = "Name",
                focused = true,
                clickable = true,
            ),
            ObservationNode(type = "TextView", text = "Save"),
        )
        val typeName = policy.anchorOn(goal, form) as Decision.Act
        assertEquals("ui.type", typeName.action.kind)
        assertEquals(location, typeName.action.text)
        val filled = screen(
            osmandPkg,
            ObservationNode(id = osmandId + "point_edit_layout"),
            ObservationNode(type = EDIT, id = osmandId + "name_edit", text = location),
            ObservationNode(
                ref = "save",
                type = "LinearLayout",
                clickable = true,
                children = listOf(ObservationNode(type = "TextView", text = "Save")),
            ),
        )
        val save = policy.anchorOn(goal, filled) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("save", save.action.ref)
        assertNotNull(save.then)
        assertTrue(save.then.orEmpty().contains("favorite location saved"), save.then.orEmpty())
    }

    private fun smsActionMode() = screen(
        smsPkg,
        ObservationNode(ref = "copy", type = BUTTON, id = smsId + "cab_copy_to_clipboard", clickable = true),
        ObservationNode(ref = "done", type = "ImageView", id = smsId + "action_mode_close_button", clickable = true),
    )

    @Test
    fun `simple sms resends the last sent message by copy, paste and approval send`() {
        val anchor = AnchorCatalog.load(listOf("simplesms")).single()
        val name = "Noa Mohammed"
        val sent = "Inconceivable!"
        val goal = "Resend the message I just sent to $name in Simple SMS Messenger"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals("recent-frame", (policy.anchorOn(goal, smsHomeConversations(name)) as Decision.Act).action.ref)
        val thread = smsThread(name, sent = sent)
        val longPressBubble = policy.anchorOn(goal, thread) as Decision.Act
        assertEquals("ui.longPress", longPressBubble.action.kind)
        assertEquals("bubble", longPressBubble.action.ref)
        val copy = policy.anchorOn(goal, smsActionMode()) as Decision.Act
        assertEquals("ui.tap", copy.action.kind)
        assertEquals("copy", copy.action.ref)
        val done = policy.anchorOn(goal, smsActionMode()) as Decision.Act
        assertEquals("ui.tap", done.action.kind)
        assertEquals("done", done.action.ref)
        val pasteOpen = policy.anchorOn(goal, thread) as Decision.Act
        assertEquals("ui.longPress", pasteOpen.action.kind)
        assertEquals("message", pasteOpen.action.ref)
        val paste = policy.anchorOn(goal, smsPastePopup()) as Decision.Act
        assertEquals("ui.tap", paste.action.kind)
        assertEquals("paste", paste.action.ref)
        val send = policy.anchorOn(goal, smsThread(name, typed = sent)) as Decision.Act
        assertEquals("ui.tap", send.action.kind)
        assertEquals("send", send.action.ref)
        assertNotNull(send.then)
        assertTrue(send.then.orEmpty().contains("sent clipboard message bubble"), send.then.orEmpty())
    }

    @Test
    fun `simple sms forwards a received address by copy, contact picker, paste and approval send`() {
        val anchor = AnchorCatalog.load(listOf("simplesms")).single()
        val name1 = "Gabriel Ibrahim"
        val name2 = "Oscar Mohamed"
        val address = "789 E Oak St, Phoenix AZ 85006"
        val goal = "Text the address of the event to $name1 that $name2 just sent me in Simple SMS Messenger"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals("conv-recent", (policy.anchorOn(goal, smsHomeConversations(name2)) as Decision.Act).action.ref)
        val senderThread = smsThread(name2, sent = address)
        assertEquals("bubble", (policy.anchorOn(goal, senderThread) as Decision.Act).action.ref)
        assertEquals("copy", (policy.anchorOn(goal, smsActionMode()) as Decision.Act).action.ref)
        assertEquals("done", (policy.anchorOn(goal, smsActionMode()) as Decision.Act).action.ref)
        val back = policy.anchorOn(goal, senderThread) as Decision.Act
        assertEquals("ui.back", back.action.kind)
        val fab = policy.anchorOn(goal, smsHomeConversations(name2)) as Decision.Act
        assertEquals("ui.tap", fab.action.kind)
        val newConv = screen(
            smsPkg,
            ObservationNode(id = smsId + "new_conversation_coordinator"),
            ObservationNode(id = smsId + "new_conversation_address"),
            ObservationNode(
                ref = "contact-row",
                type = "ViewGroup",
                id = smsId + "item_contact_frame",
                clickable = true,
                children = listOf(
                    ObservationNode(type = "TextView", id = smsId + "item_contact_name", text = name1),
                ),
            ),
        )
        assertEquals("contact-row", (policy.anchorOn(goal, newConv) as Decision.Act).action.ref)
        val targetThread = smsThread(name1)
        val pasteOpen = policy.anchorOn(goal, targetThread) as Decision.Act
        assertEquals("ui.longPress", pasteOpen.action.kind)
        assertEquals("message", pasteOpen.action.ref)
        assertEquals("paste", (policy.anchorOn(goal, smsPastePopup()) as Decision.Act).action.ref)
        val send = policy.anchorOn(goal, smsThread(name1, typed = address)) as Decision.Act
        assertEquals("ui.tap", send.action.kind)
        assertEquals("send", send.action.ref)
        assertNotNull(send.then)
    }

    private fun expenseCat(name: String, checked: Boolean = false) = ObservationNode(
        ref = "cat-$name",
        type = "CardView",
        id = expenseId + "cd_category",
        clickable = true,
        checked = checked,
        children = listOf(
            ObservationNode(type = "TextView", id = expenseId + "tv_name", text = name),
        ),
    )

    private fun expenseForm(
        name: String,
        amount: String,
        note: String,
        nameFocused: Boolean = false,
        amountFocused: Boolean = false,
        noteFocused: Boolean = false,
        categories: List<Pair<String, Boolean>> = listOf(
            "Food" to false,
            "Income" to false,
            "Housing" to false,
            "Social" to false,
            "Entertainment" to false,
        ),
    ) = screen(
        expensePkg,
        ObservationNode(id = expenseId + "edl_name"),
        ObservationNode(
            ref = "name",
            type = EDIT,
            id = expenseId + "edt_name",
            text = name,
            focused = nameFocused,
            clickable = true,
        ),
        ObservationNode(
            ref = "amount",
            type = EDIT,
            id = expenseId + "edt_amount",
            text = amount,
            focused = amountFocused,
            clickable = true,
        ),
        ObservationNode(
            ref = "categories",
            type = "RecyclerView",
            id = expenseId + "rv_category",
            children = categories.map { (cat, checked) -> expenseCat(cat, checked) },
        ),
        ObservationNode(
            ref = "note",
            type = EDIT,
            id = expenseId + "edt_note",
            text = note,
            focused = noteFocused,
            clickable = true,
        ),
        ObservationNode(ref = "save", type = BUTTON, id = expenseId + "btn_save", text = "SAVE", clickable = true),
    )

    @Test
    fun `pro expense adds one expense with a category swipe`() {
        val anchor = AnchorCatalog.load(listOf("expense")).single()
        val goal = "Add the following expenses into the pro expense:\nExpense: Therapy Sessions\n" +
            " amount_dollars: $307.01\n category_name: Health Care\n note: I may repeat this\n"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("add_expense_swipe", parsed.kind)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        val home = screen(
            expensePkg,
            ObservationNode(id = expenseId + "rv_home"),
            ObservationNode(ref = "fab", type = "ImageButton", id = expenseId + "fb_main_add", clickable = true),
        )
        assertEquals("fab", (policy.anchorOn(goal, home) as Decision.Act).action.ref)
        val empty = expenseForm("Name", "Amount", "Note", nameFocused = true)
        val typeName = policy.anchorOn(goal, empty) as Decision.Act
        assertEquals("ui.type", typeName.action.kind)
        assertEquals("Therapy Sessions", typeName.action.text)
        val named = expenseForm("Therapy Sessions", "Amount", "Note")
        assertEquals("amount", (policy.anchorOn(goal, named) as Decision.Act).action.ref)
        val amountFocused = expenseForm("Therapy Sessions", "Amount", "Note", amountFocused = true)
        val typeAmount = policy.anchorOn(goal, amountFocused) as Decision.Act
        assertEquals("ui.type", typeAmount.action.kind)
        assertEquals("307.01", typeAmount.action.text)
        val initialCats = expenseForm("Therapy Sessions", "307.01", "Note")
        val swipe = policy.anchorOn(goal, initialCats) as Decision.Act
        assertEquals("ui.swipe", swipe.action.kind)
        val scrolled = expenseForm(
            "Therapy Sessions",
            "307.01",
            "Note",
            categories = listOf(
                "Entertainment" to false,
                "Transportation" to false,
                "Clothes" to false,
                "Health Care" to false,
                "Education" to false,
            ),
        )
        val pick = policy.anchorOn(goal, scrolled) as Decision.Act
        assertEquals("ui.tap", pick.action.kind)
        assertEquals("cat-Health Care", pick.action.ref)
        val selected = expenseForm(
            "Therapy Sessions",
            "307.01",
            "Note",
            categories = listOf(
                "Entertainment" to false,
                "Transportation" to false,
                "Clothes" to false,
                "Health Care" to true,
                "Education" to false,
            ),
        )
        val clickNote = policy.anchorOn(goal, selected) as Decision.Act
        assertEquals("ui.tap", clickNote.action.kind)
        assertEquals("note", clickNote.action.ref)
        val noteFocused = expenseForm("Therapy Sessions", "307.01", "Note", noteFocused = true)
        val typeNote = policy.anchorOn(goal, noteFocused) as Decision.Act
        assertEquals("ui.type", typeNote.action.kind)
        assertEquals("I may repeat this", typeNote.action.text)
        val filled = expenseForm("Therapy Sessions", "307.01", "I may repeat this", noteFocused = true)
        val save = policy.anchorOn(goal, filled) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("save", save.action.ref)
        assertNotNull(save.then)
        assertTrue(save.then.orEmpty().contains("expense saved"), save.then.orEmpty())
    }

    private fun clockTimerScreen(display: String = "00h 00m 00s") = screen(
        "com.google.android.deskclock",
        ObservationNode(
            id = "com.google.android.deskclock:id/action_bar_title",
            text = "Timer",
        ),
        ObservationNode(id = "com.google.android.deskclock:id/timer_setup_time", text = display),
        ObservationNode(id = "com.google.android.deskclock:id/timer_setup_digits"),
        ObservationNode(
            ref = "alarm-tab",
            id = "com.google.android.deskclock:id/tab_menu_alarm",
            clickable = true,
        ),
        ObservationNode(
            ref = "timer-tab",
            id = "com.google.android.deskclock:id/tab_menu_timer",
            clickable = true,
        ),
        *('0'..'9').map { d ->
            ObservationNode(
                ref = "digit$d",
                type = BUTTON,
                id = "com.google.android.deskclock:id/timer_setup_digit_$d",
                text = d.toString(),
                clickable = true,
            )
        }.toTypedArray(),
    )

    @Test
    fun `clock timer mission taps the six HHMMSS keypad digits without starting`() {
        val anchor = AnchorCatalog.load(listOf("clock")).single()
        val goal = "Create a timer with 0 hours, 1 minutes, and 3 seconds. Do not start the timer."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        val home = screen(
            "com.google.android.deskclock",
            ObservationNode(id = "com.google.android.deskclock:id/action_bar_title", text = "Clock"),
            ObservationNode(id = "com.google.android.deskclock:id/tab_menu_stopwatch"),
            ObservationNode(
                ref = "timer",
                type = "FrameLayout",
                id = "com.google.android.deskclock:id/tab_menu_timer",
                clickable = true,
            ),
        )
        assertEquals("timer", (policy.anchorOn(goal, home) as Decision.Act).action.ref)
        val expected = listOf("0", "0", "0", "1", "0", "3")
        for (i in expected.indices) {
            val act = policy.anchorOn(goal, clockTimerScreen()) as Decision.Act
            assertEquals("ui.tap", act.action.kind, "digit ${i + 1}")
            assertEquals("digit${expected[i]}", act.action.ref, "digit ${i + 1}")
        }
        val refreshAlarm = policy.anchorOn(goal, clockTimerScreen("00h 01m 03s")) as Decision.Act
        assertEquals("ui.tap", refreshAlarm.action.kind)
        assertEquals("alarm-tab", refreshAlarm.action.ref)
        val alarmScreen = screen(
            "com.google.android.deskclock",
            ObservationNode(id = "com.google.android.deskclock:id/action_bar_title", text = "Alarm"),
            ObservationNode(
                ref = "alarm-tab",
                id = "com.google.android.deskclock:id/tab_menu_alarm",
                clickable = true,
            ),
            ObservationNode(
                ref = "timer-tab",
                id = "com.google.android.deskclock:id/tab_menu_timer",
                clickable = true,
            ),
        )
        val refreshTimer = policy.anchorOn(goal, alarmScreen) as Decision.Act
        assertEquals("ui.tap", refreshTimer.action.kind)
        assertEquals("timer-tab", refreshTimer.action.ref)
        val done = policy.anchorOn(goal, clockTimerScreen("00h 01m 03s"))
        assertTrue(done is Decision.Say, "done=$done")
        assertTrue((done as Decision.Say).answer.contains("Timer set"), done.answer)
    }

    private fun expenseHomeRows(vararg names: String) = screen(
        expensePkg,
        ObservationNode(ref = "drawer", type = "android.widget.ImageButton", bounds = listOf(0, 0, 147, 147), clickable = true),
        ObservationNode(id = expenseId + "rv_home"),
        ObservationNode(ref = "fab-main-add", id = expenseId + "fb_main_add", clickable = true),
        ObservationNode(id = expenseId + "rv_recent_lists"),
        *names.map { name ->
            ObservationNode(
                ref = "row-$name",
                type = "RelativeLayout",
                id = expenseId + "cd_expense",
                clickable = true,
                children = listOf(
                    ObservationNode(type = "TextView", id = expenseId + "tv_name", text = name),
                ),
            )
        }.toTypedArray(),
    )

    private fun expenseDrawer() = screen(
        expensePkg,
        ObservationNode(id = expenseId + "design_navigation_view"),
        ObservationNode(
            ref = "nav-logs",
            id = expenseId + "dest_expense_logs",
            clickable = true,
            children = listOf(
                ObservationNode(id = expenseId + "design_menu_item_text", text = "Expense Logs"),
            ),
        ),
    )

    private fun expenseLogs(vararg names: String) = screen(
        expensePkg,
        ObservationNode(id = expenseId + "rv_expense"),
        ObservationNode(ref = "filter", id = expenseId + "filter", clickable = true),
        *names.map { name ->
            ObservationNode(
                ref = "log-$name",
                id = expenseId + "cd_expense",
                clickable = true,
                children = listOf(
                    ObservationNode(id = expenseId + "tv_name", text = name),
                ),
            )
        }.toTypedArray(),
    )

    @Test
    fun `pro expense deletes three expenses with three approvals`() {
        val anchor = AnchorCatalog.load(listOf("expense")).single()
        val e1 = "Ride-Sharing"
        val e2 = "Flight Tickets"
        val e3 = "Taxi Fare"
        val goal = "Delete the following expenses from pro expense: $e1, $e2, $e3."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("delete_expense_three", parsed.kind)
        val store = AnchorApprovalStore()
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, approvals = store)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        val drawer = policy.anchorOn(goal, expenseHomeRows()) as Decision.Act
        assertEquals("ui.tap", drawer.action.kind)
        assertEquals(70, drawer.action.x)
        assertEquals(200, drawer.action.y)
        assertEquals("nav-logs", (policy.anchorOn(goal, expenseDrawer()) as Decision.Act).action.ref)
        // The target row is off screen first: the anchor scrolls read-only before tapping it.
        val scroll = policy.anchorOn(goal, expenseLogs("Noise")) as Decision.Act
        assertEquals("ui.swipe", scroll.action.kind)
        assertEquals("log-$e1", (policy.anchorOn(goal, expenseLogs(e3, e2, e1)) as Decision.Act).action.ref)
        assertEquals("delete", (policy.anchorOn(goal, expenseDetail(e1)) as Decision.Act).action.ref)
        val ask1 = policy.anchorOn(goal, expenseConfirm()) as Decision.Ask
        assertTrue(ask1.needsApproval)
        var resumed = AnchorDecisionPolicy("Yes, go ahead", listOf(anchor), approvals = store)
        val confirm1 = resumed.anchorOn("Yes, go ahead", expenseConfirm()) as Decision.Act
        assertEquals("ui.tap", confirm1.action.kind)
        assertEquals("confirm", confirm1.action.ref)
        assertNull(confirm1.then)
        assertEquals("log-$e2", (resumed.anchorOn("Yes, go ahead", expenseLogs(e3, e1, e2)) as Decision.Act).action.ref)
        assertEquals("delete", (resumed.anchorOn("Yes, go ahead", expenseDetail(e2)) as Decision.Act).action.ref)
        val ask2 = resumed.anchorOn("Yes, go ahead", expenseConfirm()) as Decision.Ask
        assertTrue(ask2.needsApproval)
        resumed = AnchorDecisionPolicy("Yes, go ahead", listOf(anchor), approvals = store)
        val confirm2 = resumed.anchorOn("Yes, go ahead", expenseConfirm()) as Decision.Act
        assertEquals("confirm", confirm2.action.ref)
        assertNull(confirm2.then)
        assertEquals(
            "log-$e3",
            (resumed.anchorOn("Yes, go ahead", expenseLogs(e2, e1, e3)) as Decision.Act).action.ref,
        )
        assertEquals("delete", (resumed.anchorOn("Yes, go ahead", expenseDetail(e3)) as Decision.Act).action.ref)
        val ask3 = resumed.anchorOn("Yes, go ahead", expenseConfirm()) as Decision.Ask
        assertTrue(ask3.needsApproval)
        resumed = AnchorDecisionPolicy("Yes, go ahead", listOf(anchor), approvals = store)
        val confirm3 = resumed.anchorOn("Yes, go ahead", expenseConfirm()) as Decision.Act
        assertEquals("confirm", confirm3.action.ref)
        assertNotNull(confirm3.then)
        assertTrue(confirm3.then.orEmpty().contains("expenses deleted"), confirm3.then.orEmpty())
    }

    @Test
    fun `osmand adds a map marker for the searched coordinates`() {
        val anchor = AnchorCatalog.load(listOf("osmand")).single()
        val location = "47.1858882, 9.5452201"
        val goal = "Add a location marker for $location in the OsmAnd maps app."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("add_marker", parsed.kind)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        val map = screen(
            osmandPkg,
            ObservationNode(ref = "search", id = osmandId + "map_search_button", clickable = true),
            ObservationNode(id = osmandId + "map_layers_button"),
            ObservationNode(id = osmandId + "map_zoom_in_button"),
        )
        assertEquals("search", (policy.anchorOn(goal, map) as Decision.Act).action.ref)
        val focused = screen(
            osmandPkg,
            ObservationNode(ref = "query", type = EDIT, id = osmandId + "searchEditText", text = "Type to search all", focused = true, clickable = true),
        )
        val typed = policy.anchorOn(goal, focused) as Decision.Act
        assertEquals("ui.type", typed.action.kind)
        assertEquals(location, typed.action.text)
        val results = screen(
            osmandPkg,
            ObservationNode(id = osmandId + "searchEditText", text = location),
            ObservationNode(id = osmandId + "searchListItemLayout"),
            ObservationNode(
                ref = "result",
                type = "TextView",
                id = osmandId + "title",
                text = "47.18589° N, 9.54522° E",
                bounds = listOf(147, 475, 838, 532),
            ),
            ObservationNode(type = "TextView", id = osmandId + "title", text = "INCREASE SEARCH RADIUS", bounds = listOf(42, 631, 1038, 715)),
        )
        assertEquals("result", (policy.anchorOn(goal, results) as Decision.Act).action.ref)
        val menu = screen(
            osmandPkg,
            ObservationNode(id = osmandId + "context_menu_layout"),
            ObservationNode(text = "DETAILS"),
            ObservationNode(text = "NAVIGATION"),
            ObservationNode(text = "Add"),
            ObservationNode(
                ref = "marker",
                type = "LinearLayout",
                clickable = true,
                children = listOf(ObservationNode(type = "TextView", text = "Marker")),
            ),
        )
        val tap = policy.anchorOn(goal, menu) as Decision.Act
        assertEquals("ui.tap", tap.action.kind)
        assertEquals("marker", tap.action.ref)
        assertNotNull(tap.then)
        assertTrue(tap.then.orEmpty().contains("location marker added"), tap.then.orEmpty())
    }

    @Test
    fun `settings open-app mission finishes when Settings is already on the Wi-Fi page`() {
        val anchor = AnchorCatalog.load(listOf("settings")).single()
        val goal = "Open the settings app. Clear any pop-ups that may appear by granting all " +
            "permissions that are required."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val wifiOn = screen(
            "com.android.settings",
            ObservationNode(id = "android:id/switch_widget", checked = true),
            ObservationNode(id = "android:id/title", text = "Wi-Fi"),
        )
        val done = policy.anchorOn(goal, wifiOn)
        assertTrue(done is Decision.Say, "done=$done")
    }

    private fun broccoliHomeMany(vararg titles: String) = screen(
        broccoliPkg,
        ObservationNode(id = broccoliId + "recycler_view"),
        ObservationNode(id = broccoliId + "fab_recipes"),
        *titles.map { title ->
            ObservationNode(
                ref = "card-$title",
                type = "CardView",
                clickable = true,
                children = listOf(
                    ObservationNode(type = "TextView", id = broccoliId + "card_text_view_title", text = title),
                ),
            )
        }.toTypedArray(),
    )

    @Test
    fun `broccoli deletes three recipes with three approvals`() {
        val anchor = AnchorCatalog.load(listOf("broccoli")).single()
        val titles = listOf("Thai Peanut Noodle Salad", "Lentil Soup", "Greek Salad Pita Pockets")
        val goal = "Delete the following recipes from Broccoli app: ${titles.joinToString(", ")}."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("delete_recipe_three", parsed.kind)
        val store = AnchorApprovalStore()
        var goalNow = goal
        var policy = AnchorDecisionPolicy(goalNow, listOf(anchor), mission = parsed, approvals = store)
        val launch = policy.anchorOn(goalNow, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        for (i in titles.indices) {
            val remaining = titles.drop(i)
            val home = broccoliHomeMany(*remaining.toTypedArray())
            val open = policy.anchorOn(goalNow, home) as Decision.Act
            assertEquals("card-${titles[i]}", open.action.ref, "open ${titles[i]}")
            assertEquals("more", (policy.anchorOn(goalNow, broccoliDetail(titles[i])) as Decision.Act).action.ref)
            assertEquals("delete-item", (policy.anchorOn(goalNow, broccoliMenu()) as Decision.Act).action.ref)
            val ask = policy.anchorOn(goalNow, broccoliConfirm()) as Decision.Ask
            assertTrue(ask.needsApproval, "ask ${titles[i]}")
            val yesGoal = "Yes, go ahead"
            val resumed = AnchorDecisionPolicy(yesGoal, listOf(anchor), approvals = store)
            val yes = resumed.anchorOn(yesGoal, broccoliConfirm()) as Decision.Act
            assertEquals("delete", yes.action.ref, "confirm ${titles[i]}")
            if (i < 2) {
                assertNull(yes.then)
                policy = resumed
                goalNow = yesGoal
            } else {
                assertNotNull(yes.then)
                assertTrue(yes.then.orEmpty().contains("recipes deleted"), yes.then.orEmpty())
            }
        }
    }

    private fun calMonthHome() = screen(
        calPkg,
        ObservationNode(id = calId + "month_calendar_holder"),
        ObservationNode(id = calId + "month_view"),
        ObservationNode(id = calId + "calendar_fab"),
        *Array(42) { i ->
            ObservationNode(ref = "cell$i", type = "View", id = calId + "month_view_background", clickable = true)
        },
    )

    private fun calDayEvents(hasEvent: Boolean) = screen(
        calPkg,
        ObservationNode(id = calId + "day_events"),
        *if (hasEvent) arrayOf(
            ObservationNode(ref = "event0", type = "ViewGroup", id = calId + "event_item_holder", clickable = true),
        ) else emptyArray(),
    )

    private fun calEventEditor() = screen(
        calPkg,
        ObservationNode(id = calId + "event_coordinator"),
        ObservationNode(id = calId + "save"),
        ObservationNode(ref = "delete", type = BUTTON, id = calId + "delete", clickable = true),
        ObservationNode(type = EDIT, id = calId + "event_title", text = "Review session"),
    )

    private fun calDeleteConfirm() = screen(
        calPkg,
        ObservationNode(type = "TextView", id = calId + "delete_event_description", text = "Are you sure you want to proceed with the deletion?"),
        ObservationNode(ref = "yes", type = BUTTON, id = "android:id/button1", text = "Yes", clickable = true),
        ObservationNode(ref = "no", type = BUTTON, id = "android:id/button2", text = "No", clickable = true),
    )

    @Test
    fun `simple calendar deletes all events on the relative weekday with approvals`() {
        val anchor = AnchorCatalog.load(listOf("simplecalendarpro")).single()
        val goal = "In Simple Calendar Pro, delete all events scheduled for this Monday."
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("delete_day_events", parsed.kind)
        assertEquals("22", parsed.variables["dayofweek"])
        val store = AnchorApprovalStore()
        var goalNow = goal
        var policy = AnchorDecisionPolicy(goalNow, listOf(anchor), mission = parsed, approvals = store)
        val launch = policy.anchorOn(goalNow, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        val dayCell = policy.anchorOn(goalNow, calMonthHome()) as Decision.Act
        assertEquals("ui.tap", dayCell.action.kind)
        assertEquals("cell22", dayCell.action.ref)
        var deletes = 0
        while (deletes < 2) {
            val open = policy.anchorOn(goalNow, calDayEvents(true)) as Decision.Act
            assertEquals("event0", open.action.ref, "open event $deletes")
            val delete = policy.anchorOn(goalNow, calEventEditor()) as Decision.Act
            assertEquals("delete", delete.action.ref)
            val ask = policy.anchorOn(goalNow, calDeleteConfirm()) as Decision.Ask
            assertTrue(ask.needsApproval, "ask $deletes")
            val yesGoal = "Yes, go ahead"
            val resumed = AnchorDecisionPolicy(yesGoal, listOf(anchor), approvals = store)
            val yes = resumed.anchorOn(yesGoal, calDeleteConfirm()) as Decision.Act
            assertEquals("ui.tap", yes.action.kind)
            assertEquals("yes", yes.action.ref)
            assertNull(yes.then)
            policy = resumed
            goalNow = yesGoal
            deletes += 1
        }
        var done = policy.anchorOn(goalNow, calDayEvents(false))
        var guard = 0
        while (done is Decision.Act && done.action.kind == "ui.observe" && guard++ < 3) {
            done = policy.anchorOn(goalNow, calDayEvents(false))
        }
        assertTrue(done is Decision.Say, "done=$done")
    }

    @Test
    fun `simple calendar maps an absolute October date to its week-grid cell`() {
        val anchor = AnchorCatalog.load(listOf("simplecalendarpro")).single()
        val goal = "In Simple Calendar Pro, delete all the calendar events on 2023-10-27"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("delete_date_events", parsed.kind)
        assertEquals("33", parsed.variables["date"])
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        val dayCell = policy.anchorOn(goal, calMonthHome()) as Decision.Act
        assertEquals("ui.tap", dayCell.action.kind)
        assertEquals("cell33", dayCell.action.ref)
    }

    private fun broccoliRecipeForm(values: Map<String, String> = emptyMap()) = screen(
        broccoliPkg,
        ObservationNode(ref = "title", type = EDIT, id = broccoliId + "new_title", text = values["title"] ?: "Title", clickable = true),
        ObservationNode(ref = "description", type = EDIT, id = broccoliId + "new_description", text = values["description"] ?: "Description", clickable = true),
        ObservationNode(ref = "servings", type = EDIT, id = broccoliId + "new_servings", text = values["servings"] ?: "Servings", clickable = true),
        ObservationNode(ref = "prep", type = EDIT, id = broccoliId + "new_preparation_time", text = values["prep"] ?: "Time", clickable = true),
        ObservationNode(ref = "ingredients", type = EDIT, id = broccoliId + "new_ingredients", text = values["ingredients"] ?: "Ingredients", clickable = true),
        ObservationNode(ref = "directions", type = EDIT, id = broccoliId + "new_directions", text = values["directions"] ?: "Directions", clickable = true),
        ObservationNode(ref = "save", type = BUTTON, id = broccoliId + "button_save_recipe", text = "SAVE", clickable = true),
    )

    @Test
    fun `broccoli adds a recipe from the multiline goal`() {
        val anchor = AnchorCatalog.load(listOf("broccoli")).single()
        val values = mapOf(
            "title" to "Chicken Caesar Salad Wrap",
            "description" to "An ideal recipe for experimenting with different flavors and ingredients.",
            "servings" to "3-4 servings",
            "prep" to "2 hrs",
            "ingredients" to "as desired",
            "directions" to "Toss chopped romaine lettuce with Caesar dressing, grilled chicken strips, and Parmesan cheese. Wrap in a large tortilla. Feel free to substitute with ingredients you have on hand.",
        )
        val goal = "Add the following recipes into the Broccoli app:\nRecipe: ${values["title"]}\n" +
            " description: ${values["description"]}\n servings: ${values["servings"]}\n" +
            " preparationTime: ${values["prep"]}\n ingredients: ${values["ingredients"]}\n" +
            " directions: ${values["directions"]}\n"
        val parsed = MissionParser.parse(anchor, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("add_recipe", parsed.kind)
        val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
        val launch = policy.anchorOn(goal, screen("com.android.launcher", ObservationNode(text = "Home"))) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        val home = screen(
            broccoliPkg,
            ObservationNode(id = broccoliId + "recycler_view"),
            ObservationNode(ref = "fab", type = "ImageButton", id = broccoliId + "fab_recipes", clickable = true),
            ObservationNode(id = broccoliId + "action_search"),
        )
        assertEquals("fab", (policy.anchorOn(goal, home) as Decision.Act).action.ref)
        val blank = broccoliRecipeForm()
        val typeTitle = policy.anchorOn(goal, blank) as Decision.Act
        assertEquals("ui.type", typeTitle.action.kind)
        assertEquals("title", typeTitle.action.ref)
        assertEquals(values["title"], typeTitle.action.text)
        var filled = linkedMapOf("title" to values["title"]!!)
        val fieldOrder = listOf("description", "servings", "prep", "ingredients", "directions")
        for (field in fieldOrder) {
            val type = policy.anchorOn(goal, broccoliRecipeForm(filled)) as Decision.Act
            assertEquals("ui.type", type.action.kind, field)
            assertEquals(field, type.action.ref, field)
            assertEquals(values[field], type.action.text, field)
            filled[field] = values[field]!!
        }
        val save = policy.anchorOn(goal, broccoliRecipeForm(filled)) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("save", save.action.ref)
        assertNotNull(save.then)
        assertTrue(save.then.orEmpty().contains("recipe saved"), save.then.orEmpty())
    }

    private val filesPkg = "com.google.android.documentsui"
    private val filesId = "com.google.android.documentsui:id/"

    private fun filesRootsButton() = ObservationNode(
        ref = "roots",
        type = BUTTON,
        description = "Show roots",
        clickable = true,
        bounds = listOf(0, 128, 147, 254),
    )

    private fun filesFolderRow(ref: String, name: String) = ObservationNode(
        ref = ref,
        type = "LinearLayout",
        id = filesId + "item_root",
        clickable = true,
        bounds = listOf(64, 678, 529, 805),
        children = listOf(
            ObservationNode(ref = "$ref-title", id = "android:id/title", text = name),
        ),
    )

    private fun filesPickerButtons() = listOf(
        ObservationNode(ref = "cancel", type = BUTTON, id = "android:id/button2", text = "CANCEL", clickable = true),
        ObservationNode(id = filesId + "pick_button_overlay", clickable = true),
        ObservationNode(ref = "move", type = BUTTON, id = "android:id/button1", text = "MOVE", clickable = true),
    )

    private fun filesDownloads() = screen(
        filesPkg,
        ObservationNode(id = filesId + "dir_list"),
        ObservationNode(id = filesId + "breadcrumb_text", text = "Downloads"),
        ObservationNode(id = filesId + "header_title", text = "Files in Downloads"),
        filesRootsButton(),
    )

    private fun filesRootsDrawer() = screen(
        filesPkg,
        ObservationNode(id = filesId + "drawer_roots"),
        ObservationNode(id = filesId + "roots_list"),
        ObservationNode(
            ref = "storage",
            type = "LinearLayout",
            clickable = true,
            bounds = listOf(0, 1245, 735, 1350),
            children = listOf(
                ObservationNode(id = "android:id/title", text = "sdk_gphone64_x86_64"),
            ),
        ),
    )

    private fun filesStorageRoot() = screen(
        filesPkg,
        ObservationNode(id = filesId + "dir_list"),
        ObservationNode(id = filesId + "breadcrumb_text", text = "sdk_gphone64_x86_64"),
        ObservationNode(id = filesId + "header_title", text = "Files on sdk_gphone64_x86_64"),
        filesFolderRow("source-row", "Podcasts"),
        filesFolderRow("dest-row", "DCIM"),
    )

    private fun filesSourceFolder(hasFile: Boolean = true, selected: Boolean = false): Observation {
        val nodes = mutableListOf(
            ObservationNode(id = filesId + "dir_list"),
            ObservationNode(id = filesId + "breadcrumb_text", text = "sdk_gphone64_x86_64"),
            ObservationNode(id = filesId + "header_title", text = "Files in Podcasts"),
        )
        if (hasFile) {
            nodes += ObservationNode(
                ref = "file-row",
                type = "LinearLayout",
                id = filesId + "item_root",
                clickable = true,
                bounds = listOf(64, 678, 529, 1279),
                children = listOf(
                    ObservationNode(ref = "file-title", id = "android:id/title", text = "holiday_photos.jpg"),
                ),
            )
        }
        if (!selected) nodes += filesRootsButton()
        return screen(filesPkg, *nodes.toTypedArray())
    }

    private fun filesSelection() = screen(
        filesPkg,
        ObservationNode(id = filesId + "action_mode_bar"),
        ObservationNode(id = filesId + "action_menu_delete"),
        ObservationNode(id = filesId + "icon_check"),
        ObservationNode(id = filesId + "action_bar_title", text = "1 selected"),
        ObservationNode(id = filesId + "dir_list"),
    )

    private fun filesMenu() = screen(
        filesPkg,
        ObservationNode(
            ref = "copy-to",
            type = "LinearLayout",
            clickable = true,
            children = listOf(
                ObservationNode(
                    id = filesId + "title",
                    text = "Copy to\u2026",
                    clickable = false,
                ),
            ),
        ),
        ObservationNode(
            ref = "move-to",
            type = "LinearLayout",
            clickable = true,
            children = listOf(
                ObservationNode(
                    id = filesId + "title",
                    text = "Move to\u2026",
                    clickable = false,
                ),
            ),
        ),
    )

    private fun filesPickerFolder(header: String) = screen(
        filesPkg,
        ObservationNode(id = filesId + "dir_list"),
        ObservationNode(id = filesId + "breadcrumb_text", text = header.removePrefix("Files in ")),
        ObservationNode(id = filesId + "header_title", text = header),
        filesRootsButton(),
        *filesPickerButtons().toTypedArray(),
    )

    private fun filesPickerRoots() = screen(
        filesPkg,
        ObservationNode(id = filesId + "drawer_roots"),
        ObservationNode(id = filesId + "roots_list"),
        ObservationNode(
            ref = "picker-storage",
            type = "LinearLayout",
            clickable = true,
            bounds = listOf(0, 254, 735, 620),
            children = listOf(
                ObservationNode(id = "android:id/title", text = "sdk_gphone64_x86_64"),
            ),
        ),
        *filesPickerButtons().toTypedArray(),
    )

    private fun filesPickerStorage() = screen(
        filesPkg,
        ObservationNode(id = filesId + "dir_list"),
        ObservationNode(id = filesId + "breadcrumb_text", text = "sdk_gphone64_x86_64"),
        ObservationNode(id = filesId + "header_title", text = "Files on sdk_gphone64_x86_64"),
        filesFolderRow("picker-dest", "DCIM"),
        *filesPickerButtons().toTypedArray(),
    )

    private fun filesDestinationFolder(withFile: Boolean = true): Observation {
        val nodes = mutableListOf(
            ObservationNode(id = filesId + "dir_list"),
            ObservationNode(id = filesId + "breadcrumb_text", text = "DCIM"),
            ObservationNode(id = filesId + "header_title", text = "Files in DCIM"),
            filesRootsButton(),
        )
        if (withFile) {
            nodes += ObservationNode(
                ref = "dest-file-row",
                type = "LinearLayout",
                id = filesId + "item_root",
                clickable = true,
                children = listOf(
                    ObservationNode(id = "android:id/title", text = "holiday_photos.jpg"),
                ),
            )
        }
        return screen(filesPkg, *nodes.toTypedArray())
    }

    @Test
    fun `files move mission walks the picker and proves the file in the destination folder`() {
        val files = AnchorCatalog.load(listOf("files")).single()
        val goal = "Move the file holiday_photos.jpg from Podcasts within the sdk_gphone_x86_64 storage area " +
            "to the DCIM within the same sdk_gphone_x86_64 storage area in the Android filesystem."
        val parsed = MissionParser.parse(files, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        var now = 0L
        val policy = AnchorDecisionPolicy(goal, listOf(files), mission = parsed, clock = { now })
        fun advance(obs: Observation): Decision {
            var decision = policy.anchorOn(goal, obs)
            var guard = 0
            while (decision is Decision.Act && decision.action.kind == "ui.wait" && guard++ < 5) {
                now += decision.action.timeoutMs.toLong()
                decision = policy.anchorOn(goal, obs)
            }
            return decision
        }

        assertEquals("roots", (advance(filesDownloads()) as Decision.Act).action.ref)
        assertEquals("storage", (advance(filesRootsDrawer()) as Decision.Act).action.ref)
        assertEquals("source-row", (advance(filesStorageRoot()) as Decision.Act).action.ref)
        assertEquals("file-row", (advance(filesSourceFolder()) as Decision.Act).action.ref)
        val menuTap = advance(filesSelection()) as Decision.Act
        assertEquals("ui.tap", menuTap.action.kind)
        assertEquals(1017, menuTap.action.x)
        assertEquals(191, menuTap.action.y)
        assertEquals("move-to", (advance(filesMenu()) as Decision.Act).action.ref)
        assertEquals("roots", (advance(filesPickerFolder("Files in Downloads")) as Decision.Act).action.ref)
        assertEquals("picker-storage", (advance(filesPickerRoots()) as Decision.Act).action.ref)
        assertEquals("picker-dest", (advance(filesPickerStorage()) as Decision.Act).action.ref)
        assertEquals("move", (advance(filesPickerFolder("Files in DCIM")) as Decision.Act).action.ref)
        assertEquals("roots", (advance(filesSourceFolder(hasFile = false)) as Decision.Act).action.ref)
        assertEquals("storage", (advance(filesRootsDrawer()) as Decision.Act).action.ref)
        assertEquals("dest-row", (advance(filesStorageRoot()) as Decision.Act).action.ref)
        val done = advance(filesDestinationFolder()) as Decision.Say
        assertNull(done.error)
        assertTrue(done.answer.contains("Destination folder list"), done.answer)
    }

    @Test
    fun `joplin todo count searches the folder and counts result checkboxes`() {
        val joplin = AnchorCatalog.load(listOf("joplin")).single()
        val goal = "How many to-dos do I have in the 'Ideas' folder in the Joplin app? " +
            "Express your answer as just a single number."
        val mission = MissionParser.parse(joplin, goal)
        assertEquals("OK", mission.status, mission.reason)
        assertEquals("Ideas", mission.variables["folder"])
        var now = 0L
        val policy = AnchorDecisionPolicy(goal, listOf(joplin), mission = mission, clock = { now })
        val launcher = screen("com.android.launcher", ObservationNode(text = "Home"))
        assertEquals("ui.launch", (policy.anchorOn(goal, launcher) as Decision.Act).action.kind)
        val home = screen(
            "net.cozic.joplin",
            ObservationNode(text = "All notes", bounds = listOf(0, 0, 100, 50)),
            ObservationNode(ref = "search", description = "Search", clickable = true, bounds = listOf(100, 0, 200, 50)),
        )
        val homeDecision = policy.anchorOn(goal, home)
        assertTrue(homeDecision is Decision.Act, "reason=${policy.lastReason}")
        val homeTap = homeDecision as Decision.Act
        assertEquals("ui.tap", homeTap.action.kind)
        assertEquals(150, homeTap.action.x)
        assertEquals(25, homeTap.action.y)
        val search = screen(
            "net.cozic.joplin",
            ObservationNode(ref = "back", description = "Back", clickable = true, bounds = listOf(0, 0, 50, 50)),
            ObservationNode(text = "Search", bounds = listOf(50, 0, 150, 50)),
            ObservationNode(ref = "query", type = EDIT, focused = true, bounds = listOf(0, 60, 200, 110)),
        )
        val typed = policy.anchorOn(goal, search) as Decision.Act
        assertEquals("ui.type", typed.action.kind)
        assertEquals("type:todo notebook: Ideas", typed.action.text)
        val results = screen(
            "net.cozic.joplin",
            ObservationNode(ref = "back", description = "Back", clickable = true, bounds = listOf(0, 0, 50, 50)),
            ObservationNode(ref = "query", type = EDIT, text = "type:todo notebook: Ideas", bounds = listOf(0, 60, 200, 110)),
            ObservationNode(description = "to-do: Recipe Ideas", clickable = true, bounds = listOf(0, 120, 200, 170)),
            ObservationNode(description = "to-do: Financial Plan", clickable = true, bounds = listOf(0, 180, 200, 230)),
            ObservationNode(description = "to-do: Work Tasks", clickable = true, bounds = listOf(0, 240, 200, 290)),
        )
        val wait = policy.anchorOn(goal, results) as Decision.Act
        assertEquals("ui.wait", wait.action.kind)
        assertEquals(1500, wait.action.timeoutMs)
        now += 1500
        val doneDecision = policy.anchorOn(goal, results)
        assertTrue(doneDecision is Decision.Say, "got=$doneDecision reason=${policy.lastReason}")
        val done = doneDecision as Decision.Say
        assertNull(done.error)
        assertEquals("3", done.answer)
    }

    @Test
    fun `audio recorder missions record, optionally name, and save the clip`() {
        val anchor = AnchorCatalog.load(listOf("audiorecorder")).single()
        val launcher = screen("com.android.launcher", ObservationNode(text = "Home"))
        val cases = listOf(
            Pair(
                "Record an audio clip using Audio Recorder app and save it.",
                "",
            ),
            Pair(
                "Record an audio clip and save it with name \"presentation_fGwr.m4a\" using Audio Recorder app.",
                "presentation_fGwr.m4a",
            ),
        )
        for ((goal, fileName) in cases) {
            val parsed = MissionParser.parse(anchor, goal)
            assertEquals("OK", parsed.status, parsed.reason)
            // A used install opens on the saved-clip screen; it must not look done
            // until this mission actually recorded (requires_typed).
            val used = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed)
            val usedStart = used.anchorOn(goal, audioSaved("old_clip")) as Decision.Act
            assertEquals("ui.tap", usedStart.action.kind)
            assertEquals("record", usedStart.action.ref)
            var now = 0L
            val policy = AnchorDecisionPolicy(goal, listOf(anchor), mission = parsed, clock = { now })
            assertEquals(
                "ui.launch",
                (policy.anchorOn(goal, launcher) as Decision.Act).action.kind,
            )
            assertEquals("get-started", (policy.anchorOn(goal, audioWelcome()) as Decision.Act).action.ref)
            assertEquals("apply", (policy.anchorOn(goal, audioSetup()) as Decision.Act).action.ref)
            val start = policy.anchorOn(goal, audioMain()) as Decision.Act
            assertEquals("record", start.action.ref)
            val wait = policy.anchorOn(goal, audioPermissionAsk()) as Decision.Act
            assertEquals("ui.wait", wait.action.kind)
            assertEquals(1500, wait.action.timeoutMs)
            now += 1500
            val afterWait = policy.anchorOn(goal, audioPermissionAsk())
            val deny = if ((afterWait as? Decision.Act)?.action?.kind == "ui.observe") {
                policy.anchorOn(goal, audioPermissionAsk()) as Decision.Act
            } else {
                afterWait as Decision.Act
            }
            assertEquals("deny", deny.action.ref)
            val stop = policy.anchorOn(goal, audioRecording()) as Decision.Act
            assertEquals("stop", stop.action.ref)
            if (fileName.isEmpty()) {
                val save = policy.anchorOn(goal, audioSaveDialog()) as Decision.Act
                assertEquals("save", save.action.ref)
                val done = policy.anchorOn(goal, audioSaved()) as Decision.Say
                assertNull(done.error)
                assertTrue(done.answer.contains("Recording saved"), done.answer)
            } else {
                val type = policy.anchorOn(goal, audioSaveDialog()) as Decision.Act
                assertEquals("ui.type", type.action.kind)
                assertEquals(fileName, type.action.text)
                val save = policy.anchorOn(goal, audioSaveDialog(fileName)) as Decision.Act
                assertEquals("save", save.action.ref)
                val done = policy.anchorOn(goal, audioSaved(fileName)) as Decision.Say
                assertNull(done.error)
                assertTrue(done.answer.contains("Recording saved"), done.answer)
            }
        }
    }
}
