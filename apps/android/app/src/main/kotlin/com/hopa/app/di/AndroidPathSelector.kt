package com.hopa.app.di

import com.hopa.agent.action.PathSelector
import com.hopa.agent.action.PathTier
import com.hopa.agent.action.PlannedAction
import com.hopa.contracts.wire.Action

/**
 * The Android path selector: a deep link or documented intent is `intent`, a
 * system capability is `api`, the accessibility tree is `uia`, and raw
 * coordinates/keystrokes are `input`. Recording the tier on the run record makes
 * the deep-link-first anchor path visible beside the UI fallback.
 */
class AndroidPathSelector : PathSelector {
    override fun choose(action: Action): PlannedAction =
        PlannedAction(
            action,
            when {
                action.kind == "system.openLink" -> PathTier.INTENT
                action.kind == "system.addEvent" -> PathTier.INTENT
                action.kind.startsWith("system.") -> PathTier.API
                action.kind.startsWith("web.") -> PathTier.API
                action.kind in setOf("ui.back", "ui.home") -> PathTier.INPUT
                action.kind in setOf("ui.tap", "ui.doubleTap", "ui.longPress", "ui.swipe", "ui.scroll") ->
                    if (action.ref.isNullOrBlank()) PathTier.INPUT else PathTier.UIA
                action.kind == "ui.type" ->
                    if (action.ref.isNullOrBlank()) PathTier.INPUT else PathTier.UIA
                action.kind.startsWith("ui.") -> PathTier.UIA
                else -> PathTier.UIA
            },
        )
}
