package com.hopa.backend.harness

import com.hopa.backend.members.GroupMembership
import com.hopa.backend.members.MemberRow

/** Account to the groups it belongs to, for tests only. Production reads Postgres. */
class MapMembership(
    private val groupsByAccount: Map<String, Set<String>>,
) : GroupMembership {
    override fun memberOf(accountId: String, groupId: String): MemberRow? {
        if (groupsByAccount[accountId]?.contains(groupId) != true) return null
        return MemberRow(
            id = "member-of-$groupId",
            groupId = groupId,
            accountId = accountId,
            displayName = "Test",
        )
    }
}
