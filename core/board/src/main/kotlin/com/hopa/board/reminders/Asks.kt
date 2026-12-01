package com.hopa.board.reminders

import com.hopa.board.model.BoardState
import com.hopa.board.model.Importance
import com.hopa.board.model.Item
import com.hopa.board.model.ItemStatus
import com.hopa.board.model.Ownership
import com.hopa.board.model.Scope
import com.hopa.board.scope.ScopeAccess

/** Homemind's `askFor`, with visibility read as the item's scope (D11). */
internal class Asks(private val state: BoardState, private val scope: Scope) {
    private fun visible(ids: List<String>): List<String> = ids.distinct().filter { id ->
        state.group.members.firstOrNull { it.id == id }?.let { ScopeAccess.mayWrite(it, scope) } == true
    }

    private fun holderIds(): List<String> =
        state.group.members.filter { it.holdsPrivate && it.hasAccount }.map { it.id }

    fun askFor(item: Item): Ask? {
        if (item.status != ItemStatus.OPEN || item.start == null || item.allDay == true) return null
        val ask = when (val owned = item.ownership) {
            is Ownership.Assigned ->
                Ask(if (owned.confirmed) ReminderAsk.HEADS_UP else ReminderAsk.CONFIRM, visible(listOf(owned.ownerId)))
            is Ownership.Open -> {
                val candidates = visible(owned.candidateIds)
                Ask(ReminderAsk.OPEN, candidates.ifEmpty { visible(holderIds()) })
            }
            Ownership.None -> {
                // Nobody owns it and nobody was asked: only a critical item (a pickup) is worth it.
                if (item.importance != Importance.CRITICAL) return null
                Ask(ReminderAsk.OPEN, visible(ScopeAccess.eligibleOwners(state.group, scope)))
            }
        }
        return ask.takeIf { it.recipients.isNotEmpty() }
    }
}
