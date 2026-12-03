package com.hopa.backend.pairing

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `mint` for an existing group: the claimed device joins that group's
 * owner member, so a second pairing does not split the group in two.
 */
class PairingMintTest {
    private val db = PostgresHarness.appDatabase()
    private val clock = AtomicLong(1_763_212_800_000)
    private val pairing = PairingService(db, clock = clock::get, perMinute = 100)

    private fun claim(session: String): PairingOutcome<Claimed> = pairing.claim(
        ClaimRequest(
            session = session,
            platform = "windows",
            name = "Desktop",
            publicKey = Base64.getEncoder().encodeToString(ByteArray(32) { 1 }),
            alg = "x25519",
        ),
        "198.51.100.1",
    )

    @Test
    fun `a mint for an existing group puts the claimed device on its owner member`() {
        val group = newGroup()
        val owner = UUID.randomUUID().toString()
        seedGroup(db, group, newDevice(), owner)

        val minted = (pairing.mint("Home", "Second PC", "198.51.100.1", group) as PairingOutcome.Ok).value
        val claimed = (claim(minted.session) as PairingOutcome.Ok).value

        assertEquals(group, claimed.groupId)
        assertEquals(1, db.tenant(group) { connection -> connection.count("select count(*) from members") })
        assertEquals(
            listOf(owner, owner),
            db.tenant(group) { connection ->
                connection.strings("select member_id::text from devices order by created_at, id")
            },
        )
    }

    @Test
    fun `a mint for a new group creates its founder owner`() {
        val minted = pairing.mint("Fresh", "First phone", "198.51.100.2", null)

        val created = (minted as PairingOutcome.Ok).value
        val group = created.qr.substringAfter("&h=").substringBefore("&")
        assertEquals(1, db.tenant(group) { connection -> connection.count("select count(*) from groups") })
        assertEquals(1, db.tenant(group) { connection -> connection.count("select count(*) from members") })
        assertEquals(
            listOf("owner"),
            db.tenant(group) { connection -> connection.strings("select role from members") },
        )
    }

    private fun java.sql.Connection.count(sql: String): Int =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }

    private fun java.sql.Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }
}
