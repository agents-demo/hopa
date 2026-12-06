package com.hopa.sidecar.board

import com.hopa.backend.board.client.KeyFingerprint
import com.hopa.backend.board.client.ScopeKeys
import com.hopa.backend.board.client.VerifiedDevice
import com.hopa.backend.pairing.X25519Keys
import com.hopa.board.model.Permissions
import com.hopa.board.model.Scope
import java.nio.file.Path
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** W1.4: the private scope on the PC, with D16 in both directions and no key text in any log. */
class BoardKeysTest {
    @TempDir
    lateinit var dir: Path

    private val phonePrivate = X25519Keys.generatePrivateKey()
    private val phonePublic = X25519Keys.publicKeyBytes(phonePrivate)
    private val privateScopeKey = ScopeKeys(phonePrivate, emptyList()).newKey()

    /** The phone bootstrapped epoch 1 and wrapped the key for the PC. */
    private fun phoneHoldsKey(server: FakeBoardServer, rig: BoardRig) {
        server.devices.first { it.id == BoardKit.PHONE }.publicKey = phonePublic
        server.devices.first { it.id == BoardKit.PC }.publicKey = rig.publicKey
        val phoneKeys = ScopeKeys(phonePrivate, listOf(VerifiedDevice(BoardKit.PC, rig.publicKey), VerifiedDevice(BoardKit.PHONE, phonePublic)))
        server.currentEpoch = 1
        server.wraps[BoardKit.PHONE to 1] = FakeBoardServer.Wrap(phoneKeys.wrapFor(BoardKit.PHONE, privateScopeKey)!!, BoardKit.PHONE)
        server.wraps[BoardKit.PC to 1] = FakeBoardServer.Wrap(phoneKeys.wrapFor(BoardKit.PC, privateScopeKey)!!, BoardKit.PHONE)
    }

    @Test
    fun `a wrap from an unverified device is refused until the fingerprint is compared`() = runBlocking {
        val server = BoardRig.server()
        val rig = BoardRig(server, dir)
        phoneHoldsKey(server, rig)
        server.appendOp(BoardKit.PHONE, "private", BoardKit.create("op-p", "item-p"), privateScopeKey, keyEpoch = 1)
        rig.keys.load(emptyMap())

        rig.host.sync()

        assertFalse(rig.keys.holdsPrivate())
        assertNull(rig.view().scopes.private)
        val status = rig.keys.status(holder = true)
        assertEquals("verify_wrapper", status.state)
        assertEquals(listOf(PeerToVerify(BoardKit.PHONE, KeyFingerprint.of(phonePublic))), status.toVerify)
        assertTrue(rig.vault.isEmpty())
        // A fingerprint the PC was never offered changes nothing.
        assertFalse(rig.keys.verify(BoardKit.PHONE, "0000 0000 0000 0000 0000 0000 0000 0000"))

        // The person compares the phone's fingerprint on both screens.
        assertTrue(rig.keys.verify(BoardKit.PHONE, KeyFingerprint.of(phonePublic)))
        rig.host.sync()

        assertTrue(rig.keys.holdsPrivate())
        assertArrayEquals(privateScopeKey, rig.vault.getValue(1))
        assertEquals(listOf("item-p"), rig.items(Scope.PRIVATE).map { it.id })
        assertEquals("held", rig.keys.status(holder = true).state)
    }

    @Test
    fun `the admitting phone's key is verified, so its wrap opens at once`() = runBlocking {
        val server = BoardRig.server()
        val rig = BoardRig(server, dir)
        phoneHoldsKey(server, rig)
        rig.trust.add(TrustedKey.of(null, phonePublic, TrustedKey.ADMISSION))
        rig.keys.load(emptyMap())

        rig.host.sync()

        assertTrue(rig.keys.holdsPrivate())
        assertTrue(Scope.PRIVATE in rig.host.withBoard { e, _ -> e.scopes }!!)
        assertTrue(
            server.httpCalls.contains("GET /v1/scope-keys/private?group=${BoardKit.GROUP}"),
            "the private key read names the resolved board group: ${server.httpCalls}",
        )
    }

