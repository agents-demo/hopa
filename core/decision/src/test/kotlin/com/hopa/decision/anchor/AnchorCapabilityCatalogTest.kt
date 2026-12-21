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
}
