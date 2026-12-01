package com.hopa.board.scope

import com.hopa.board.model.Activity
import com.hopa.board.model.Scope

/** An activity record together with the scope of the op that wrote it. */
data class ScopedActivity(
    val scope: Scope,
    val activity: Activity,
)
