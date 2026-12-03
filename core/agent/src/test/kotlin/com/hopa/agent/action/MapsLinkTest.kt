package com.hopa.agent.action

import com.hopa.contracts.wire.Action
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MapsLinkTest {

    @Test
    fun `an unsupported navigation scheme becomes a maps directions link`() {
        val action = Action(kind = "system.openLink", url = "google.navigation:q=Dizengoff 50")

        val rewritten = MapsLink.rewrite(action, "Navigate to Dizengoff 50, Tel Aviv")

        val url = rewritten.url.orEmpty()
        assertTrue(url.startsWith("https://www.google.com/maps/dir/?api=1&destination="))
        assertTrue(url.contains("Dizengoff+50"))
    }

    @Test
    fun `an https link is left as it is`() {
        val action = Action(
            kind = "system.openLink",
            url = "https://www.google.com/maps/dir/?api=1&destination=Dizengoff+50",
        )

        assertSame(action, MapsLink.rewrite(action, "Navigate to Dizengoff 50, Tel Aviv"))
    }

    @Test
    fun `a goal that is not about navigation is left alone`() {
        val action = Action(kind = "system.openLink", url = "google.navigation:q=Dizengoff 50")

        assertSame(action, MapsLink.rewrite(action, "Open my calendar"))
    }

    @Test
    fun `the destination keeps the city`() {
        assertEquals(
            "Dizengoff 50, Tel Aviv",
            MapsLink.destination("Navigate to Dizengoff 50, Tel Aviv."),
        )
    }
}
