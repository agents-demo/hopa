package com.hopa.agent.decision.model

import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DecisionParserPayloadTest {

    @Test
    fun `a function payload with no kind is an answer, not a schema error`() {
        val raw = """{"alarms":[{"hour":7,"minutes":30,"enabled":true}]}"""

        val outcome = DecisionParser().parse(raw)

        assertNull(outcome.error)
        assertNull(outcome.decision)
        assertTrue(outcome.text.orEmpty().contains("alarms"))
    }
}
