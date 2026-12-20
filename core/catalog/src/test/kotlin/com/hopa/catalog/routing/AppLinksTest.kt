package com.hopa.catalog.routing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppLinksTest {

    @Test
    fun web_and_system_links_are_allowed() {
        assertTrue(AppLinks.isSafe("https://wa.me/972501234567?text=hello"))
        assertTrue(AppLinks.isSafe("http://example.com/booking?id=1"))
        assertTrue(AppLinks.isSafe("tel:+972501234567"))
        assertTrue(AppLinks.isSafe("mailto:help@example.com"))
        assertTrue(AppLinks.isSafe("ms-settings:network-wifi"))
    }

    @Test
    fun real_app_schemes_are_allowed() {
        assertTrue(AppLinks.isSafe("whatsapp://send?text=hello"))
        assertTrue(AppLinks.isSafe("tg://resolve?domain=liat"))
        assertTrue(AppLinks.isSafe("waze://?ll=32.08,34.78&navigate=yes"))
        assertTrue(AppLinks.isSafe("uber://?action=setPickup"))
    }

    @Test
    fun arbitrary_intents_files_and_scripts_are_refused() {
        assertFalse(AppLinks.isSafe("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(AppLinks.isSafe("file:///sdcard/secret.txt"))
        assertFalse(AppLinks.isSafe("content://com.example.provider/rows"))
        assertFalse(AppLinks.isSafe("javascript:alert(1)"))
        assertFalse(AppLinks.isSafe("java\nscript:alert(1)"))
        assertFalse(AppLinks.isSafe("https://exa mple.com"))
        assertFalse(AppLinks.isSafe(""))
        assertFalse(AppLinks.isSafe("custom://unknown"))
    }

    @Test
    fun known_hosts_and_schemes_map_to_their_packages() {
        assertEquals("com.whatsapp", AppLinks.targetPackage("https://wa.me/972501234567"))
        assertEquals("com.whatsapp", AppLinks.targetPackage("whatsapp://send?text=hi"))
        assertEquals("org.telegram.messenger", AppLinks.targetPackage("https://t.me/liat"))
        assertEquals("com.waze", AppLinks.targetPackage("waze://?ll=32.08,34.78"))
        assertEquals("com.ubercab", AppLinks.targetPackage("https://m.uber.com/looking"))
        assertEquals("me.lyft.android", AppLinks.targetPackage("lyft://ridetype"))
        assertEquals("com.android.vending", AppLinks.targetPackage("market://details?id=x"))
    }

    @Test
    fun google_maps_links_open_the_maps_app() {
        assertEquals(
            "com.google.android.apps.maps",
            AppLinks.targetPackage("https://www.google.com/maps/dir/?api=1&destination=1600+Amphitheatre+Parkway"),
        )
        assertEquals(
            "com.google.android.apps.maps",
            AppLinks.targetPackage("https://maps.google.com/?q=coffee"),
        )
        assertEquals(null, AppLinks.targetPackage("https://www.google.com/search?q=maps"))
        assertEquals("com.google.android.apps.maps", AppLinks.targetPackage("geo:32.08,34.78"))
    }

    @Test
    fun anchor_apps_and_instagram_links_target_their_packages() {
        assertEquals("com.google.android.gm", AppLinks.targetPackage("mailto:help@example.com"))
        assertEquals(
            "com.google.android.gm",
            AppLinks.targetPackage("https://mail.google.com/mail/u/0/#inbox"),
        )
        assertEquals(
            "com.google.android.calendar",
            AppLinks.targetPackage("https://calendar.google.com/calendar/r/day/2026/12/17"),
        )
        assertEquals(
            "com.agoda.mobile.consumer",
            AppLinks.targetPackage("https://www.agoda.com/city/tel-aviv.html"),
        )
        assertEquals(
            "com.instagram.android",
            AppLinks.targetPackage("https://www.instagram.com/instagram/"),
        )
        assertEquals("com.instagram.android", AppLinks.targetPackage("https://ig.me/m/foo"))
        assertEquals(
            "com.whatsapp",
            AppLinks.targetPackage("https://chat.whatsapp.com/ABCDEF123456"),
        )
        assertEquals(
            "com.whatsapp",
            AppLinks.targetPackage("https://www.whatsapp.com/channel/0029Va1234567890"),
        )
        assertEquals(
            "com.whatsapp",
            AppLinks.targetPackage("https://event.whatsapp.com/v1/abc123"),
        )
        assertEquals(
            "com.whatsapp",
            AppLinks.targetPackage("https://call.whatsapp.com/voice/abc123"),
        )
    }

    @Test
    fun unknown_links_use_the_system_chooser() {
        assertEquals(null, AppLinks.targetPackage("https://example.com/booking"))
        assertEquals(null, AppLinks.targetPackage("tel:+972501234567"))
        assertEquals(null, AppLinks.targetPackage(""))
    }

    @Test
    fun an_app_lists_the_links_it_is_known_to_answer() {
        val whatsapp = AppLinks.linksFor("com.whatsapp")
        assertTrue(whatsapp.contains("whatsapp://\u2026"))
        assertTrue(whatsapp.contains("https://wa.me/\u2026"))
        assertTrue(whatsapp.contains("https://api.whatsapp.com/\u2026"))
        assertTrue(whatsapp.contains("https://chat.whatsapp.com/\u2026"))
        assertTrue(whatsapp.contains("https://call.whatsapp.com/\u2026"))
        assertTrue(whatsapp.contains("https://event.whatsapp.com/\u2026"))
        assertTrue(whatsapp.contains("https://whatsapp.com/\u2026"))

        val telegram = AppLinks.linksFor("org.telegram.messenger")
        assertTrue(telegram.contains("tg://\u2026"))
        assertTrue(telegram.contains("https://t.me/\u2026"))

        assertTrue(AppLinks.linksFor("com.example.plain").isEmpty())
    }
}