    @Test
    fun `private ops wait for the key and are pulled from seq 0 once it arrives`() = runBlocking {
        val server = BoardRig.server()
        val rig = BoardRig(server, dir)
        phoneHoldsKey(server, rig)
        server.appendOp(BoardKit.PHONE, "private", BoardKit.create("op-p", "item-p"), privateScopeKey, keyEpoch = 1)
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-s", "item-s"), BoardRig.GROUP_KEY)
        // Until the host has loaded its keys, the PC replays shared only and asks for nothing.
        rig.host.sync()
        assertEquals(0, server.keyRequests)
        assertNull(rig.view().scopes.private)
        assertEquals(listOf("item-s"), rig.items().map { it.id })

        rig.keys.load(mapOf(1 to privateScopeKey))
        rig.host.sync()

        assertEquals(listOf("item-p"), rig.items(Scope.PRIVATE).map { it.id })
        assertEquals(1L, server.cursors[BoardKit.PC to "private"])
    }

    @Test
    fun `with no key in the group a holder's PC bootstraps epoch 1 and keeps it in the vault`() = runBlocking {
        val server = BoardRig.server()
        val rig = BoardRig(server, dir)
        rig.keys.load(emptyMap())

        rig.host.sync()

        assertEquals(1, server.currentEpoch)
        assertTrue(rig.vault.containsKey(1))
        assertTrue(
            server.httpCalls.contains("POST /v1/scope-keys/private?group=${BoardKit.GROUP}"),
            "the private bootstrap names the resolved board group: ${server.httpCalls}",
        )
        assertEquals(ProposeResult.Queued("pc-1"), rig.host.propose(Scope.PRIVATE, BoardKit.createBody("item-p")))
        rig.host.sync()
        val stored = server.opsIn("private").single()
        assertEquals(1, stored.keyEpoch)
        assertEquals(listOf("item-p"), rig.items(Scope.PRIVATE).map { it.id })
    }

    @Test
    fun `the PC wraps only for verified devices of holders`() = runBlocking {
        val server = BoardRig.server()
        val trusted = X25519Keys.publicKeyBytes(X25519Keys.generatePrivateKey())
        server.devices += FakeBoardServer.Device("device-trusted", BoardKit.HOLDER)
        server.devices += FakeBoardServer.Device("device-unknown", BoardKit.HOLDER)
        server.devices += FakeBoardServer.Device("device-of-b", BoardKit.OTHER)
        server.devices += FakeBoardServer.Device("device-revoked", BoardKit.HOLDER, revoked = true)
        val rig = BoardRig(server, dir)
        rig.trust.add(TrustedKey.of("device-trusted", trusted, TrustedKey.COMPARED))
        rig.keys.load(emptyMap())

        rig.host.sync()

        val wrapped = server.wraps.keys.filter { it.second == 1 }.map { it.first }.toSet()
        assertEquals(setOf(BoardKit.PC, "device-trusted"), wrapped)
        assertEquals(listOf(BoardKit.PHONE, "device-unknown"), rig.keys.status(holder = true).unverifiedTargets)
    }

    @Test
    fun `a member without board private never asks for the key`() = runBlocking {
        val server = BoardRig.server(pcMember = BoardKit.OTHER)
        val rig = BoardRig(server, dir)
        rig.keys.load(emptyMap())

        rig.host.sync()

        assertEquals(0, server.keyRequests)
        assertEquals("not_holder", rig.keys.status(holder = rig.host.holdsPrivatePermission()).state)
        assertEquals(ProposeResult.Refused(BoardHost.SCOPE_NOT_HELD), rig.host.propose(Scope.PRIVATE, BoardKit.createBody("x")))
    }

    @Test
    fun `no key, wrap or fingerprint text in any log line`() = runBlocking {
        val server = BoardRig.server()
        server.members[0] = server.members[0].copy(permissions = listOf(Permissions.BOARD_PRIVATE))
        val rig = BoardRig(server, dir)
        phoneHoldsKey(server, rig)
        rig.keys.load(emptyMap())
        rig.host.sync() // refused: unverified wrapper
        rig.keys.verify(BoardKit.PHONE, KeyFingerprint.of(phonePublic))
        rig.host.sync() // opened

        val secrets = listOf(
            Base64.getEncoder().encodeToString(privateScopeKey),
            Base64.getUrlEncoder().withoutPadding().encodeToString(privateScopeKey),
            Base64.getEncoder().encodeToString(rig.groupKey),
            Base64.getUrlEncoder().withoutPadding().encodeToString(server.wraps.getValue(BoardKit.PC to 1).wrapped),
            KeyFingerprint.of(phonePublic),
            KeyFingerprint.of(phonePublic).replace(" ", ""),
        )
        assertTrue(rig.logs.isNotEmpty())
        for (line in rig.logs) {
            for (secret in secrets) assertFalse(secret in line, "a log line carries key material: $line")
        }
    }
}
