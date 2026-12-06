package com.hopa.app.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RunStopTextTest {
    @Test
    fun `a five minute budget says three minutes in the overlay`() {
        assertEquals(
            "It stops on its own after three minutes.",
            RunStopText.forBudget(175_000),
        )
    }

    @Test
    fun `the default budget keeps the existing copy`() {
        assertEquals(
            "The run stops on its own after two minutes.",
            RunStopText.forBudget(150_000),
        )
    }
}
