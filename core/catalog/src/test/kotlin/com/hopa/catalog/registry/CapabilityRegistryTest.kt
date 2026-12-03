package com.hopa.catalog.registry

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CapabilityRegistryTest {

    private val send = CapabilityAction(
        app = "com.example.chat",
        action = "system.sendMessage",
        parameters = listOf("text"),
        version = "1.2",
    )

    @Test
    fun a_known_action_on_the_same_version_is_allowed() {
        val check = CapabilityRegistry.check(listOf(send), "com.example.chat", "system.sendMessage", "1.2")

        assertTrue(check.allowed)
        assertEquals("", check.reason)
    }

    @Test
    fun an_unknown_action_is_refused_with_a_reason() {
        val check = CapabilityRegistry.check(listOf(send), "com.example.chat", "system.call", "1.2")

        assertFalse(check.allowed)
        assertTrue(check.reason.contains("does not know"))
    }

    @Test
    fun a_changed_version_is_refused_before_the_action_runs() {
        val check = CapabilityRegistry.check(listOf(send), "com.example.chat", "system.sendMessage", "2.0")

        assertFalse(check.allowed)
        assertTrue(check.reason.contains("changed from 1.2 to 2.0"))
    }

    @Test
    fun an_entry_marked_unavailable_keeps_its_own_reason() {
        val blocked = send.copy(available = false, reason = "the app is disabled")

        val check = CapabilityRegistry.check(listOf(blocked), "com.example.chat", "system.sendMessage", "1.2")

        assertFalse(check.allowed)
        assertEquals("the app is disabled", check.reason)
    }

    @Test
    fun a_blank_version_on_either_side_is_not_a_mismatch() {
        val check = CapabilityRegistry.check(listOf(send), "com.example.chat", "system.sendMessage", "")
        val noVersion = CapabilityRegistry.check(
            listOf(send.copy(version = "")),
            "com.example.chat",
            "system.sendMessage",
            "2.0",
        )

        assertTrue(check.allowed)
        assertTrue(noVersion.allowed)
    }
}
