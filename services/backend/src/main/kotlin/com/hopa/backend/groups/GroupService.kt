package com.hopa.backend.groups

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.members.GroupAccess
import com.hopa.backend.members.GroupResolution
import com.hopa.backend.protocol.GatewayError

sealed interface GroupOutcome {
    data class Found(val group: GroupView) : GroupOutcome

    data class Refused(val error: GatewayError) : GroupOutcome
}

/**
 * The group read API. The membership check runs first; only an allowed group
 * reaches the store, so a foreign group and an unknown one produce the same
 * `E_TENANT`.
 */
class GroupService(
    private val store: GroupStore,
    private val access: GroupAccess,
) {
    fun list(caller: DeviceIdentity): List<GroupView> = store.list(caller)

    fun one(caller: DeviceIdentity, groupId: String): GroupOutcome =
        when (val resolution = access.resolve(caller, groupId)) {
            is GroupResolution.Refused -> GroupOutcome.Refused(resolution.error)
            is GroupResolution.Allowed -> {
                val group = store.read(resolution.grant.groupId, resolution.grant.memberId)
                if (group == null) {
                    GroupOutcome.Refused(GatewayError("E_TENANT", "not a member of this group"))
                } else {
                    GroupOutcome.Found(group)
                }
            }
        }
}
