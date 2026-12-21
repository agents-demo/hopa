package com.hopa.agent.plan

import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.ScenarioCatalog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The known scenario chains (ADR-0037): the trigger's groups fill the step
 * templates, and a template only applies when every filled mission parses
 * against the anchor app's own patterns.
 */
class ScenarioTemplatesTest {
    private val templates = ScenarioCatalog.load()
    private val anchors = AnchorCatalog.load()

    private val prompt =
        "Find public transport route from 'Haifa Duchifat 8' to " +
            "'Tel-Aviv Arlozorov 22'. Send the ETA to recipient@example.com"

    /** The plan document's own test-case line, with its quotes. */
    private val quotedPrompt =
        "7. As a test case try \"Find public transport route from \"Haifa Duchifat 8\" to " +
            "\"Tel-Aviv Arlozorov 22\". Send the ETA to recipient@example.com\""

    @Test
    fun `the test prompt matches the shipped scenario`() {
        val plan = ScenarioTemplates.match(templates, anchors, prompt)

        assertNotNull(plan)
        assertEquals(2, plan!!.steps.size)
        assertEquals("maps", plan.steps[0].app)
        assertEquals(
            "navigate from Haifa Duchifat 8 to Tel-Aviv Arlozorov 22 by public transport",
            plan.steps[0].mission,
        )
        assertEquals("gmail", plan.steps[1].app)
        assertEquals(
            "send an email to recipient@example.com with subject " +
                "\"Public transport ETA\" saying " +
                "\"<result:maps.eta>. Departure and arrival: <result:maps.departure>.\"",
            plan.steps[1].mission,
        )
        assertEquals(listOf("maps.eta", "maps.departure"), plan.steps[1].needs)
        assertTrue(plan.steps[1].outward)
        assertTrue(plan.hasOutward)
    }

    @Test
    fun `a natural arrival-time email prompt matches the scenario`() {
        val plan = ScenarioTemplates.match(
            templates,
            anchors,
            "Find public transport route from \"Haifa Duchifat 8\" to " +
                "\"Tel-Aviv Arlozorov 22\". Send the an email message to " +
                "recipient@example.com and indicate my arrivel time.",
        )

        assertNotNull(plan)
        assertEquals(
            "navigate from Haifa Duchifat 8 to Tel-Aviv Arlozorov 22 by public transport",
            plan!!.steps[0].mission,
        )
        assertEquals(
            "send an email to recipient@example.com with subject " +
                "\"Public transport ETA\" saying " +
                "\"<result:maps.eta>. Departure and arrival: <result:maps.departure>.\"",
            plan.steps[1].mission,
        )
        assertEquals(listOf("maps.eta", "maps.departure"), plan.steps[1].needs)
    }

    @Test
    fun `a route without the send does not match the scenario`() {
        assertNull(
            ScenarioTemplates.match(
                templates,
                anchors,
                "Find a public transport route from A to B",
            ),
        )
    }

    @Test
    fun `a prompt without the transport mode does not match the scenario`() {
        assertNull(
            ScenarioTemplates.match(
                templates,
                anchors,
                "Send the ETA from A to B to recipient@example.com",
            ),
        )
    }

    @Test
    fun `quotes around the addresses are writing marks, not values`() {
        val plan = ScenarioTemplates.match(
            templates,
            anchors,
            "Find public transport route from \"Haifa Duchifat 8\" to " +
                "\"Tel-Aviv Arlozorov 22\". Send the ETA to recipient@example.com",
        )

        assertNotNull(plan)
        assertEquals(
            "navigate from Haifa Duchifat 8 to Tel-Aviv Arlozorov 22 by public transport",
            plan!!.steps[0].mission,
        )
    }

    @Test
    fun `a prompt without the quotes still matches`() {
        val plan = ScenarioTemplates.match(
            templates,
            anchors,
            "Find public transport route from Haifa Duchifat 8 to Tel-Aviv Arlozorov 22. " +
                "Send the ETA to recipient@example.com",
        )

        assertNotNull(plan)
        assertEquals(
            "navigate from Haifa Duchifat 8 to Tel-Aviv Arlozorov 22 by public transport",
            plan!!.steps[0].mission,
        )
    }

    @Test
    fun `a prompt with no space after the period still matches`() {
        val plan = ScenarioTemplates.match(
            templates,
            anchors,
            "Find public transport route from Haifa Duchifat 8 to Tel-Aviv Arlozorov 22." +
                "Send the ETA to recipient@example.com",
        )

        assertNotNull(plan)
        assertEquals(
            "navigate from Haifa Duchifat 8 to Tel-Aviv Arlozorov 22 by public transport",
            plan!!.steps[0].mission,
        )
        assertEquals(
            "send an email to recipient@example.com with subject " +
                "\"Public transport ETA\" saying " +
                "\"<result:maps.eta>. Departure and arrival: <result:maps.departure>.\"",
            plan.steps[1].mission,
        )
    }

    @Test
    fun `the plan document's own quoted test line matches`() {
        val plan = ScenarioTemplates.match(templates, anchors, quotedPrompt)

        assertNotNull(plan)
        assertEquals(
            "navigate from Haifa Duchifat 8 to Tel-Aviv Arlozorov 22 by public transport",
            plan!!.steps[0].mission,
        )
        assertEquals(
            "send an email to recipient@example.com with subject " +
                "\"Public transport ETA\" saying " +
                "\"<result:maps.eta>. Departure and arrival: <result:maps.departure>.\"",
            plan.steps[1].mission,
        )
    }

    @Test
    fun `the gemini picture-to-whatsapp scenario matches its combined prompt`() {
        val plan = ScenarioTemplates.match(
            templates,
            anchors,
            "Add recent picture to Gemini, write prompt \"draw a red apple\", " +
                "then share generated picture on WhatsApp to Yoni",
        )

        assertNotNull(plan)
        assertEquals(listOf("gemini", "gemini", "gemini"), plan!!.steps.map { it.app })
        assertEquals("add recent picture to gemini", plan.steps[0].mission)
        assertEquals("write prompt \"draw a red apple\"", plan.steps[1].mission)
        assertEquals("share generated picture on WhatsApp to Yoni", plan.steps[2].mission)
        assertTrue(plan.hasOutward)
    }

    @Test
    fun `no scenario applies to an unknown app chain`() {
        // A template whose step names an app without anchor data does not apply.
        assertNull(
            ScenarioTemplates.match(
                ScenarioCatalog.load(),
                AnchorCatalog.load(listOf("maps")),
                prompt,
            ),
        )
    }
}
