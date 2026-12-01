package com.hopa.board.scope

import com.hopa.board.model.BoardOp
import com.hopa.board.model.BoardState
import com.hopa.board.model.ItemStatus
import com.hopa.board.model.ItemType
import com.hopa.board.model.NewItem
import com.hopa.board.model.Scope

/**
 * D11: a holder's device may tell everyone that someone is unavailable because of a private
 * event, without telling why. It writes a new `shared` event with the same times and the same
 * unavailable members, a neutral title, and nothing else: no notes, no one it is for, no source
 * that names the original. The group can then plan around it (an open may cite it as the
 * reason), and a device without `board.private` never learns what the private event is.
 *
 * The two events are not linked (a link would be a reference across scopes). If the private event
 * moves, the device writes a fresh derivation and cancels the old one.
 */
object BusyDerivation {
    const val DEFAULT_TITLE = "Busy"

    /** The shared op, or null when [eventId] is not a private event that makes someone unavailable. */
    @Suppress("LongParameterList", "ReturnCount")
    fun derive(
        state: BoardState,
        actorId: String,
        eventId: String,
        newId: String,
        stamp: OpStamp,
        title: String = DEFAULT_TITLE,
    ): ScopedOp? {
        val actor = state.group.members.firstOrNull { it.id == actorId } ?: return null
        if (!ScopeAccess.mayWrite(actor, Scope.PRIVATE)) return null
        val event = state.partition(Scope.PRIVATE)?.items?.firstOrNull { it.id == eventId } ?: return null
        if (event.type != ItemType.EVENT || event.status == ItemStatus.CANCELLED) return null
        if (event.unavailableMemberIds.isEmpty() || event.start == null || event.end == null) return null
        return ScopedOp(
            Scope.SHARED,
            BoardOp.Create(
                v = BoardOp.VERSION,
                opId = stamp.opId,
                at = stamp.at,
                item = NewItem(
                    id = newId,
                    type = ItemType.EVENT,
                    title = title,
                    start = event.start,
                    end = event.end,
                    allDay = event.allDay,
                    unavailableMemberIds = event.unavailableMemberIds,
                ),
            ),
        )
    }
}
