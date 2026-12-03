package com.hopa.catalog.share

/**
 * One action a shared or pasted text enables. The label is what the person taps;
 * the prompt is the sentence HOPA runs, so the same guarded turn handles the
 * action instead of a second, unlogged path.
 */
data class SharedAction(
    val label: String,
    val prompt: String,
)
