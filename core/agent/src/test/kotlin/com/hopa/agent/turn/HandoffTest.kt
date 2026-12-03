package com.hopa.agent.turn

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HandoffTest {

    @Test
    fun `a place card yields its address and an event date`() {
        val handoff = Handoff.of(
            "Blue Bottle Coffee\n1600 Amphitheatre Parkway\nTue, 1 Dec at 10:00",
        )

        assertEquals("1600 Amphitheatre Parkway", handoff.address)
        assertEquals("Tue, 1 Dec", handoff.date)
        assertTrue(handoff.line.contains("address=1600 Amphitheatre Parkway"))
    }

    @Test
    fun `a street number after the name is also an address`() {
        val handoff = Handoff.of("Baracchino Caffe\nHaGa'on Eliyahu St 4, Ramat Gan")

        assertEquals("HaGa'on Eliyahu St 4, Ramat Gan", handoff.address)
    }

    @Test
    fun `a confirmation code is kept, not the word around it`() {
        val handoff = Handoff.of("Booking confirmation #AB12CD34 for the room")

        assertEquals("AB12CD34", handoff.confirmation)
        assertEquals("confirmation=AB12CD34", handoff.line)
    }

    @Test
    fun `a screen without these facts adds nothing`() {
        val handoff = Handoff.of("Inbox\nThree unread messages")

        assertTrue(handoff.empty)
        assertEquals("", handoff.line)
    }
}
