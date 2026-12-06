package com.hopa.capabilities.accessibility.overlay

/**
 * The four actions the floating menu's circles offer, in fan order.
 *
 * Emitted by [MenuOverlay] when a circle is tapped; a later task maps each to
 * the controller's choice ([EntryController.onAskChosen] and friends).
 */
enum class MenuAction { ASK, GUIDE, VOICE, HIDE }
