package com.hopa.backend.pairing

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newHousehold
import com.hopa.backend.harness.seedHousehold
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `mint` for an existing household: the claimed device joins that household's
 * owner member, so a second pairing does not split the household in two.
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
    fun `a mint for an existing household puts the claimed device on its owner member`() {
        val household = newHousehold()
        val owner = UUID.randomUUID().toString()
        seedHousehold(db, household, newDevice(), owner)

        val minted = (pairing.mint("Home", "Second PC", "198.51.100.1", household) as PairingOutcome.Ok).value
        val claimed = (claim(minted.session) as PairingOutcome.Ok).value

        assertEquals(household, claimed.householdId)
        assertEquals(1, db.tenant(household) { connection -> connection.count("select count(*) from members") })
        assertEquals(
            listOf(owner, owner),
            db.tenant(household) { connection ->
                connection.strings("select member_id::text from devices order by created_at, id")
            },
        )
    }

    @Test
    fun `a mint for a new household creates its founder owner`() {
        val minted = pairing.mint("Fresh", "First phone", "198.51.100.2", null)

        val created = (minted as PairingOutcome.Ok).value
        val household = created.qr.substringAfter("&h=").substringBefore("&")
        assertEquals(1, db.tenant(household) { connection -> connection.count("select count(*) from households") })
        assertEquals(1, db.tenant(household) { connection -> connection.count("select count(*) from members") })
        assertEquals(
            listOf("owner"),
            db.tenant(household) { connection -> connection.strings("select role from members") },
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
