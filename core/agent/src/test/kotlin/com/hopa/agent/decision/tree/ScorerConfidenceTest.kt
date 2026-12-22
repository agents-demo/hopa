package com.hopa.agent.decision.tree

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScorerConfidenceTest {

    @Test
    fun a_clear_winner_has_no_miss_reason() {
        val assessment = ScorerConfidence.assess(floatArrayOf(5f, 0f), minConfidence = 0.30, minMargin = 0.10)

        assertEquals(0, assessment.topIndex)
        assertNull(assessment.missReason)
        assertTrue(assessment.topProbability > 0.9, "p=${assessment.topProbability}")
        assertTrue(assessment.margin > 0.9, "margin=${assessment.margin}")
    }

    @Test
    fun a_weak_top_score_is_low_confidence() {
        val assessment = ScorerConfidence.assess(floatArrayOf(0f, 0f), minConfidence = 0.6, minMargin = 0.1)

        assertEquals("low_confidence", assessment.missReason)
    }

    @Test
    fun a_small_margin_over_the_runner_up_is_low_margin() {
        val assessment = ScorerConfidence.assess(floatArrayOf(1f, 1f), minConfidence = 0.30, minMargin = 0.10)

        assertEquals("low_margin", assessment.missReason)
        assertEquals(0.5, assessment.topProbability, 1e-6)
        assertEquals(0.0, assessment.margin, 1e-6)
    }

    @Test
    fun no_finite_score_is_reported() {
        val empty = ScorerConfidence.assess(floatArrayOf(), minConfidence = 0.30, minMargin = 0.10)
        val vetoed = ScorerConfidence.assess(
            floatArrayOf(Float.NaN, -1e30f),
            minConfidence = 0.30,
            minMargin = 0.10,
        )

        assertEquals(-1, empty.topIndex)
        assertEquals("no_finite_scores", empty.missReason)
        assertEquals(-1, vetoed.topIndex)
        assertEquals("no_finite_scores", vetoed.missReason)
    }

    @Test
    fun a_vetoed_score_never_wins_over_a_finite_one() {
        val assessment = ScorerConfidence.assess(
            floatArrayOf(-1e30f, -2f, -3f),
            minConfidence = 0.30,
            minMargin = 0.10,
        )

        assertEquals(1, assessment.topIndex)
        assertNull(assessment.missReason)
    }
}
