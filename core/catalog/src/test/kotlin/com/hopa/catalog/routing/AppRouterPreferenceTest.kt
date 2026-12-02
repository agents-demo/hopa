package com.hopa.catalog.routing

import com.hopa.contracts.routing.RoutePreference
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppRouterPreferenceTest {

    private val uber = RouteTarget(
        name = "uber",
        display = "Uber",
        kind = "app",
        bundle = "com.ubercab",
        actions = listOf("book a taxi"),
        status = "ready",
    )
    private val bolt = RouteTarget(
        name = "bolt",
        display = "Bolt",
        kind = "app",
        bundle = "ee.mtakso.client",
        actions = listOf("book a taxi"),
        status = "ready",
    )

    @Test
    fun two_equally_good_apps_are_not_chosen_silently() {
        val match = AppRouter.route("get a taxi home", listOf(uber, bolt))

        assertNull(match.target)
        assertTrue(match.needsChoice)
        assertEquals(listOf("Uber", "Bolt"), match.choices.map { it.display })
        assertTrue(RouterHint.text(match).contains("Ask the person which one"))
    }

    @Test
    fun an_earlier_choice_breaks_the_tie_and_is_explained() {
        val match = AppRouter.route(
            "get a taxi home",
            listOf(bolt, uber),
            listOf(RoutePreference(task = "taxi", packageName = "com.ubercab", count = 3)),
        )

        assertEquals("Uber", match.target?.display)
        assertTrue(match.preferred)
        assertTrue(match.reason.contains("used for taxi before"))
        val hint = RouterHint.text(match)
        assertTrue(hint.contains("\"app\":\"com.ubercab\""))
        assertTrue(hint.contains("say one short line"))
    }

    @Test
    fun a_named_app_beats_a_remembered_one() {
        val match = AppRouter.route(
            "open Bolt",
            listOf(uber, bolt),
            listOf(RoutePreference(task = "taxi", packageName = "com.ubercab", count = 9)),
        )

        assertEquals("Bolt", match.target?.display)
        assertFalse(match.preferred)
        assertEquals("", match.reason)
    }

    @Test
    fun a_preference_never_invents_a_candidate() {
        val match = AppRouter.route(
            "what is the weather",
            listOf(uber),
            listOf(RoutePreference(task = "taxi", packageName = "com.ubercab")),
        )

        assertNull(match.target)
        assertFalse(match.needsChoice)
    }

    @Test
    fun an_installed_app_beats_a_website_for_the_same_task() {
        val site = RouteTarget(
            name = "taxi.example",
            display = "Taxi example",
            kind = "site",
            domains = listOf("taxi.example"),
            purpose = "book a taxi",
            status = "ready",
        )
        val match = AppRouter.route("get a taxi", listOf(site, uber))

        assertEquals("Uber", match.target?.display)
        assertTrue(match.reason.contains("best match for this taxi task"))
        assertTrue(RouterHint.text(match).contains("ui.launch"))
    }

    @Test
    fun a_website_is_the_fallback_when_no_installed_app_fits() {
        val missing = uber.copy(bundle = "", status = "unconfirmed")
        val site = RouteTarget(
            name = "taxi.example",
            display = "Taxi example",
            kind = "site",
            domains = listOf("taxi.example"),
            purpose = "book a taxi",
            status = "ready",
        )
        val match = AppRouter.route("get a taxi", listOf(missing, site))

        assertEquals("Taxi example", match.target?.display)
        assertEquals("site", match.target?.kind)
        assertTrue(match.reason.contains("web fallback"))
        assertTrue(RouterHint.text(match).contains("web.navigate"))
    }

    @Test
    fun a_missing_app_offers_its_store_page_and_asks_first() {
        val missing = uber.copy(bundle = "", status = "unconfirmed", target = "com.ubercab")
        val match = AppRouter.route("get a taxi", listOf(missing))

        assertEquals("Uber", match.target?.display)
        assertTrue(match.reason.contains("not installed"))
        val hint = RouterHint.text(match)
        assertTrue(hint.contains("play.google.com/store/apps/details?id=com.ubercab"))
        assertTrue(hint.contains("ask before opening"))
    }
}
