package com.hopa.embed.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EngineRouterTest {
    private class StubPort : HostAnswerPort {
        override fun wantsScreenText(): Boolean = false

        override fun ask(
            question: String,
            appLabel: String?,
            screenText: String?,
            sink: AnswerSink,
        ): AnswerHandle = object : AnswerHandle {
            override fun stop() = Unit
        }

        override fun equals(other: Any?): Boolean = this === other

        override fun hashCode(): Int = System.identityHashCode(this)
    }

    @Test
    fun `phone route always chooses HOPA`() {
        val router = EngineRouter({ AgentRoute.PHONE }, { false }, { StubPort() })

        assertEquals(EngineRoute.Phone, router.ask())
        assertEquals(EngineRoute.GuideUnavailable, router.guide())
    }

    @Test
    fun `server route with HOPA ready chooses HOPA`() {
        val router = EngineRouter({ AgentRoute.SERVER }, { true }, { StubPort() })

        assertEquals(EngineRoute.Phone, router.ask())
        assertEquals(EngineRoute.Phone, router.guide())
        assertTrue(router.guideAvailable())
    }

    @Test
    fun `server route without HOPA chooses the host answer port`() {
        val port = StubPort()
        val router = EngineRouter({ AgentRoute.SERVER }, { false }, { port })

        val route = router.ask()

        assertTrue(route is EngineRoute.Host)
        assertSame(port, (route as EngineRoute.Host).port)
    }

    @Test
    fun `server route without HOPA and no port falls back to HOPA`() {
        val router = EngineRouter({ AgentRoute.SERVER }, { false }, { null })

        assertEquals(EngineRoute.Phone, router.ask())
    }

    @Test
    fun `guide is never routed to the host port and is unavailable without HOPA`() {
        val port = StubPort()
        val router = EngineRouter({ AgentRoute.SERVER }, { false }, { port })

        assertEquals(EngineRoute.GuideUnavailable, router.guide())
        assertFalse(router.guideAvailable())
    }

    @Test
    fun `agent route is read on every ask`() {
        var route = AgentRoute.PHONE
        val port = StubPort()
        val router = EngineRouter({ route }, { false }, { port })

        assertEquals(EngineRoute.Phone, router.ask())
        route = AgentRoute.SERVER
        assertTrue(router.ask() is EngineRoute.Host)
    }
}
