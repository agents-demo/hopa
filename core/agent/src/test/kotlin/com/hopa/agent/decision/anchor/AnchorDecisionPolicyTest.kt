package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.MissionParser
import com.hopa.decision.anchor.ScreenMatcher
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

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
        *rows,
        ObservationNode(ref = "e2", type = BUTTON, id = g + "compose_button", text = "Compose", clickable = true),
    )

    private fun policy(goal: String) = AnchorDecisionPolicy(goal, listOf(app))

    private fun AnchorDecisionPolicy.on(goal: String, observation: Observation?): Decision = runBlocking {
        decide(DecisionInput(context = TurnContext(goal = goal), observation = observation, step = 0)).decision
    }

    @Test
    fun `inbox and a send prompt tap Compose`() {
        val act = policy(send).on(send, inbox()) as Decision.Act
        assertEquals("ui.tap", act.action.kind)
        assertEquals("e2", act.action.ref)
    }

    @Test
    fun `the finished draft is sent without asking`() {
        val act = policy(send).on(send, draft("a@b.com", "Lunch", "see you at 1")) as Decision.Act
        assertEquals("ui.tap", act.action.kind)
        assertEquals("e3", act.action.ref)
    }

    @Test
    fun `an approval transition is a question, never a tap`() {
        // A delete will be marked like this; here Send stands in for it.
        val states = app.graph.states.mapValues { (_, state) ->
            state.copy(transitions = state.transitions.map { it.copy(approval = it.outward) })
        }
        val guarded = app.copy(graph = app.graph.copy(states = states))
        val decision = AnchorDecisionPolicy(send, listOf(guarded)).on(send, draft("a@b.com", "Lunch", "see you at 1"))
        val ask = decision as Decision.Ask
        assertTrue(ask.answer.contains("Nothing was done"))
    }

    @Test
    fun `a similar recipient is not the draft`() {
        assertEquals(Decision.NoPath, policy(send).on(send, draft("dana@b.com", "Lunch", "see you at 1")))
    }

    @Test
    fun `another app in front is opened first`() {
        val act = policy(send).on(send, screen("com.android.launcher")) as Decision.Act
        assertEquals("ui.launch", act.action.kind)
        assertEquals(gmail, act.action.app)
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
        assertEquals(listOf("anchors: unknown screen"), outcome.handoffs)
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
}
