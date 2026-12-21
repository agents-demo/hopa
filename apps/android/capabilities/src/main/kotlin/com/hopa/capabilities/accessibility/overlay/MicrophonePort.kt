package com.hopa.capabilities.accessibility.overlay

/**
 * The host's way to ask Android for the microphone. The overlay only asks when
 * the user taps "Allow microphone"; the host runs its permission flow and
 * reports the answer back to the card.
 */
fun interface MicrophonePort {
    fun requestMicrophone(onResult: (Boolean) -> Unit)
}
