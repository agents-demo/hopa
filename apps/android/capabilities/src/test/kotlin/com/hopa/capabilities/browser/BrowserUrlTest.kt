package com.hopa.capabilities.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class BrowserUrlTest {

    @Test
    fun a_plain_https_page_is_allowed() {
        assertEquals(
            "https://example.com/path?q=1",
            BrowserUrl.check("https://example.com/path?q=1"),
        )
    }

    @Test
    fun plain_http_is_refused() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserUrl.check("http://example.com")
        }
    }

    @Test
    fun a_script_address_is_refused() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserUrl.check("javascript:alert(1)")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrowserUrl.check("file:///data/local/tmp/x.html")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrowserUrl.check("content://com.example/secret")
        }
    }

    @Test
    fun spaces_and_control_characters_are_refused() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserUrl.check(" https://example.com")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrowserUrl.check("https://example.com\nfile:///data/x")
        }
    }

    @Test
    fun a_login_in_the_address_is_refused() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserUrl.check("https://user:secret@example.com")
        }
    }

    @Test
    fun an_address_without_a_host_is_refused() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserUrl.check("https://")
        }
    }
}
