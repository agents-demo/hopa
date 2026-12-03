package com.hopa.backend.store

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.sql.Connection
import org.flywaydb.core.Flyway

/**
 * The pool and the only ways to touch SQL.
 *
 * [tenant] sets `hopa.group_id` for the transaction; [account] sets
 * `hopa.account_id` so a caller can read only its own member rows before a
 * group is chosen; [token] sets `hopa.token_hash` so a token row can only be
 * read by a caller who already holds that token; [invite] sets
 * `hopa.invite_hash` so an invite can be found before its group is known;
 * [tenantAndToken] sets both when one statement must be allowed by the
 * presented-hash branch and checked by the tenant branch (a vouch binding a
 * pending pairing to its group); [revokeDevice] adds the one device whose
 * wraps a revoke may delete in every group. All are `SET LOCAL`
 * (`set_config(..., true)`), so the value cannot leak to the next borrower of a
 * pooled connection. A query outside these helpers sees nothing, because the
 * policies default to deny.
 */
class Database(internal val dataSource: HikariDataSource) : AutoCloseable {
    fun migrate(locations: List<String> = listOf("classpath:db/migration")): Int =
        Flyway.configure()
            .dataSource(dataSource)
            .locations(*locations.toTypedArray())
            .load()
            .migrate()
            .migrationsExecuted

    /**
     * Applies the optional admin-lookup migration through its own history table.
     * The core schema never depends on it: a managed Postgres that cannot create
     * the BYPASSRLS owner sets HOPA_ADMIN_LOOKUPS=false and skips this entirely.
     *
     * A history stopped at V5 cannot take the V6 step after core V12, because V6
     * still reads the pre-V12 tenant. Refuse before Flyway reaches V6 so the boot
     * path names the repair instead of failing inside a SQL body.
     */
    fun applyAdminLookups(): Int {
        requireAdminHistoryPastV5()
        return Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/admin")
            .table("hopa_admin_schema_history")
            // The core schema is already present; this history is new. Baseline
            // at 6 so a fresh install starts with V7, the first admin migration
            // written against the renamed `groups` schema. V5/V6 describe the
            // pre-V12 tenant schema and cannot run after V12; production
            // histories that already applied them only run V7. V7 provisions
            // the `hopa_admin` role when a fresh install skipped V5.
            .baselineOnMigrate(true)
            .baselineVersion("6")
            .load()
            .migrate()
            .migrationsExecuted
    }

    private fun requireAdminHistoryPastV5() {
        dataSource.connection.use { connection ->
            val present = connection.createStatement().use { statement ->
                statement.executeQuery(
                    "select to_regclass('public.hopa_admin_schema_history') is not null",
                ).use { rows -> rows.next() && rows.getBoolean(1) }
            }
            if (!present) return
            val version = connection.createStatement().use { statement ->
                statement.executeQuery("select max(version::int) from hopa_admin_schema_history").use { rows ->
                    rows.next()
                    rows.getInt(1).takeUnless { rows.wasNull() }
                }
            }
            check(version != 5) {
                "admin lookups stopped at V5 and cannot take V6 after core V12: " +
                    "V6 still reads the pre-V12 tenant. Apply db/admin through V6 on the pre-V12 " +
                    "schema before core V12, or restore the pre-V12 dump and rerun the upgrade."
            }
        }
    }

    fun <T> tenant(groupId: String, block: (Connection) -> T): T =
        transaction(mapOf("hopa.group_id" to groupId), block)

    /**
     * A tenant transaction that may also read the named devices and their
     * members even when those devices live in another (personal) group. The
     * V12.2 `devices_board_lookup`/`members_board_lookup` policies only open
     * those rows while `hopa.board_device` names their ids; a shared scope-key
     * wrap needs this to authorize a member's device before the personal-space
     * move lands (R32). Never expose this to a request path.
     */
    fun <T> boardSharedLookup(groupId: String, deviceIds: Collection<String>, block: (Connection) -> T): T =
        transaction(
            mapOf(
                "hopa.group_id" to groupId,
                "hopa.board_device" to deviceIds.distinct().joinToString(","),
            ),
            block,
        )

    /**
     * The one revoke transaction: a tenant transaction that may also delete the
     * named device's `scope_key_wraps` in every group. V12.4's
     * `scope_key_wraps_revoke_*` policies read `hopa.revoke_device`; this is the
     * only helper that sets it and the caller must be that device's revoke.
     * Both settings are `SET LOCAL`, so neither survives the commit. Never use
     * it for anything else.
     */
    fun <T> revokeDevice(deviceId: String, groupId: String, block: (Connection) -> T): T =
        transaction(
            mapOf(
                "hopa.group_id" to groupId,
                "hopa.revoke_device" to deviceId,
            ),
            block,
        )

