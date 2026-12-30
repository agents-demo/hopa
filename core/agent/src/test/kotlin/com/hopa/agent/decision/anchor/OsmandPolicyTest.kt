package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorCatalog
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/** OsmAnd favorite/marker flows and the refined-search capture on the shipped graph. */
class OsmandPolicyTest {
    private val app = AnchorCatalog.load(listOf("osmand")).single()
    private val pkg = "net.osmand"
    private val id = "$pkg:id/"
    private val location = "Haharash 4 Hod Hasharon"
    private val goal = "Add a favorite location marker for $location"

    private fun screen(vararg children: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2179),
        app = pkg,
        tree = ObservationNode(ref = "root", type = "root", children = children.toList()),
    )

    private fun results(query: String, rowText: String, rowRef: String = "result") = screen(
        ObservationNode(id = id + "searchEditText", text = query, type = "android.widget.EditText"),
        ObservationNode(
            ref = rowRef,
            id = id + "searchListItemLayout",
            clickable = true,
            bounds = listOf(40, 400, 1000, 520),
            children = listOf(
                ObservationNode(
                    ref = rowRef + "_title",
                    id = id + "title",
                    text = rowText,
                    bounds = listOf(147, 475, 838, 532),
                ),
            ),
        ),
    )

    private fun decide(policy: AnchorDecisionPolicy, observation: Observation, now: () -> Long): Decision =
        runBlocking {
            policy.decide(
                DecisionInput(context = TurnContext(goal = goal), observation = observation, step = 0),
            ).decision
        }

    private fun settled(policy: AnchorDecisionPolicy, observation: Observation, clock: LongArray): Decision {
        var decision = decide(policy, observation) { clock[0] }
        var rounds = 0
        while (decision is Decision.Act && rounds < 10) {
            val kind = decision.action.kind
            if (kind == "ui.wait") {
                clock[0] += decision.action.timeoutMs.toLong()
            } else if (kind != "ui.observe") {
                break
            }
            rounds++
            decision = decide(policy, observation) { clock[0] }
        }
        return decision
    }

    @Test
    fun `liechtenstein town marker prompts search by coordinates`() {
        val anchor = AnchorCatalog.load(listOf("osmand")).single()
        val parsed = com.hopa.decision.anchor.MissionParser.parse(
            anchor,
            "Add a location marker for Planken, Liechtenstein",
        )
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("add_marker", parsed.kind)
        assertEquals("47.1858882, 9.5452201", parsed.variables["location"])
    }

    @Test
    fun `refined results capture the search text and tap the matching row`() {
        val clock = longArrayOf(0L)
        val policy = AnchorDecisionPolicy(goal, listOf(app), clock = { clock[0] })
        // First observe the requested-location results so the history has s3.
        val first = settled(policy, results(location, "$location, Israel"), clock)
        assertEquals("ui.tap", (first as Decision.Act).action.kind)

        // Refined results reached from s3: the search box holds the refined
        // query and the row matches it; the capture must drive the selector.
        val tap = settled(policy, results("Haharash 4", "$location, Israel"), clock) as Decision.Act
        assertEquals("ui.tap", tap.action.kind)
        assertEquals("result", tap.action.ref)
    }

    @Test
    fun `refined results fall back to the top row when the query matches no row`() {
        val clock = longArrayOf(0L)
        val policy = AnchorDecisionPolicy(goal, listOf(app), clock = { clock[0] })
        settled(policy, results(location, "$location, Israel"), clock)

        val tap = settled(policy, results("Haharash 4", "Somewhere else", rowRef = "fallback"), clock)
            as Decision.Act
        assertEquals("ui.tap", tap.action.kind)
        assertEquals("fallback", tap.action.ref)
        // The failed query_text candidate must not leave its capture behind.
        val field = AnchorDecisionPolicy::class.java.getDeclaredField("variables")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val vars = field.get(policy) as Map<String, String>
        assertFalse(vars.containsKey("query_text"), "$vars")
    }
}
