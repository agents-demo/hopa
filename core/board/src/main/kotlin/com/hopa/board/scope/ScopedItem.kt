package com.hopa.board.scope

import com.hopa.board.model.Item
import com.hopa.board.model.Scope

/** An item together with the scope it lives in, which is its visibility (D11). */
data class ScopedItem(
    val scope: Scope,
    val item: Item,
)
