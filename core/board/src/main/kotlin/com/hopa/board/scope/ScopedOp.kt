package com.hopa.board.scope

import com.hopa.board.model.BoardOp
import com.hopa.board.model.Scope

/** An op to send, and the scope (so the key) it goes under. */
data class ScopedOp(
    val scope: Scope,
    val op: BoardOp,
)
