package com.hopa.backend.groups

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.members.GroupAccess
import com.hopa.backend.members.GroupResolution
import com.hopa.backend.members.MemberStore
import com.hopa.backend.members.Permissions
import com.hopa.backend.pairing.Tokens
import com.hopa.backend.protocol.GatewayError

sealed interface InviteOutcome {
    data class Created(val invite: CreatedInvite) : InviteOutcome

    data class Listed(val invites: List<InviteView>) : InviteOutcome

    data class Accepted(val accepted: AcceptedInvite) : InviteOutcome

    data class Refused(val error: GatewayError) : InviteOutcome
}

/**
 * The invite API (V12.6, ADR-0034 §6).
 *
 * A manager creates an invite from the group template's kind; only its hash is
 * stored. The secret is returned once. Acceptance is the only place a template
 * is applied after creation: the new member gets the kind's grants, linked to
 * the accepting account. The display name defaults to that account's personal-
 * space name, never the phone. `pendingKey` stays derived from the wraps.
 */
class InviteService(
    private val store: InviteStore,
    private val groups: GroupStore,
    private val members: MemberStore,
    private val access: GroupAccess,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun create(caller: DeviceIdentity, groupId: String, kind: String): InviteOutcome {
        val grant = when (val resolution = access.resolve(caller, groupId)) {
            is GroupResolution.Refused -> return InviteOutcome.Refused(resolution.error)
            is GroupResolution.Allowed -> resolution.grant
        }
        val group = groups.read(grant.groupId, grant.memberId) ?: return refused(
            "E_TENANT",
            "not a member of this group",
        )
        if (Permissions.MEMBER_INVITE !in group.permissions) {
            return refused("E_SCOPE", "only a member who may invite creates invites")
        }
        if (group.kind != "shared") return refused("E_SCOPE", "invites belong to shared groups")
        val template = group.type?.let(GroupTemplates::of)
            ?: return refused("E_CONFLICT", "the group has no template")
        val inviteKind = template.invites[kind]
            ?: return refused("E_SCHEMA", "unknown invite kind")
        // An inviter can hand out only what they already hold: a member with
        // member.invite alone may not mint a parent/lead who manages the group.
        if (!group.permissions.containsAll(inviteKind.permissions)) {
            return refused("E_SCOPE", "an inviter cannot grant a permission they do not hold")
        }

        val secret = Tokens.mint()
        val expiresAt = clock() + INVITE_MS
        val invite = store.insert(
            groupId = group.id,
            createdByMemberId = grant.memberId,
            kind = kind,
            secretHash = Tokens.hash(secret),
            expiresAt = expiresAt,
        ) ?: return refused("E_UNSUPPORTED", "invites are not configured")
        return InviteOutcome.Created(
            CreatedInvite(
                id = invite.id,
                secret = secret,
                kind = invite.kind,
                createdBy = invite.createdBy,
                expiresAt = invite.expiresAt,
            ),
        )
    }

    fun list(caller: DeviceIdentity, groupId: String): InviteOutcome {
        val grant = when (val resolution = access.resolve(caller, groupId)) {
            is GroupResolution.Refused -> return InviteOutcome.Refused(resolution.error)
            is GroupResolution.Allowed -> resolution.grant
        }
        val group = groups.read(grant.groupId, grant.memberId) ?: return refused(
            "E_TENANT",
            "not a member of this group",
        )
        if (Permissions.MEMBER_INVITE !in group.permissions) {
            return refused("E_SCOPE", "only a member who may invite reads invites")
        }
        return InviteOutcome.Listed(store.list(group.id))
    }

    fun accept(caller: DeviceIdentity, secret: String, displayName: String?): InviteOutcome {
        if (secret.isEmpty()) return refused("E_SCHEMA", "invite secret must not be blank")
        val accountId = caller.accountId
            ?: return refused("E_TENANT", "accepting an invite needs an account")
        val requestedName = displayName?.trim()
        if (requestedName != null && (requestedName.isEmpty() || requestedName.length > MAX_NAME)) {
            return refused("E_SCHEMA", "displayName must be 1 to $MAX_NAME characters")
        }

        val record = store.find(Tokens.hex(Tokens.hash(secret)))
            ?: return refused("E_TENANT", "invite not found")
        if (record.acceptedAt != null) return refused("E_CONFLICT", "invite was already used")
        if (record.expiresAt <= clock()) return refused("E_CONFLICT", "invite has expired")

        val group = groups.read(record.groupId, record.createdByMemberId)
            ?: return refused("E_TENANT", "invite group no longer exists")
        if (group.kind != "shared") return refused("E_TENANT", "invite group no longer exists")
        val template = group.type?.let(GroupTemplates::of)
            ?: return refused("E_CONFLICT", "the group has no template")
        val inviteKind = template.invites[record.kind]
            ?: return refused("E_CONFLICT", "invite kind is no longer offered")

        when (val outcome = store.accept(record, accountId, requestedName, inviteKind.permissions)) {
            is AcceptInviteOutcome.Refused -> return InviteOutcome.Refused(outcome.error)
            is AcceptInviteOutcome.Accepted -> {
                val member = members.list(record.groupId).firstOrNull { it.id == outcome.memberId }
                    ?: return refused("E_CONFLICT", "the member was not created")
                val view = groups.read(record.groupId, outcome.memberId)
                    ?: return refused("E_CONFLICT", "the group was not readable")
                return InviteOutcome.Accepted(AcceptedInvite(view, member, member.pendingKey))
            }
        }
    }

    private fun refused(code: String, message: String) =
        InviteOutcome.Refused(GatewayError(code, message))

    private companion object {
        const val INVITE_MS = 24L * 60 * 60 * 1000
        const val MAX_NAME = 80
    }
}
