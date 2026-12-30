package com.hopa.decision.anchor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The generated model-facing manifest covers every shipped anchor app cleanly. */
class AnchorCapabilityCatalogTest {
    @Test
    fun `every shipped anchor has a capability entry`() {
        val capabilities = AnchorCapabilityCatalog.load()
        assertEquals(AnchorCatalog.APPS.size, capabilities.size)
        assertEquals(AnchorCatalog.APPS.toSet(), capabilities.map { it.id }.toSet())
    }

    @Test
    fun `capability prompts carry clean mission shapes and no regexes`() {
        val capabilities = AnchorCapabilityCatalog.load()
        val compact = AnchorCapabilityCatalog.compactDigest(capabilities)
        val inline = AnchorCapabilityCatalog.inlineDigest(capabilities)
        assertFalse(compact.contains("(?P<"), compact)
        assertFalse(inline.contains("(?P<"), inline)
        val gemini = capabilities.single { it.id == "gemini" }
        val detail = AnchorCapabilityCatalog.detail(gemini)
        assertTrue(detail.contains("Share generated picture on {app} to {contact}"), detail)
        assertTrue(gemini.sends)
        assertTrue(capabilities.single { it.id == "maps" }.values.contains("eta"))
    }

    @Test
    fun `OsmAnd location missions stay general text fields`() {
        val capabilities = AnchorCapabilityCatalog.load()
        val osmand = capabilities.single { it.id == "osmand" }
        assertTrue(osmand.missions.all { it.fields == mapOf("location" to "text") })
        assertTrue(
            osmand.missions.all { it.choices.isEmpty() },
            "OsmAnd must not ship dataset-dependent location choices",
        )
    }

    @Test
    fun `Tasks date missions stay general date fields`() {
        val capabilities = AnchorCapabilityCatalog.load()
        val tasks = capabilities.single { it.id == "tasks" }
        assertTrue(tasks.missions.all { it.choices.isEmpty() }, "Tasks must not ship fixed date choices")
        assertEquals(
            mapOf("date" to "date"),
            tasks.missions.single { it.kind == "tasks_due_on_date" }.fields,
        )
        assertEquals(
            mapOf("date" to "date"),
            tasks.missions.single { it.kind == "tasks_completed_for_date" }.fields,
        )
    }

    @Test
    fun `OpenTracks capability templates match the approved Show prompts`() {
        val capabilities = AnchorCapabilityCatalog.load()
        val opentracks = capabilities.single { it.id == "opentracks" }
        val expected = setOf(
            "Show activities on {date}",
            "Show duration of {category} on {date}",
            "Show number of activity {category} this week",
            "Show longest distance in {category} this week",
            "Show total duration of {category} this week",
            "Show total distance covered for {category} from {start_date} to {end_date}",
        )
        assertEquals(expected, opentracks.missions.flatMap { it.templates }.toSet())
        assertTrue(opentracks.missions.all { it.choices.isEmpty() }, "OpenTracks must not ship fixed date choices")
        val texts = opentracks.missions.flatMap { it.templates + it.examples }
        assertFalse(texts.any { "OpenTracks" in it }, texts.joinToString("\n"))
    }
}
