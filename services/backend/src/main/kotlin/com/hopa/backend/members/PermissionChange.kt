package com.hopa.backend.members

import kotlinx.serialization.Serializable

/**
 * One stored permission. [subjectMemberId] is set only for [Permissions.APPROVE_FOR]
 * and names the member whose approvals the holder may answer.
 */
@Serializable
data class MemberGrant(
    val permission: String,
    val subjectMemberId: String? = null,
)

/**
 * A request to set [memberId]'s grants to exactly [grants]. The caller's member
 * comes from the access token, never from the request body.
 */
class PermissionChange(
    val callerMemberId: String,
    val memberId: String,
    val grants: Set<MemberGrant>,
)
