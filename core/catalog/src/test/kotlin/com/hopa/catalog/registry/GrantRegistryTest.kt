package com.hopa.catalog.registry

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GrantRegistryTest {

    private val app = "com.example.flights"

    @Test
    fun nothing_is_allowed_before_a_grant() {
        val registry = GrantRegistry()

        assertFalse(registry.may(app, "book", 1_000))
        assertNull(registry.use(app, "book", "app.function:book", 1_000))
    }

    @Test
    fun a_grant_allows_only_the_scopes_it_names() {
        val registry = GrantRegistry()
        registry.grant(app, listOf("read", "book"), at = 1_000)

        assertTrue(registry.may(app, "read", 1_001))
        assertTrue(registry.may(app, "book", 1_001))
        assertFalse(registry.may(app, "transfer", 1_001))
    }

    @Test
    fun an_expired_grant_fails_closed() {
        val registry = GrantRegistry()
        registry.grant(app, listOf("read"), at = 1_000, expiresAt = 5_000)

        assertTrue(registry.may(app, "read", 4_999))
        assertFalse(registry.may(app, "read", 5_000))
    }

    @Test
    fun revoke_stops_the_next_action_and_the_list_still_shows_it() {
        val registry = GrantRegistry()
        registry.grant(app, listOf("read"), at = 1_000)
        registry.revoke(app, at = 2_000)

        assertFalse(registry.may(app, "read", 2_001))
        assertNull(registry.use(app, "read", "app.function:read", 2_001))
        val visible = registry.visible().single()
        assertEquals(true, visible.revoked)
        assertTrue(visible.scopes.isEmpty())
    }

    @Test
    fun revoking_one_app_does_not_touch_another() {
        val registry = GrantRegistry()
        registry.grant(app, listOf("read"), at = 1_000)
        registry.grant("com.example.shop", listOf("read"), at = 1_000)
        registry.revoke(app, at = 2_000)

        assertFalse(registry.may(app, "read", 2_001))
        assertTrue(registry.may("com.example.shop", "read", 2_001))
    }

    @Test
    fun an_action_that_used_a_grant_leaves_an_audit_line_without_a_token() {
        val registry = GrantRegistry()
        registry.grant(app, listOf("book"), at = 1_000)

        val line = registry.use(app, "book", "app.function:book", 1_500)!!

        assertTrue(line.contains("app=$app"))
        assertTrue(line.contains("scope=book"))
        assertTrue(line.contains("action=app.function:book"))
        assertFalse(line.contains("token"))
    }
}
