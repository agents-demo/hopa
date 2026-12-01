package com.hopa.feature.conversations

/** What a chat sync moved, without the transport types. */
data class ChatSyncOutcome(
    val adopted: Int,
    val tombstoned: Int,
    /** Turns too large for one op; they stay on this phone. */
    val skipped: Int = 0,
    /** Remote ops that could not be applied; the log moved past them. */
    val skippedRemote: Int = 0,
)
