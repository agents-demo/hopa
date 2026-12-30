package com.hopa.backend.identity

import com.hopa.backend.accounts.AccountService
import com.hopa.backend.http.RateLimiter
import com.hopa.backend.log.EventLog
import com.hopa.backend.store.Database
import java.nio.charset.StandardCharsets
import java.sql.Connection
import java.sql.SQLException
import java.time.Instant
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The POST /v1/session/exchange request body. */
@Serializable
data class ExchangeRequest(
    val assertion: String,
    val platform: String,
    val name: String,
    val publicKey: String,
    val alg: String,
    val selfWrappedKey: String? = null,
    val pushToken: String? = null,
)

/** The exchange response: AccountCreated fields plus provisioned and keyState. */
@Serializable
data class ExchangeResult(
    val accountId: String,
    val deviceId: String,
    val groupId: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: String,
    val provisioned: Boolean,
    val keyState: String,
)

sealed interface ExchangeOutcome {
    data class Ok(val value: ExchangeResult) : ExchangeOutcome

    data class Refused(
        val code: String,
        val message: String,
        val retryable: Boolean = false,
    ) : ExchangeOutcome
}

/**
 * Exchanges a verified DigitalMate assertion for HOPA tokens.
 *
 * One database transaction verifies the assertion and records its jti, looks up
 * the subject in account_identities, and either provisions a fresh account (an
 * Android phone with a self-wrapped key) or admits another device to the
 * account's personal group. Every refusal after verification rolls the whole
 * transaction back, so no jti or partial account is ever left behind.
 *
 * The pre-lookup only picks the personal group for an existing account; the
 * write transaction re-verifies the assertion and re-checks the identity,
 * liveness and personal location before issuing anything.
 */
