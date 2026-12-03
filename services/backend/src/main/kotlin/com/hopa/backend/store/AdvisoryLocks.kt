package com.hopa.backend.store

import java.sql.Connection

/**
 * Transaction-scoped advisory locks, held until commit. The keys live here so
 * every writer of the same rows takes the same lock. When a transaction takes
 * both, it takes [members] first.
 */
internal object AdvisoryLocks {
    /** Serializes permission changes of one group (V7). */
    fun members(connection: Connection, groupId: String) = take(connection, "hopa.member_permissions:$groupId")

    /** Serializes scope-key wrap writes, and the drops a permission change makes, per group and scope (V6). */
    fun scopeKeyWraps(connection: Connection, groupId: String, scope: String) =
        take(connection, "hopa.scope_key_wraps:$groupId:$scope")

    private fun take(connection: Connection, key: String) {
        connection.prepareStatement("select pg_advisory_xact_lock(hashtextextended(?, 0))").use {
            it.setString(1, key)
            it.executeQuery().close()
        }
    }
}
