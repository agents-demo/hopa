package com.hopa.catalog.routing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppLinkCatalogueTest {

    @Test
    fun a_maps_route_encodes_the_destination() {
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=Herzl+12%2C+Tel+Aviv",
            AppLinkCatalogue.mapsRoute("Herzl 12, Tel Aviv"),
        )
    }

    @Test
    fun a_whatsapp_link_keeps_only_digits() {
        assertEquals(
            "https://wa.me/972501234567?text=See+you+at+19%3A00",
            AppLinkCatalogue.whatsAppChat("+972 50-123-4567", "See you at 19:00"),
        )
    }

    @Test
    fun a_telegram_link_drops_the_at_sign() {
        assertEquals("https://t.me/liat", AppLinkCatalogue.telegramUser("@liat"))
    }

    @Test
    fun an_uber_link_encodes_the_dropoff() {
        val link = AppLinkCatalogue.uberRide("Herzl 12, Tel Aviv")
        assertTrue(link.startsWith("https://m.uber.com/ul/?"))
        assertTrue(link.endsWith("dropoff[formatted_address]=Herzl+12%2C+Tel+Aviv"))
    }

    @Test
    fun an_opentable_link_uses_the_slug() {
        assertEquals(
            "https://www.opentable.com/r/blue-cafe-tel-aviv",
            AppLinkCatalogue.openTable("/blue-cafe-tel-aviv"),
        )
    }

    @Test
    fun every_built_link_passes_the_allowlist() {
        assertTrue(AppLinks.isSafe(AppLinkCatalogue.mapsRoute("Herzl 12")))
        assertTrue(AppLinks.isSafe(AppLinkCatalogue.whatsAppChat("972501234567")))
        assertTrue(AppLinks.isSafe(AppLinkCatalogue.telegramUser("liat")))
        assertTrue(AppLinks.isSafe(AppLinkCatalogue.uberRide("Herzl 12")))
        assertTrue(AppLinks.isSafe(AppLinkCatalogue.openTable("blue-cafe")))
    }

    @Test
    fun a_whatsapp_link_without_a_number_is_refused() {
        assertThrows(IllegalArgumentException::class.java) {
            AppLinkCatalogue.whatsAppChat("no digits")
        }
    }
}
