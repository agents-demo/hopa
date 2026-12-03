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
 * The group API. Reads check membership first; only an allowed group reaches the
 * store, so a foreign group and an unknown one produce the same `E_TENANT`.
 * Creation applies the type's template exactly here and never again.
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

    fun create(caller: DeviceIdentity, name: String, type: String, wrappedKey: ByteArray): GroupOutcome {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return refused("E_SCHEMA", "name must not be blank")
        if (trimmed.length > MAX_NAME) return refused("E_SCHEMA", "name is too long")
        val template = GroupTemplates.of(type)
            ?: return refused("E_SCHEMA", "unknown group type")
        if (wrappedKey.size != WRAP_BYTES) {
            return refused("E_SCHEMA", "wrappedKey must be $WRAP_BYTES bytes of base64")
        }
        return when (val outcome = store.create(caller, GroupCreate(trimmed, template.type, wrappedKey, template.creator))) {
            is GroupCreateOutcome.Created -> GroupOutcome.Found(outcome.group)
            is GroupCreateOutcome.Refused -> GroupOutcome.Refused(outcome.error)
        }
    }

    private fun refused(code: String, message: String) =
        GroupOutcome.Refused(GatewayError(code, message))

    private companion object {
        const val WRAP_BYTES = 60
        const val MAX_NAME = 80
    }
}
