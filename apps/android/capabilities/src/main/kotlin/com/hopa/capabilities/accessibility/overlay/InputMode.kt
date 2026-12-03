package com.hopa.capabilities.accessibility.overlay

/**
 * What the input card is asking for when [EntryState.Input] is on screen.
 *
 * ASK types a free-form goal and runs it; GUIDE types what the user wants to be
 * walked through.
 */
enum class InputMode {
    ASK,
    GUIDE,
}
