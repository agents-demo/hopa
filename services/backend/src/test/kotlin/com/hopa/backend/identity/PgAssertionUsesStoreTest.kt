package com.hopa.backend.identity

import com.hopa.backend.harness.PostgresHarness
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class PgAssertionUsesStoreTest {
    private val db = PostgresHarness.appDatabase()
    private val now = Instant.ofEpochSecond(1_795_000_000L)

    @BeforeEach
    fun clearAssertionUses() {
        db.read { connection ->
            connection.createStatement().use { it.executeUpdate("delete from assertion_uses") }
        }
    }

    @Test
    fun `records a new jti and refuses a duplicate`() {
        val jti = newJti()
        val expiresAt = now.plusSeconds(120)

        db.read { connection ->
            val store = PgAssertionUsesStore(connection)
            assertTrue(store.recordIfUnused(jti, expiresAt, now))
            assertFalse(store.recordIfUnused(jti, expiresAt, now))
            assertEquals(expiresAt.epochSecond, storedEpoch(connection, jti))
        }
    }

    @Test
    fun `sweeps expired rows on insert and allows an expired jti to be reused`() {
        val expired = newJti()
        val live = newJti()

        db.read { connection ->
            val store = PgAssertionUsesStore(connection)
            assertTrue(store.recordIfUnused(expired, now.minusSeconds(1), now.minusSeconds(100)))
            assertEquals(1, count(connection, expired))

            assertTrue(store.recordIfUnused(live, now.plusSeconds(120), now))
            assertEquals(0, count(connection, expired))
            assertEquals(1, count(connection, live))

            assertTrue(store.recordIfUnused(expired, now.plusSeconds(120), now))
            assertEquals(1, count(connection, expired))
            assertFalse(store.recordIfUnused(live, now.plusSeconds(120), now))
        }
    }

    @Test
    fun `an explicit sweep deletes only expired rows`() {
        val expired = newJti()
        val live = newJti()

        db.read { connection ->
            val store = PgAssertionUsesStore(connection)
            assertTrue(store.recordIfUnused(expired, now.minusSeconds(1), now.minusSeconds(100)))
            assertTrue(store.recordIfUnused(live, now.plusSeconds(120), now.minusSeconds(100)))

            assertEquals(1, store.sweepExpired(now))
            assertEquals(0, count(connection, expired))
            assertEquals(1, count(connection, live))
        }
    }

    @Test
    fun `records inside the caller transaction without committing on its own`() {
        val jti = newJti()
        val expiresAt = now.plusSeconds(120)

        db.dataSource.connection.use { connection ->
            val previous = connection.autoCommit
            connection.autoCommit = false
            try {
                val store = PgAssertionUsesStore(connection)
                assertTrue(store.recordIfUnused(jti, expiresAt, now))

                // Another connection cannot see the row: it was not committed.
                assertEquals(0, db.read { other -> count(other, jti) })

                connection.rollback()
                assertEquals(0, count(connection, jti))

                assertTrue(store.recordIfUnused(jti, expiresAt, now))
                connection.commit()
            } finally {
                connection.autoCommit = previous
            }
        }

        assertEquals(1, db.read { connection -> count(connection, jti) })
    }

    private fun newJti(): String = "jti-" + UUID.randomUUID().toString().replace("-", "").take(32)

    private fun count(connection: Connection, jti: String): Int =
        connection.prepareStatement("select count(*) from assertion_uses where jti = ?").use { statement ->
            statement.setString(1, jti)
            statement.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
        }

    private fun storedEpoch(connection: Connection, jti: String): Long =
        connection.prepareStatement(
            "select extract(epoch from expires_at)::bigint from assertion_uses where jti = ?",
        ).use { statement ->
            statement.setString(1, jti)
            statement.executeQuery().use { rows ->
                assertTrue(rows.next(), "row for $jti missing")
                rows.getLong(1)
            }
        }
}
