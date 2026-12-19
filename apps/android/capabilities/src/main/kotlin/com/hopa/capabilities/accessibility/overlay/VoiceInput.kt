package com.hopa.capabilities.accessibility.overlay

/** The single-shot speech input the voice card drives; tests substitute a fake. */
interface VoiceInput {
    fun available(): Boolean
    fun permissionGranted(): Boolean
    fun start(language: String, onText: (String) -> Unit, onError: (String) -> Unit): Boolean
    fun stop()
}
