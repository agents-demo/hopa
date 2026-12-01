package com.hopa.board.model

/** The group permissions the server knows (D17). */
object Permissions {
    /** Read and write the private scope and hold its key. */
    const val BOARD_PRIVATE = "board.private"

    /** Change the members' permissions. */
    const val GROUP_MANAGE = "group.manage"
}
