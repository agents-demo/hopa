package com.hopa.app.overlay

import com.hopa.capabilities.accessibility.overlay.LaneAdvisor
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelRequest
import com.hopa.decision.classifier.VoiceLane
import com.hopa.inference.choice.ProviderChoice
import com.hopa.inference.choice.ProviderChoiceRules
import com.hopa.stores.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The only place a model answers the guide-or-act question. The shared client's
 * [ModelPort.complete] blocks under suspend, so the call runs on a detached
 * [abandonScope] and this returns at [budgetMs] with no answer, abandoning the
 * request rather than blocking the caller.
 */
class OverlayLaneAdvisor(
    private val model: ModelPort,
    private val settings: suspend () -> AppSettings,
    private val modelKey: suspend () -> String,
    private val rules: ProviderChoiceRules = ProviderChoiceRules(),
    private val budgetMs: Long = 1_200,
    private val abandonScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : LaneAdvisor {

    override suspend fun choose(text: String): VoiceLane? {
        val current = settings()
        val key = modelKey()
        when (rules.choose(current.provider, current.endpoint, key)) {
            ProviderChoice.ON_DEVICE -> return null
            ProviderChoice.CLOUD -> if (key.isBlank()) return null
            else -> Unit
        }
        val request = ModelRequest(
            messages = listOf(
                ModelMessage(role = "system", content = INSTRUCTION),
                ModelMessage(role = "user", content = text),
            ),
            maxTokens = 8,
        )
        val reply = withTimeoutOrNull(budgetMs) {
            abandonScope.async { model.complete(request) }.await()
        } ?: return null
        return parse(reply.text)
    }

    private fun parse(text: String): VoiceLane? = when (text.trim().uppercase()) {
        "GUIDE" -> VoiceLane.GUIDE
        "ACT" -> VoiceLane.ACT
        else -> null
    }

    private companion object {
        const val INSTRUCTION =
            "Classify the user's spoken request. Answer with exactly one word: " +
                "GUIDE if they ask to be shown or taught how to do something, " +
                "ACT if they ask for something to be done. No punctuation."
    }
}
