package com.hopa.backend.pairing

import com.hopa.backend.groups.GroupTemplates
import com.hopa.backend.http.RateLimiter
import com.hopa.backend.members.FounderPermissions
import com.hopa.backend.store.Database
import java.sql.Connection
import java.sql.Timestamp
import java.time.Instant
import java.util.Base64
import java.util.UUID

/**
 * The pairing flow: an operator mints a single-use session, the new device
 * claims it with its public key, and the group of one is created on first
 * use (week 2 turns that member into a signed-in account).
 */
class PairingService(
    private val db: Database,
    private val clock: () -> Long = System::currentTimeMillis,
    private val publicHost: String =
        System.getenv("HOPA_PUBLIC_HOST") ?: "hopa-backend.onrender.com",
    /** `wss` in public deployments; `HOPA_PUBLIC_SCHEME=ws` for a plain-HTTP LAN run. */
    private val publicScheme: String =
        System.getenv("HOPA_PUBLIC_SCHEME") ?: "wss",
    private val tokens: TokenIssuer = TokenIssuer(db, clock),
    perMinute: Int = 5,
) : PairingApi {
    init {
        require(publicScheme == "ws" || publicScheme == "wss") {
            "HOPA_PUBLIC_SCHEME must be ws or wss"
        }
    }
    private val mintLimiter = RateLimiter(perMinute, 60_000, clock)
    private val claimLimiter = RateLimiter(perMinute, 60_000, clock)

    override fun mint(
        groupName: String,
        memberName: String,
        remoteAddress: String,
        groupId: String?,
    ): PairingOutcome<Minted> {
        if (!mintLimiter.allow(remoteAddress)) {
            return PairingOutcome.Refused("E_RATE", "too many pairing sessions", retryable = true)
        }
        validateName("groupName", groupName)?.let {
            return PairingOutcome.Refused("E_SCHEMA", it)
        }
        validateName("memberName", memberName)?.let {
            return PairingOutcome.Refused("E_SCHEMA", it)
        }

        val group = groupId ?: UUID.randomUUID().toString()
        if (groupId != null) {
            // Ask for this id explicitly: a role that bypasses RLS (the local
            // superuser) sees every group from inside the tenant scope, so a
            // bare count says "unknown" for a group that does exist.
            val exists = db.tenant(groupId) { connection ->
                connection
                    .prepareStatement("select count(*) from groups where id = ?::uuid")
                    .use { statement ->
                        statement.setString(1, groupId)
                        statement.executeQuery().use { rows ->
                            rows.next()
                            rows.getInt(1) == 1
                        }
                    }
            }
            if (!exists) {
                return PairingOutcome.Refused("E_SCHEMA", "unknown group")
            }
        }
        val founder = UUID.randomUUID().toString()
        val session = Tokens.mint()
        val expiresAt = clock() + SESSION_MS

        db.tenant(group) { connection ->
            if (groupId == null) {
                connection.prepareStatement(
                    "insert into groups(id, name, kind, type) values (?::uuid, ?, 'shared', 'family')",
                ).use {
                    it.setString(1, group)
                    it.setString(2, groupName)
                    it.executeUpdate()
                }
            }
            // A device minted into an existing group joins that group's
            // owner member; a group of one per device would split the group.
            // Only a group with no owner yet gets a member here.
            val member = if (groupId == null) {
                insertOwner(connection, group, founder, memberName)
                founder
            } else {
                ownerOf(connection, group) ?: run {
                    insertOwner(connection, group, founder, memberName)
                    founder
                }
            }
            if (groupId == null) {
                FounderPermissions.grant(
                    connection,
                    group,
                    member,
                    GroupTemplates.of("family")!!.creator,
                )
            }
            connection.prepareStatement(
                "insert into pairing_sessions(id, group_id, member_id, code_hash, expires_at) " +
                    "values (?::uuid, ?::uuid, ?::uuid, ?, ?)",
            ).use {
                it.setString(1, UUID.randomUUID().toString())
                it.setString(2, group)
                it.setString(3, member)
                it.setBytes(4, Tokens.hash(session))
                it.setTimestamp(5, Timestamp.from(Instant.ofEpochMilli(expiresAt)))
                it.executeUpdate()
            }
        }

        val qr = "hopa://pair?v=1&h=$group&p=$session&u=$publicScheme://$publicHost/v1/gateway"
        return PairingOutcome.Ok(Minted(session, qr, Instant.ofEpochMilli(expiresAt).toString()))
    }

    override fun claim(request: ClaimRequest, remoteAddress: String): PairingOutcome<Claimed> {
        if (!claimLimiter.allow(remoteAddress)) {
            return PairingOutcome.Refused("E_RATE", "too many pairing claims", retryable = true)
        }
        if (request.platform !in PLATFORMS) {
            return PairingOutcome.Refused("E_SCHEMA", "platform must be android or windows")
        }
        validateName("name", request.name)?.let {
            return PairingOutcome.Refused("E_SCHEMA", it)
        }
        if (request.pushToken != null && request.pushToken.length > MAX_PUSH_TOKEN) {
            return PairingOutcome.Refused("E_SCHEMA", "pushToken is too long")
        }
        if (request.alg != "x25519") {
            return PairingOutcome.Refused("E_SCHEMA", "alg must be x25519")
        }
        val publicKey = decodeKey(request.publicKey)
            ?: return PairingOutcome.Refused("E_SCHEMA", "publicKey is not base64")
        if (publicKey.size != 32) {
            return PairingOutcome.Refused("E_SCHEMA", "publicKey must be 32 bytes")
        }

        val hash = Tokens.hex(Tokens.hash(request.session))

        // A pending session carries no group until a phone vouches, so the
        // operator path below cannot see it. Consult it first, and fall through
        // unchanged only when the secret names no pending row at all.
        claimPendingSession(db, tokens, clock, hash, request, publicKey)?.let { return it }

        val session = db.token(hash) { connection ->
            connection.prepareStatement(
                "select id, group_id, member_id, expires_at, claimed_at " +
                    "from pairing_sessions where code_hash = decode(?, 'hex')",
            ).use {
                it.setString(1, hash)
                it.executeQuery().use { rows ->
                    if (!rows.next()) {
                        null
                    } else {
                        SessionRow(
                            id = rows.getString(1),
                            groupId = rows.getString(2),
                            memberId = rows.getString(3),
                            expiresAt = rows.getTimestamp(4).toInstant().toEpochMilli(),
                            claimed = rows.getTimestamp(5) != null,
                        )
                    }
                }
            }
        } ?: return PairingOutcome.Refused("E_SCHEMA", "unknown pairing session")

        if (session.claimed) {
            return PairingOutcome.Refused("E_SCHEMA", "pairing session already claimed")
        }
        if (session.expiresAt <= clock()) {
            return PairingOutcome.Refused("E_SCHEMA", "pairing session expired")
        }

        val device = UUID.randomUUID().toString()
        val (access, refresh) = try {
            db.tenant(session.groupId) { connection ->
                val won = connection.prepareStatement(
                    "update pairing_sessions set claimed_at = now() " +
                        "where id = ?::uuid and claimed_at is null",
                ).use {
                    it.setString(1, session.id)
                    it.executeUpdate()
                }
                if (won != 1) throw SessionTaken()

                connection.prepareStatement(
                    "insert into devices(id, group_id, member_id, platform, name, " +
                        "public_key, alg, push_token) values (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?, ?)",
                ).use {
                    it.setString(1, device)
                    it.setString(2, session.groupId)
                    it.setString(3, session.memberId)
                    it.setString(4, request.platform)
                    it.setString(5, request.name)
                    it.setBytes(6, publicKey)
                    it.setString(7, request.alg)
                    it.setString(8, request.pushToken)
                    it.executeUpdate()
                }

                // The session claim, the device and its tokens commit together:
                // a failure must leave a retryable session, not a device that can
                // never sign in.
                tokens.issueAccessOn(connection, device, session.groupId) to
                    tokens.issueRefreshOn(connection, device, session.groupId)
            }
        } catch (_: SessionTaken) {
            return PairingOutcome.Refused("E_SCHEMA", "pairing session already claimed")
        }

        return PairingOutcome.Ok(
            Claimed(
                deviceId = device,
                groupId = session.groupId,
                accessToken = access.token,
                refreshToken = refresh.token,
                expiresAt = access.expiresAt,
            ),
        )
    }

    private fun validateName(label: String, value: String): String? = when {
        value.isBlank() -> "$label must not be blank"
        value.length > MAX_NAME -> "$label is longer than $MAX_NAME characters"
        else -> null
    }

    /** Inserts the group's owner member. */
    private fun insertOwner(connection: Connection, group: String, member: String, name: String) {
        connection.prepareStatement(
            "insert into members(id, group_id, role, display_name) " +
                "values (?::uuid, ?::uuid, 'owner', ?)",
        ).use {
            it.setString(1, member)
            it.setString(2, group)
            it.setString(3, name)
            it.executeUpdate()
        }
    }

    /**
     * The group's first owner member, under the caller's tenant setting.
     * Ordered by `created_at, id` so an older roster without a founder still
     * resolves deterministically.
     */
    private fun ownerOf(connection: Connection, group: String): String? =
        connection.prepareStatement(
            "select id from members where group_id = ?::uuid and role = 'owner' " +
                "order by created_at, id limit 1",
        ).use {
            it.setString(1, group)
            it.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else null }
        }

    private fun decodeKey(value: String): ByteArray? =
        try {
            Base64.getDecoder().decode(value)
        } catch (_: IllegalArgumentException) {
            try {
                Base64.getUrlDecoder().decode(value)
            } catch (_: IllegalArgumentException) {
                null
            }
        }

    private data class SessionRow(
        val id: String,
        val groupId: String,
        val memberId: String,
        val expiresAt: Long,
        val claimed: Boolean,
    )

    private class SessionTaken : RuntimeException()

    private companion object {
        const val SESSION_MS = 5 * 60 * 1000L
        const val MAX_NAME = 100
        const val MAX_PUSH_TOKEN = 4_096
        val PLATFORMS = setOf("android", "windows")
    }
}
