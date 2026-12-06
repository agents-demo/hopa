package com.hopa.catalog.registry

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class GrantStoreTest {
    @TempDir
    lateinit var folder: File

    private var clock = 1_700_000_000_000L

    private fun store(): GrantStore = GrantStore(File(folder, "grants.json"), now = { clock })

    @Test
    fun a_scope_is_allowed_only_after_a_grant() {
        val store = store()
        assertFalse(store.may("com.example.clock", "act"))

        store.grant("com.example.clock", listOf("act"))

        assertTrue(store.may("com.example.clock", "act"))
        assertFalse(store.may("com.example.clock", "pay"))
        assertFalse(store.may("com.example.shop", "act"))
    }

    @Test
    fun revoke_fails_closed_and_stays_visible() {
        val store = store()
        store.grant("com.example.clock", listOf("act"))
        store.revoke("com.example.clock")

        assertFalse(store.may("com.example.clock", "act"))
        val record = store.list().single()
        assertTrue(record.revoked)
        assertTrue(record.scopes.isEmpty())
    }

    @Test
    fun an_expired_grant_is_refused() {
        val store = store()
        store.grant("com.example.clock", listOf("act"), expiresAt = clock + 1_000)

        clock += 1_001

        assertFalse(store.may("com.example.clock", "act"))
    }

    @Test
    fun the_store_keeps_no_token_text() {
        val store = store()
        store.grant("com.example.clock", listOf("act"))

        val raw = File(folder, "grants.json").readText()

        assertTrue(raw.contains("com.example.clock"))
        assertFalse(raw.contains("token", ignoreCase = true))
    }

    @Test
    fun an_action_that_used_a_grant_writes_an_audit_line() {
        val store = store()
        store.grant("com.example.clock", listOf("act"))

        store.audit(
            "com.example.clock",
            "act",
            "showStopwatch",
            "run-1",
            2,
            provider = "acme",
            status = 200,
        )

        val line = File(folder, "grant-audit.txt").readText()
        assertTrue(line.contains("com.example.clock"))
        assertTrue(line.contains("showStopwatch"))
        assertTrue(line.contains("run-1"))
        assertTrue(line.contains("acme"))
        assertTrue(line.contains("200"))
        assertFalse(line.contains("token", ignoreCase = true))
    }

    @Test
    fun a_revoked_grant_writes_no_audit_line() {
        val store = store()
        store.grant("com.example.clock", listOf("act"))
        store.revoke("com.example.clock")

        store.audit("com.example.clock", "act", "showStopwatch", "run-1", 2)

        assertFalse(File(folder, "grant-audit.txt").exists())
    }

    @Test
    fun clearing_the_store_removes_every_consent() {
        val store = store()
        store.grant("com.example.clock", listOf("act"))

        store.clear()

        assertTrue(store.list().isEmpty())
        assertFalse(store.may("com.example.clock", "act"))
    }
}
