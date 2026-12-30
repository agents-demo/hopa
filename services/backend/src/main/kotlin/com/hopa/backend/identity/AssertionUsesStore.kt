package com.hopa.backend.identity

import java.sql.Connection
import java.sql.Timestamp
import java.time.Instant

/**
 * Records a consumed assertion id. Implementations must run inside the caller's
 * transaction and must not commit or roll back: T205 calls this with the
 * connection of its single exchange transaction.
 *
 * The verifier passes `expires_at = exp + 60 s` (the assertion expiry plus the
 * leeway, covering the whole window in which the assertion is accepted). The
 * `expires_at <= now` sweep therefore keeps a row until the assertion can no
 * longer be accepted, and the maintenance sweep must use the same rule.
 */
interface AssertionUsesStore {
    /**
     * Records [jti] until [expiresAt] unless it is already recorded, sweeping
     * rows whose `expires_at` is at or before [now] first. Returns false when
     * [jti] is a replay.
     */
    fun recordIfUnused(jti: String, expiresAt: Instant, now: Instant): Boolean
}

/**
 * The Postgres `assertion_uses` store (V13). It uses the connection it is
 * given and never opens, commits, or rolls back a transaction.
 */
class PgAssertionUsesStore(private val connection: Connection) : AssertionUsesStore {
    override fun recordIfUnused(jti: String, expiresAt: Instant, now: Instant): Boolean {
        sweepExpired(now)
        val inserted = connection.prepareStatement(
            "insert into assertion_uses(jti, expires_at) values (?, ?) on conflict (jti) do nothing",
        ).use { statement ->
            statement.setString(1, jti)
            statement.setTimestamp(2, Timestamp.from(expiresAt))
            statement.executeUpdate()
        }
        return inserted == 1
    }

    /** Deletes rows whose `expires_at` is at or before [now]; caller owns the transaction. */
    fun sweepExpired(now: Instant): Int = sweepExpired(connection, now)

    companion object {
        /** The maintenance-path sweep; caller owns the transaction. */
        fun sweepExpired(connection: Connection, now: Instant): Int =
            connection.prepareStatement("delete from assertion_uses where expires_at <= ?").use { statement ->
                statement.setTimestamp(1, Timestamp.from(now))
                statement.executeUpdate()
            }
    }
}
