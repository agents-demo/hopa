package com.hopa.catalog.routing

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RouterHintVisibleWebTest {

    private val site = RouteTarget(
        name = "ynet",
        display = "Ynet",
        kind = "site",
        domains = listOf("ynet.co.il"),
        purpose = "read the news",
        status = "ready",
    )
    private val match = RouteMatch(target = site, score = 10, term = "ynet")

    @Test
    fun `a pinned run points at the browser in front`() {
        val hint = RouterHint.text(match, webAvailable = false, visibleWeb = true)

        assertTrue(hint.contains("https://ynet.co.il"))
        assertTrue(hint.contains("address bar"))
        assertFalse(hint.contains("cannot be done here"))
    }

    @Test
    fun `a run with no web at all still says it cannot be done here`() {
        val hint = RouterHint.text(match, webAvailable = false)

        assertTrue(hint.contains("cannot be done here"))
    }
}
