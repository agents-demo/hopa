package com.hopa.stores

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class LinkedAccountStoreTest {
    @TempDir
    lateinit var folder: File

    private var clock = 1_700_000_000_000L

    private fun store(): LinkedAccountStore = LinkedAccountStore(File(folder, "linked-accounts.json"), now = { clock })

    @Test
    fun `a linked account allows only its scopes`() {
        val store = store()
        assertFalse(store.may("google", "read"))

        store.link("google", "com.example.app", listOf("read", "act"))

        assertTrue(store.may("google", "read"))
        assertTrue(store.may("google", "act"))
        assertFalse(store.may("google", "pay"))
        assertFalse(store.may("other", "read"))
    }

    @Test
    fun `revoke fails closed and stays visible`() {
        val store = store()
        store.link("google", "com.example.app", listOf("read"))
        store.revoke("google")

        assertFalse(store.may("google", "read"))
        val account = store.list().single()
        assertTrue(account.revoked)
        assertTrue(account.scopes.isEmpty())
    }

    @Test
    fun `an expired account is refused`() {
        val store = store()
        store.link("google", "com.example.app", listOf("read"), expiresAt = clock + 1_000)

        clock += 1_001

        assertFalse(store.may("google", "read"))
    }

    @Test
    fun `the file carries no token text`() {
        val store = store()
        store.link("google", "com.example.app", listOf("read"))

        val raw = File(folder, "linked-accounts.json").readText()

        assertTrue(raw.contains("google"))
        assertFalse(raw.contains("token", ignoreCase = true))
    }

    @Test
    fun `linking the same provider replaces its record`() {
        val store = store()
        store.link("google", "com.example.app", listOf("read"))
        store.link("google", "com.example.app", listOf("read", "act"))

        assertEquals(listOf("read", "act"), store.list().single().scopes)
    }

    @Test
    fun `clear removes every linked account`() {
        val store = store()
        store.link("google", "com.example.app", listOf("read"))

        store.clear()

        assertTrue(store.list().isEmpty())
        assertFalse(store.may("google", "read"))
    }
}
