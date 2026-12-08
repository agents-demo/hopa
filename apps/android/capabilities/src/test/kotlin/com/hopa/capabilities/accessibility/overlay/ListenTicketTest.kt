package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ListenTicketTest {

    @Test
    fun `the newest listen is current`() {
        val tickets = ListenTicket()
        val first = tickets.begin()
        assertTrue(tickets.isCurrent(first))
    }

    @Test
    fun `a new listen makes the old one stale`() {
        val tickets = ListenTicket()
        val first = tickets.begin()
        val second = tickets.begin()
        assertFalse(tickets.isCurrent(first))
        assertTrue(tickets.isCurrent(second))
    }

    @Test
    fun `a dismissal makes every listen stale`() {
        val tickets = ListenTicket()
        val first = tickets.begin()
        tickets.cancel()
        assertFalse(tickets.isCurrent(first))
    }

    @Test
    fun `a ticket from before any listen is never current`() {
        val tickets = ListenTicket()
        assertFalse(tickets.isCurrent(0))
    }
}