    /**
     * The membership lookup, before a group is chosen: the `members` policy
     * `members_account` lets this transaction read only rows whose `account_id`
     * matches. Never use it for a tenant table: with no group setting those
     * policies default to deny.
     */
    fun <T> account(accountId: String, block: (Connection) -> T): T =
        transaction(mapOf("hopa.account_id" to accountId), block)

    fun <T> token(tokenHashHex: String, block: (Connection) -> T): T =
        transaction(mapOf("hopa.token_hash" to tokenHashHex), block)

    /**
     * The invite lookup, before a group is chosen: `group_invites_presented`
     * lets this transaction read only the row whose `secret_hash` matches. The
     * setting is `SET LOCAL`, so it cannot leak to the next borrower. Acceptance
     * then re-reads the row in its group tenant before consuming it.
     */
    fun <T> invite(secretHashHex: String, block: (Connection) -> T): T =
        transaction(mapOf("hopa.invite_hash" to secretHashHex), block)

    /**
     * A transaction with no GUCs, for the global tables that carry no policy
     * (`admins`, `admin_sessions`, `accounts`). Never use it for a tenant table:
     * with no group or token setting those policies default to deny.
     */
    fun <T> read(block: (Connection) -> T): T = transaction(emptyMap(), block)

    /**
     * Both branches at once. A vouch presents the session's secret hash and is
     * checked against the vouching tenant, so the update is allowed by one
     * policy branch and validated by the other.
     */
    fun <T> tenantAndToken(
        groupId: String,
        tokenHashHex: String,
        block: (Connection) -> T,
    ): T = transaction(
        mapOf(
            "hopa.group_id" to groupId,
            "hopa.token_hash" to tokenHashHex,
        ),
        block,
    )

    override fun close() {
        dataSource.close()
    }

    private fun <T> transaction(settings: Map<String, String>, block: (Connection) -> T): T =
        dataSource.connection.use { connection ->
            val previousAutoCommit = connection.autoCommit
            connection.autoCommit = false
            try {
                settings.forEach { (key, value) ->
                    connection.prepareStatement("select set_config(?, ?, true)").use { statement ->
                        statement.setString(1, key)
                        statement.setString(2, value)
                        statement.execute()
                    }
                }
                val result = block(connection)
                connection.commit()
                result
            } catch (problem: Throwable) {
                connection.rollback()
                throw problem
            } finally {
                connection.autoCommit = previousAutoCommit
            }
        }

    companion object {
        internal data class ConnectionInfo(
            val jdbcUrl: String,
            val user: String,
            val password: String,
        )

        fun connect(
            jdbcUrl: String,
            user: String,
            password: String,
            maxPoolSize: Int = 10,
        ): Database {
            val config = HikariConfig().apply {
                this.jdbcUrl = jdbcUrl
                username = user
                this.password = password
                maximumPoolSize = maxPoolSize
                connectionTimeout = 10_000
            }
            return Database(HikariDataSource(config))
        }

        /**
         * Render exports `DATABASE_URL` as `postgres://user:pass@host:port/db`.
         * `JDBC_DATABASE_URL` is the escape hatch for a URL that is already JDBC.
         */
        fun fromEnvironment(env: Map<String, String> = System.getenv()): Database? =
            connectionInfo(env)?.let { connect(it.jdbcUrl, it.user, it.password) }

        internal fun connectionInfo(env: Map<String, String>): ConnectionInfo? {
            env["JDBC_DATABASE_URL"]?.let { jdbcUrl ->
                return ConnectionInfo(
                    jdbcUrl = jdbcUrl,
                    user = env["DATABASE_USER"].orEmpty(),
                    password = env["DATABASE_PASSWORD"].orEmpty(),
                )
            }
            val raw = env["DATABASE_URL"] ?: return null
            val uri = URI(raw)
            val userInfo = uri.rawUserInfo
            val user = userInfo
                ?.substringBefore(":")
                ?.let(::decodeUserInfo)
                .orEmpty()
            val password = userInfo
                ?.substringAfter(":", "")
                ?.let(::decodeUserInfo)
                .orEmpty()
            val port = if (uri.port == -1) 5432 else uri.port
            val query = uri.rawQuery?.let { "?$it" }.orEmpty()
            return ConnectionInfo(
                jdbcUrl = "jdbc:postgresql://${uri.host}:$port${uri.path}$query",
                user = user,
                password = password,
            )
        }

        /**
         * The userinfo is percent-encoded, not form-encoded: `+` is a literal
         * plus, so it must not be turned into a space by [URLDecoder].
         */
        private fun decodeUserInfo(value: String): String =
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8)
    }
}
