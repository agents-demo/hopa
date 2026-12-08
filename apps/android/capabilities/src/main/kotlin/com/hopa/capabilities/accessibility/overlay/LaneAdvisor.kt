package com.hopa.capabilities.accessibility.overlay

import com.hopa.decision.classifier.VoiceLane

/**
 * The one question the overlay asks a model: guide or act? Null means "no
 * answer", never "guess"; the caller owns the fallback.
 */
fun interface LaneAdvisor {
    suspend fun choose(text: String): VoiceLane?
}
