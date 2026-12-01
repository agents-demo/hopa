package com.hopa.backend.board

/**
 * The two board scopes (ADR-0033, Amendment 2). `shared` is read with the
 * household key by every member of the group; `private` only by a device
 * holding a wrap of the private-scope key at the current epoch, which goes only
 * to members holding `board.private`. What a client calls these scopes on
 * screen is its own business.
 */
object BoardScopes {
    const val SHARED = "shared"
    const val PRIVATE = "private"

    val ALL: List<String> = listOf(SHARED, PRIVATE)
}
