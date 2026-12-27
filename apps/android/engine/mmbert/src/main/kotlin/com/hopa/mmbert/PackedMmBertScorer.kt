package com.hopa.mmbert

import com.hopa.contracts.model.ActionScorer
import java.io.Closeable
import java.io.File

/**
 * In-process packed-attention mmBERT ranker (GGUF, CPU-only, no HTTP/IPC).
 *
 * Mirrors `hopa/integrations/androidworld/scorer_server/scorer_server.cpp`:
 * one shared prefix (`BOS + goal + prior_actions + screen`) is encoded once
 * per chunk across all candidate sequences via `llama_batch` sequence IDs.
 */
class PackedMmBertScorer private constructor(
    private var handle: Long,
) : ActionScorer, Closeable {

    private val lock = Any()

    override fun score(goal: String, screen: String, candidates: List<String>): FloatArray =
        scoreWithHistory(goal = goal, history = "", screen = screen, candidates = candidates)

    /**
     * Score candidates using the exact training prefixes used by `c1_last_f32.gguf`.
     */
    fun scoreWithHistory(
        goal: String,
        history: String,
        screen: String,
        candidates: List<String>,
    ): FloatArray = synchronized(lock) {
        check(handle != 0L) { "PackedMmBertScorer is closed" }
        require(candidates.size >= 2) { "packed scoring requires at least 2 candidates" }
        val prefixedGoal = if (goal.startsWith(GOAL_PREFIX)) goal else "$GOAL_PREFIX$goal"
        val prefixedHist = when {
            history.isBlank() -> ""
            history.startsWith(HIST_PREFIX) -> history
            else -> "$HIST_PREFIX$history"
        }
        val prefixedScreen = if (screen.startsWith(SCREEN_PREFIX)) screen else "$SCREEN_PREFIX$screen"
        val prefixedCands = candidates.map { cand ->
            if (cand.startsWith(CAND_PREFIX)) cand else "$CAND_PREFIX$cand"
        }.toTypedArray()

        return nativeScorePacked(handle, prefixedGoal, prefixedHist, prefixedScreen, prefixedCands)
            ?: error("packed mmBERT evaluation failed")
    }

    override fun close() = synchronized(lock) {
        val current = handle
        if (current != 0L) {
            handle = 0L
            nativeFree(current)
        }
    }

    private external fun nativeLoad(path: String, threads: Int): Long

    private external fun nativeScorePacked(
        handle: Long,
        goalText: String,
        histText: String,
        screenText: String,
        candTexts: Array<String>,
    ): FloatArray?

    private external fun nativeFree(handle: Long)

    companion object {
        const val MODEL_FILE = "c1_last_f32.gguf"
        const val MODEL_BYTES = 577_439_712L
        private const val GOAL_PREFIX = "task: "
        private const val HIST_PREFIX = " | prior_actions: "
        private const val SCREEN_PREFIX = " | screen: "
        private const val CAND_PREFIX = "candidate: "

        val libraryLoaded: Boolean = runCatching {
            System.loadLibrary("hopa_mmbert_packed")
        }.isSuccess

        /**
         * Open a CPU-only packed GGUF mmBERT scorer. Caller owns [close].
         */
        fun open(
            model: File,
            threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 6),
        ): PackedMmBertScorer {
            require(libraryLoaded) { "native library hopa_mmbert_packed is not loaded" }
            require(model.isFile) { "no packed mmBERT model at ${model.absolutePath}" }
            val probe = PackedMmBertScorer(0L)
            val ptr = probe.nativeLoad(model.absolutePath, threads)
            check(ptr != 0L) { "failed to load packed mmBERT model at ${model.absolutePath}" }
            return PackedMmBertScorer(ptr)
        }
    }
}
