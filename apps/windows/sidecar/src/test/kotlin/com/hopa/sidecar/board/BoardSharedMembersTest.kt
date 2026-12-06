package com.hopa.sidecar.board

import com.hopa.backend.pairing.X25519Keys
import com.hopa.board.model.Permissions
import com.hopa.board.model.Scope
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * Critical 2 (R48): after the personal-space move the roster's member ids are
 * the shared group's, not the token's personal member. A holder's PC must both
 * write the shared board as its shared member and wrap the group key for a
 * newcomer's device, so the newcomer's `pendingKey` clears and its PC can open
 * and propose shared ops.
 */
class BoardSharedMembersTest {
    @TempDir
    lateinit var first: Path

    @TempDir
    lateinit var second: Path

    private val newcomer = "device-newcomer"
    private val newcomerKey = X25519Keys.generatePrivateKey()
    private val holderKey = X25519Keys.generatePrivateKey()

    @Test
    fun `a holder wraps the group key for a newcomer and both use their shared member`() = runBlocking {
        val server = BoardRig.server()
        server.members.clear()
        server.members += FakeBoardServer.FakeMember(
            BoardKit.HOLDER,
            "A",
            listOf(Permissions.BOARD_PRIVATE, "board.write"),
        )
        server.members += FakeBoardServer.FakeMember(BoardKit.OTHER, "B", listOf("board.write"))
        server.devices.clear()
        server.devices += FakeBoardServer.Device(
            BoardKit.PC,
            BoardKit.HOLDER,
            publicKey = X25519Keys.publicKeyBytes(holderKey),
        )
        server.devices += FakeBoardServer.Device(
            newcomer,
            BoardKit.OTHER,
            publicKey = X25519Keys.publicKeyBytes(newcomerKey),
        )
        // The holder's PC already holds the shared key, so it may hand it out.
        server.sharedWraps[BoardKit.PC to 0] = FakeBoardServer.Wrap(ByteArray(60) { 1 }, BoardKit.PC)

        val holder = BoardRig(server, first, device = BoardKit.PC, privateKey = holderKey)
        assertTrue(holder.host.sync())
        assertNotNull(
            server.sharedWraps[newcomer to 0],
            "the holder wraps the group key for the newcomer's device",
        )
        // The roster read that distributed the key predates the write, so refresh
        // it: the newcomer's pendingKey is derived from the wrap that just landed.
        holder.host.reconnected()
        assertTrue(holder.host.sync())
        val roster = holder.host.roster().first
        assertEquals(false, roster.single { it.id == BoardKit.OTHER }.pendingKey, "the newcomer is no longer pending")

        assertTrue(holder.host.propose(Scope.SHARED, BoardKit.createBody("item-1")) is ProposeResult.Queued)
        holder.host.sync()
        assertEquals(
            BoardKit.HOLDER,
            server.opsIn("shared").last().member,
            "the holder writes as its shared member, not its personal one",
        )

        val fresh = BoardRig(server, second, device = newcomer, privateKey = newcomerKey, idPrefix = "fresh")
        assertTrue(fresh.host.sync())
        assertEquals(
            BoardKit.OTHER,
            fresh.host.withBoard { engine, _ -> engine.snapshot().memberId },
            "the engine uses the roster's shared member id",
        )
        assertEquals(listOf("item-1"), fresh.items().map { it.id }, "the newcomer opens the shared op")

        val written = fresh.host.propose(Scope.SHARED, BoardKit.createBody("item-2"))
        assertTrue(written is ProposeResult.Queued, "the fresh PC can write: $written")
        fresh.host.sync()
        assertEquals(BoardKit.OTHER, server.opsIn("shared").last().member, "the fresh PC can write")
    }
}
