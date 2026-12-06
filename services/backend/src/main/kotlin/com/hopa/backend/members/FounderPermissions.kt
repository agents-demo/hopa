package com.hopa.backend.members

import java.sql.Connection

/**
 * Writes the permissions a new member starts with inside the transaction that
 * creates the group or the member. The personal-space founder default is
 * [Permissions.FOUNDER]; a shared-group bootstrap passes its template's
 * creator set instead, so the creator can append to the shared board.
 */
object FounderPermissions {
    fun grant(
        connection: Connection,
        groupId: String,
        memberId: String,
        permissions: Set<String> = Permissions.FOUNDER,
    ) {
        connection.prepareStatement(
            "insert into member_permissions(group_id, member_id, permission) values (?::uuid, ?::uuid, ?)",
        ).use { statement ->
            for (permission in permissions.sorted()) {
                statement.setString(1, groupId)
                statement.setString(2, memberId)
                statement.setString(3, permission)
                statement.addBatch()
            }
            statement.executeBatch()
        }
    }
}
