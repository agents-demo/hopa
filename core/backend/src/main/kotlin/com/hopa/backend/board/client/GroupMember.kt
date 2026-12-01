package com.hopa.backend.board.client

/** One member of this device's group as `GET /v1/members` lists it (D17): permissions, never a role. */
data class GroupMember(
    val id: String,
    val displayName: String,
    val permissions: List<String>,
    val hasAccount: Boolean,
) {
    val holdsPrivate: Boolean get() = BOARD_PRIVATE in permissions

    companion object {
        /** Read and write the private scope and hold its key. */
        const val BOARD_PRIVATE = "board.private"
    }
}
