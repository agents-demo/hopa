package com.hopa.capabilities.accessibility.overlay

import com.hopa.decision.classifier.VoiceLane
import com.hopa.decision.classifier.VoiceLaneRules

/**
 * The lane decision the card makes: the phrase book answers what it can, the
 * advisor covers the rest, and anything unresolved is an act.
 */
class VoiceLaneChooser(
    private val rules: VoiceLaneRules,
    private val advisor: LaneAdvisor? = null,
) {
    suspend fun choose(text: String): VoiceLane {
        rules.classify(text)?.let { return it }
        val advisor = advisor ?: return VoiceLane.ACT
        return try {
            advisor.choose(text) ?: VoiceLane.ACT
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            VoiceLane.ACT
        }
    }
}
