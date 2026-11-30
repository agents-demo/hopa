package com.hopa.catalog.routing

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
}
