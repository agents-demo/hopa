package com.hopa.backend.groups

import com.hopa.backend.members.GroupMember
import com.hopa.backend.protocol.GatewayError
import kotlinx.serialization.Serializable

/**
 * One invite as the group may read it. The secret and its hash are deliberately
 * absent: only the response that creates an invite ever carries the secret.
 */
@Serializable
data class InviteView(
    val id: String,
    val kind: String,
    val createdBy: String,
    val expiresAt: String,
    val acceptedAt: String? = null,
    val acceptedBy: String? = null,
)

/** The one-time answer to creating an invite: [secret] is not stored anywhere. */
@Serializable
data class CreatedInvite(
    val id: String,
    val secret: String,
    val kind: String,
    val createdBy: String,
    val expiresAt: String,
)

/** Acceptance returns the new member, the group as they see it, and their key state. */
@Serializable
data class AcceptedInvite(
    val group: GroupView,
    val member: GroupMember,
    val pendingKey: Boolean,
)

/** An invite found by its presented hash, before its group tenant is known. */
class InviteRecord(
    val id: String,
    val groupId: String,
    val kind: String,
    val createdByMemberId: String,
    val expiresAt: Long,
    val acceptedAt: Long?,
)

sealed interface AcceptInviteOutcome {
    data class Accepted(val memberId: String) : AcceptInviteOutcome

    data class Refused(val error: GatewayError) : AcceptInviteOutcome
}

/** Invites belong to one group; only the presented-hash lookup crosses that boundary. */
interface InviteStore {
    fun insert(
        groupId: String,
        createdByMemberId: String,
        kind: String,
        secretHash: ByteArray,
        expiresAt: Long,
    ): InviteView?

    fun list(groupId: String): List<InviteView>

    /** The invite whose secret hashes to [secretHashHex]; null when there is none. */
    fun find(secretHashHex: String): InviteRecord?

    /**
     * Creates the member from [grants] and marks the invite used, atomically.
     * A duplicate live membership, a full group, the account's shared-group
     * limit or a concurrent acceptance is refused, never thrown.
     */
    fun accept(
        record: InviteRecord,
        accountId: String,
        displayName: String?,
        grants: Set<String>,
    ): AcceptInviteOutcome

    object Empty : InviteStore {
        override fun insert(
            groupId: String,
            createdByMemberId: String,
            kind: String,
            secretHash: ByteArray,
            expiresAt: Long,
        ): InviteView? = null

        override fun list(groupId: String): List<InviteView> = emptyList()

        override fun find(secretHashHex: String): InviteRecord? = null

        override fun accept(
            record: InviteRecord,
            accountId: String,
            displayName: String?,
            grants: Set<String>,
        ): AcceptInviteOutcome = AcceptInviteOutcome.Refused(
            GatewayError("E_UNSUPPORTED", "invites are not configured"),
        )
    }
}
