package com.hopa.backend.board

/**
 * What the wrap rules need to know, read in the same transaction (and under
 * the same lock) as the write that follows. [callerPrivate] and [targetPrivate]
 * say whether the device's member holds `board.private`; [callerMember] and
 * [targetMember] say whether the device's member is a live member of the group,
 * which is all `shared` needs. [targetExists] is false for a device that is not
 * live in the group or is revoked.
 */
class WrapSnapshot(
    val callerPrivate: Boolean,
    val callerMember: Boolean,
    val targetExists: Boolean,
    val targetPrivate: Boolean,
    val targetMember: Boolean,
    val state: ScopeKeyState,
    val callerHolds: Boolean,
    /** The caller's group-member row holds `group.manage` (R6 shared bootstrap). */
    val callerManager: Boolean = false,
)
