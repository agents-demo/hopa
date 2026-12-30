package com.hopa.backend.identity

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AuthModeTest {
    @Test
    fun `defaults to standalone and parses both modes`() {
        assertEquals(AuthMode.STANDALONE, AuthMode.fromEnvironment(emptyMap()))
        assertEquals(
            AuthMode.STANDALONE,
            AuthMode.fromEnvironment(mapOf("HOPA_AUTH_MODE" to "standalone")),
        )
        assertEquals(
            AuthMode.DIGITALMATE,
            AuthMode.fromEnvironment(mapOf("HOPA_AUTH_MODE" to "digitalmate")),
        )
    }

    @Test
    fun `an invalid mode fails with a clear message`() {
        val error = assertThrows<IllegalArgumentException> {
            AuthMode.fromEnvironment(mapOf("HOPA_AUTH_MODE" to "bogus"))
        }
        assertTrue(error.message!!.contains("HOPA_AUTH_MODE"), error.message)
        assertTrue(error.message!!.contains("bogus"), error.message)
    }
}
