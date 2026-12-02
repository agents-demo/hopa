package com.hopa.catalog.routing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LinkCallbackTest {

    @Test
    fun a_callback_carries_the_request_and_the_status() {
        val callback = LinkCallback.parse(
            "hopa://callback?requestId=4471&status=ok&text=Booked%20a%20table",
        )
        assertEquals("4471", callback?.requestId)
        assertEquals("ok", callback?.status)
        assertEquals("Booked a table", callback?.text)
    }

    @Test
    fun a_missing_status_defaults_to_ok() {
        assertEquals("ok", LinkCallback.parse("hopa://callback?requestId=1")?.status)
    }

    @Test
    fun another_scheme_or_host_is_not_a_callback() {
        assertNull(LinkCallback.parse("https://example.com/callback?requestId=1"))
        assertNull(LinkCallback.parse("hopa://ask?requestId=1"))
    }

    @Test
    fun a_missing_request_or_unknown_status_is_refused() {
        assertNull(LinkCallback.parse("hopa://callback?status=ok"))
        assertNull(LinkCallback.parse("hopa://callback?requestId=1&status=maybe"))
        assertNull(LinkCallback.parse(null))
    }
}