class ExchangeService(
    private val db: Database,
    private val accounts: AccountService,
    private val verifier: DmAssertionVerifier,
    private val clock: () -> Long = System::currentTimeMillis,
    perMinute: Int = 5,
) {
    private val ipLimiter = RateLimiter(perMinute, 60_000, clock)

    private data class ExistingIdentity(val accountId: String, val deleted: Boolean)

    private class Refusal(val code: String, val reason: String) : RuntimeException(reason, null, false, false) {
        fun outcome(): ExchangeOutcome.Refused = ExchangeOutcome.Refused(code, reason)
    }

    /** Raised when a concurrent provisioning won the (issuer, subject) insert race. */
    private class RetryAsExisting : RuntimeException(null, null, false, false)

    fun exchange(request: ExchangeRequest, remoteAddress: String): ExchangeOutcome {
        if (!ipLimiter.allow(remoteAddress)) {
            return ExchangeOutcome.Refused("E_RATE", RATE_LIMITED, retryable = true)
        }
        validate(request)?.let { return ExchangeOutcome.Refused("E_SCHEMA", it) }
        val publicKey = accounts.decodeKey(request.publicKey)!!
        val wrappedKey = request.selfWrappedKey?.let { accounts.decodeKey(it) }

        return try {
            exchangeNew(request, publicKey, wrappedKey)
        } catch (_: RetryAsExisting) {
            exchangeExisting(request, publicKey)
        } catch (refusal: Refusal) {
            refusal.outcome()
        }
    }

    private fun exchangeNew(
        request: ExchangeRequest,
        publicKey: ByteArray,
        wrappedKey: ByteArray?,
    ): ExchangeOutcome {
        val candidate = candidateIdentity(request.assertion)
        if (candidate != null) {
            val existing = lookupIdentity(candidate.first, candidate.second)
            if (existing != null) {
                if (existing.deleted) return verifyThenRefuseUnauthorized(request.assertion)
                return exchangeExisting(request, publicKey)
            }
        }

        val accountId = UUID.randomUUID().toString()
        val groupId = UUID.randomUUID().toString()
        val memberId = UUID.randomUUID().toString()
        return try {
            db.tenant(groupId) { connection ->
                val identity = verifyOrRefuse(connection, request.assertion)
                // Re-check in the write transaction: a concurrent exchange may have provisioned the subject.
                val raced = lookupIdentity(connection, identity.issuer, identity.subject)
                if (raced != null) {
                    if (raced.deleted) throw Refusal("E_AUTH", AUTH_FAILED)
                    throw RetryAsExisting()
                }
                if (wrappedKey == null || request.platform != "android") {
                    throw Refusal("E_FIRST_DEVICE", FIRST_DEVICE_MESSAGE)
                }
                val displayName = identity.name?.takeIf { it.isNotBlank() } ?: request.name
                accounts.createAccountGroupAndMember(
                    connection,
                    accountId,
                    groupId,
                    memberId,
                    phone = null,
                    passwordHash = null,
                    displayName = displayName,
                )
                // Insert the identity before any further write so a later failure
                // proves the whole chain (including this row and the jti) rolls back.
                connection.prepareStatement(
                    "insert into account_identities(account_id, issuer, subject) values (?::uuid, ?, ?)",
                ).use {
                    it.setString(1, accountId)
                    it.setString(2, identity.issuer)
                    it.setString(3, identity.subject)
                    it.executeUpdate()
                }
                val device = accounts.issueSignedInDevice(
                    connection,
                    accountId,
                    groupId,
                    memberId,
                    request.platform,
                    request.name,
                    publicKey,
                    request.pushToken,
                )
                connection.prepareStatement(
                    "insert into personal_key_wraps(group_id, device_id, wrapped_key, wrapper_device_id) " +
                        "values (?::uuid, ?::uuid, ?, ?::uuid)",
                ).use {
                    it.setString(1, groupId)
                    it.setString(2, device.deviceId)
                    it.setBytes(3, wrappedKey)
                    it.setString(4, device.deviceId)
                    it.executeUpdate()
                }
                ExchangeOutcome.Ok(
                    ExchangeResult(
                        accountId = accountId,
                        deviceId = device.deviceId,
                        groupId = groupId,
                        accessToken = device.access.token,
                        refreshToken = device.refresh.token,
                        expiresAt = device.access.expiresAt,
                        provisioned = true,
                        keyState = KEY_HELD,
                    ),
                )
            }
        } catch (problem: SQLException) {
            // A concurrent exchange inserted the same (issuer, subject); retry as an existing account.
            if (problem.sqlState == "23505") throw RetryAsExisting()
            throw problem
        }
    }

    private fun exchangeExisting(request: ExchangeRequest, publicKey: ByteArray): ExchangeOutcome =
        try {
            val candidate = candidateIdentity(request.assertion)
                ?: return verifyThenRefuseUnauthorized(request.assertion)
            val existing = lookupIdentity(candidate.first, candidate.second)
                ?: throw Refusal("E_AUTH", AUTH_FAILED)
            if (existing.deleted) return verifyThenRefuseUnauthorized(request.assertion)
            val location = accounts.resolvePersonalLocation(existing.accountId)
                // The pre-lookup runs before assertion verification; a corrupt
                // account without a personal space must not leak E_TENANT to an
                // unauthenticated caller. Verify and roll back for the uniform 401.
                ?: return verifyThenRefuseUnauthorized(request.assertion)
            db.tenant(location.groupId) { connection ->
                val identity = verifyOrRefuse(connection, request.assertion)
                val live = lookupIdentity(connection, identity.issuer, identity.subject)
                if (live == null || live.accountId != existing.accountId || live.deleted) {
                    throw Refusal("E_AUTH", AUTH_FAILED)
                }
                if (request.selfWrappedKey != null) {
                    throw Refusal("E_SCHEMA", "selfWrappedKey is only allowed for the first device")
                }
                if (!personalLocationStanding(connection, existing.accountId, location.groupId, location.memberId)) {
                    throw Refusal("E_TENANT", "account has no personal space")
                }
                val device = accounts.issueSignedInDevice(
                    connection,
                    existing.accountId,
                    location.groupId,
                    location.memberId,
                    request.platform,
                    request.name,
                    publicKey,
                    request.pushToken,
                )
                ExchangeOutcome.Ok(
                    ExchangeResult(
                        accountId = existing.accountId,
                        deviceId = device.deviceId,
                        groupId = location.groupId,
                        accessToken = device.access.token,
                        refreshToken = device.refresh.token,
                        expiresAt = device.access.expiresAt,
                        provisioned = false,
                        keyState = KEY_WAITING,
                    ),
                )
            }
        } catch (refusal: Refusal) {
            refusal.outcome()
        }

    /** Verifies the assertion and records its jti on the transaction connection. */
    private fun verifyOrRefuse(connection: Connection, assertion: String): DmIdentity =
        when (val result = verifier.verify(assertion, PgAssertionUsesStore(connection))) {
            is DmVerification.Accepted -> result.identity
            is DmVerification.Rejected -> throw Refusal("E_AUTH", AUTH_FAILED)
        }

    /**
     * Verifies the assertion inside a transaction that is always rolled back, so
     * a deleted account still logs the verifier reason without persisting a jti.
     */
    private fun verifyThenRefuseUnauthorized(assertion: String): ExchangeOutcome.Refused =
        try {
            db.read { connection ->
                verifier.verify(assertion, PgAssertionUsesStore(connection))
                throw Refusal("E_AUTH", AUTH_FAILED)
            }
        } catch (refusal: Refusal) {
            refusal.outcome()
        }

    private fun lookupIdentity(issuer: String, subject: String): ExistingIdentity? =
        db.read { connection -> lookupIdentity(connection, issuer, subject) }

    private fun lookupIdentity(connection: Connection, issuer: String, subject: String): ExistingIdentity? =
        connection.prepareStatement(
            "select i.account_id::text, a.deleted_at is not null " +
                "from account_identities i join accounts a on a.id = i.account_id " +
                "where i.issuer = ? and i.subject = ?",
        ).use {
            it.setString(1, issuer)
            it.setString(2, subject)
            it.executeQuery().use { rows ->
                if (rows.next()) ExistingIdentity(rows.getString(1), rows.getBoolean(2)) else null
            }
        }

    /** Re-checks the personal group, owner member and live membership inside the write transaction. */
    private fun personalLocationStanding(
        connection: Connection,
        accountId: String,
        groupId: String,
        memberId: String,
    ): Boolean =
        connection.prepareStatement(
            "select 1 from groups g join members m on m.group_id = g.id " +
                "where g.id = ?::uuid and g.kind = 'personal' and g.owner_account_id = ?::uuid " +
                "and m.id = ?::uuid and m.account_id = ?::uuid and m.removed_at is null",
        ).use {
            it.setString(1, groupId)
            it.setString(2, accountId)
            it.setString(3, memberId)
            it.setString(4, accountId)
            it.executeQuery().use { rows -> rows.next() }
        }

    private fun validate(request: ExchangeRequest): String? {
        if (request.platform !in PLATFORMS) {
            return "platform must be android, windows or digitalmate-server"
        }
        accounts.validateName(request.name)?.let { return it }
        if (request.alg != "x25519") return "alg must be x25519"
        val publicKey = accounts.decodeKey(request.publicKey) ?: return "publicKey is not base64"
        if (publicKey.size != 32) return "publicKey must be 32 bytes"
        if (request.selfWrappedKey != null) {
            val wrapped = accounts.decodeKey(request.selfWrappedKey) ?: return "selfWrappedKey is not base64"
            if (wrapped.isEmpty() || wrapped.size > AccountService.MAX_WRAP_BYTES) {
                return "selfWrappedKey must be at most ${AccountService.MAX_WRAP_BYTES} bytes"
            }
        }
        if (request.pushToken != null && request.pushToken.length > AccountService.MAX_PUSH_TOKEN) {
            return "pushToken is too long"
        }
        return null
    }

    /**
     * Reads iss/sub from the unverified payload only to pick the candidate
     * personal group. The write transaction always re-verifies the assertion and
     * re-checks the verified identity before writing.
     */
    private fun candidateIdentity(assertion: String): Pair<String, String>? {
        val first = assertion.indexOf('.')
        val second = if (first < 0) -1 else assertion.indexOf('.', first + 1)
        if (first <= 0 || second <= first + 1) return null
        val bytes = try {
            Base64.getUrlDecoder().decode(assertion.substring(first + 1, second))
        } catch (_: IllegalArgumentException) {
            return null
        }
        val payload = try {
            Json.parseToJsonElement(String(bytes, StandardCharsets.UTF_8)) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        val issuer = (payload["iss"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val subject = (payload["sub"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        return issuer to subject
    }

    private companion object {
        const val AUTH_FAILED = "authentication failed"
        const val FIRST_DEVICE_MESSAGE = "the first device must be android with a self-wrapped key"
        const val KEY_HELD = "held"
        const val KEY_WAITING = "waiting"
        const val RATE_LIMITED = "too many attempts"
        val PLATFORMS = setOf("android", "windows", "digitalmate-server")
    }
}

/**
 * Builds the DigitalMate exchange service from HOPA_DM_ISSUER and exactly one
 * JWKS source (HOPA_DM_JWKS_FILE or HOPA_DM_JWKS_URL). Called only in digitalmate mode.
 */
internal fun dmExchangeService(
    env: Map<String, String>,
    database: Database,
    accounts: AccountService,
    log: EventLog = EventLog.None,
    clock: () -> Instant = Instant::now,
): ExchangeService {
    val issuer = env["HOPA_DM_ISSUER"]?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw IllegalArgumentException("HOPA_DM_ISSUER is required when HOPA_AUTH_MODE=digitalmate")
    val jwks = DmJwks.fromEnvironment(env) { clock().toEpochMilli() }
    val verifier = DmAssertionVerifier(issuer, jwks, clock = clock, log = log)
    return ExchangeService(
        database,
        accounts,
        verifier,
        clock = { clock().toEpochMilli() },
    )
}
