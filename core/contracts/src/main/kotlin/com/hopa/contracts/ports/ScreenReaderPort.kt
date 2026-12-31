package com.hopa.contracts.ports

/**
 * Reads visible text from the phone screen through a vision-language model.
 * The caller supplies a generic question and sampling window; the reader
 * returns the raw per-frame readings for the model to interpret.
 */
interface ScreenReaderPort {
    suspend fun readScreen(
        question: String,
        frames: Int = 1,
        intervalMs: Int = 1_500,
        waitForChange: Boolean = false,
        seedImage: ByteArray? = null,
    ): String
}
