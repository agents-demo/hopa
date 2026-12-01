package com.hopa.board.availability

import com.hopa.board.board.RejectCode
import com.hopa.board.scope.ScopedOp

/** The ops that open a scope's conflicts, or why they cannot be written. */
sealed interface Proposal {
    data class Ops(val ops: List<ScopedOp>, val openedItemIds: List<String>) : Proposal

    data class Refused(val code: RejectCode) : Proposal
}
