package com.hopa.backend.members

/**
 * What a member may do in their group (V7, ADR-0033 Amendment 1). A household
 * is a group, and the server knows only permissions: how a client names the
 * members who hold them is the client's business.
 */
object Permissions {
    /** Read and write the private board scope and hold its key. */
    const val BOARD_PRIVATE = "board.private"

    /** Change the members' permissions. */
    const val GROUP_MANAGE = "group.manage"

    val ALL: Set<String> = setOf(BOARD_PRIVATE, GROUP_MANAGE)

    /** What the member who creates a household gets. */
    val FOUNDER: Set<String> = ALL
}
