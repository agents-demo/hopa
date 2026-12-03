package com.hopa.backend.pairing

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardFrames
import com.hopa.backend.board.BoardResult
import com.hopa.backend.board.BoardScopes
import com.hopa.backend.board.BoardService
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import com.hopa.backend.store.PgBoardStore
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

    @Test
    fun `a bootstrap family creator can append a shared board op`() {
        val minted = (pairing.mint("Fresh", "First phone", "198.51.100.3", null) as PairingOutcome.Ok).value
        val claimed = (claim(minted.session) as PairingOutcome.Ok).value
        val group = claimed.groupId
        val member = db.tenant(group) { connection ->
            connection.prepareStatement("select member_id::text from devices where id = ?::uuid").use {
                it.setString(1, claimed.deviceId)
                it.executeQuery().use { rows -> rows.next(); rows.getString(1) }
            }
        }
        val permissions = db.tenant(group) { connection ->
            connection.prepareStatement("select permission from member_permissions where member_id = ?::uuid").use {
                it.setString(1, member)
                it.executeQuery().use { rows -> buildSet { while (rows.next()) add(rows.getString(1)) } }
            }
        }
        assertTrue("board.write" in permissions, "the family template creator can write the shared board")

        // The client bootstraps the group key after claiming; seed that wrap so
        // this test isolates the permission rule rather than the key exchange.
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key) " +
                    "values (?::uuid, 'shared', 0, ?::uuid, ?)",
            ).use {
                it.setString(1, group)
                it.setString(2, claimed.deviceId)
                it.setBytes(3, ByteArray(60) { 9 })
                it.executeUpdate()
            }
        }

        val identity = DeviceIdentity(claimed.deviceId, group, member)
        val append = BoardService(PgBoardStore(db)).append(
            identity,
            UUID.randomUUID().toString(),
            BoardScopes.SHARED,
            0,
            BoardFrames.ciphertext(),
        )

        assertTrue(append is BoardResult.Ok, "the bootstrap creator appends: $append")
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
