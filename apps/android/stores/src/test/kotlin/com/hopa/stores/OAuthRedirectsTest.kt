package com.hopa.stores

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OAuthRedirectsTest {
    @Test
    fun `a code and state are read from the redirect`() {
        val redirect = OAuthRedirects.parse("hopa://oauth?code=abc%2F1&state=s1")

        assertEquals("abc/1", redirect!!.code)
        assertEquals("s1", redirect.state)
        assertEquals("", redirect.error)
    }

    @Test
    fun `an error is read without a code`() {
        val redirect = OAuthRedirects.parse("hopa://oauth?error=access_denied&state=s1")

        assertEquals("", redirect!!.code)
        assertEquals("access_denied", redirect.error)
        assertEquals("s1", redirect.state)
    }

    @Test
    fun `a redirect without code or error is ignored`() {
        assertNull(OAuthRedirects.parse("hopa://oauth?state=s1"))
        assertNull(OAuthRedirects.parse("hopa://oauth"))
        assertNull(OAuthRedirects.parse(""))
        assertNull(OAuthRedirects.parse(null))
    }
}
