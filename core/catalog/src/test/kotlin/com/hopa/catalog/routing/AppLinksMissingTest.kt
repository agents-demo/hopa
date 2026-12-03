package com.hopa.catalog.routing

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppLinksMissingTest {

    @Test
    fun `a missing known app names its package and store page`() {
        val hint = AppLinks.missingAppHint("com.whatsapp")

        assertTrue(hint.contains("com.whatsapp is not installed"))
        assertTrue(hint.contains("https://play.google.com/store/apps/details?id=com.whatsapp"))
        assertTrue(hint.contains("ask before opening"))
    }

    @Test
    fun `an identifier that is not a package has no store page`() {
        val hint = AppLinks.missingAppHint("WhatsApp")

        assertFalse(hint.contains("play.google.com"))
        assertTrue(hint.contains("web fallback"))
    }
}
