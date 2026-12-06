package com.hopa.backend.board

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardFrames.online
import com.hopa.backend.board.BoardGroups.HOLDER
import com.hopa.backend.board.BoardGroups.MEMBER
import com.hopa.backend.board.client.AppendResult
import com.hopa.backend.board.client.BoardCipher
import com.hopa.backend.board.client.BoardHttp
import com.hopa.backend.board.client.BoardLink
import com.hopa.backend.board.client.HttpAnswer
import com.hopa.backend.board.client.ScopeKeyAnswer
import com.hopa.backend.board.client.ScopeKeys
import com.hopa.backend.board.client.Unwrapped
import com.hopa.backend.board.client.VerifiedDevice
import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.harness.FakeDevice
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.module
import com.hopa.backend.pairing.X25519Keys
import com.hopa.backend.protocol.Envelope
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import com.hopa.backend.wire.BackendEnvelope
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.util.UUID
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The whole board flow with the client core's own pieces (B4.5, switched to them in C4): the private
 * key is wrapped with `ScopeKeys` (KeyWrap under `hopa.scope.key.wrap.v1`, only for verified keys,
 * D16), ops are sealed with `BoardCipher` (the D13 AAD) and appended and pulled through `BoardLink`
 * against the real routes and gateway. A member without `board.private` gets only `shared`. A
 * ciphertext replayed under another op id is stored (the server cannot tell) but no device can open it.
 */
class BoardEndToEndTest {
    private val db = PostgresHarness.appDatabase()
    private val store = PgBoardStore(db)

    private class Keys(val publicKey: ByteArray, val privateKey: ByteArray)

    private fun keysFor(device: DeviceIdentity): Keys {
        val pair = X25519Keys.generate()
        val keys = Keys(X25519Keys.publicKeyBytes(pair.public), pair.private.encoded)
        BoardGroups.setPublicKey(device, keys.publicKey)
        return keys
    }

    /** The board link's HTTP port over the in-process test server, as one device. */
    private class TestHttp(private val client: HttpClient, private val device: DeviceIdentity) : BoardHttp {
        private suspend fun answer(response: HttpResponse) = HttpAnswer(response.status.value, response.bodyAsText())

        override suspend fun get(path: String) = answer(client.get(path) { auth() })

        override suspend fun post(path: String, json: String) = answer(
            client.post(path) {
                auth()
                contentType(ContentType.Application.Json)
                setBody(json)
            },
        )

        override suspend fun put(path: String, json: String) = answer(
            client.put(path) {
                auth()
                contentType(ContentType.Application.Json)
                setBody(json)
            },
        )

        private fun io.ktor.client.request.HttpRequestBuilder.auth() = header("Authorization", "Bearer tok-${device.deviceId}")
    }

    private fun toServer(frame: BackendEnvelope) = Envelope(
        v = frame.v,
        id = frame.id,
        type = frame.type,
        ts = frame.ts,
        trace = frame.trace,
        from = frame.from,
        to = frame.to,
        task = frame.task,
        body = frame.body,
    )

    private fun toClient(frame: Envelope) = BackendEnvelope(
        v = frame.v,
        id = frame.id,
        type = frame.type,
        ts = frame.ts,
        trace = frame.trace,
        from = frame.from,
        to = frame.to,
        task = frame.task,
        body = frame.body,
    )

    /** Appends through [link] on [socket] and feeds the gateway's answer back to the link. */
    private suspend fun append(link: BoardLink, socket: FakeDevice, scope: String, opId: String, epoch: Int, ct: ByteArray) =
        coroutineScope {
            val result = async { link.append(scope, opId, epoch, ct) }
            link.receive(toClient(socket.expect("board.op.ack")))
            result.await()
        }

    /** Pulls every op of [scope] through [link] and opens each at its own place. */
    private suspend fun pullAndOpen(link: BoardLink, group: String, scope: String, key: ByteArray): Map<String, Result<String>> =
        link.pullAll(scope, after = 0).associate { op ->
            op.opId to runCatching {
                BoardCipher.open(key, BoardCipher.Place(group, scope, op.opId, op.keyEpoch), op.ct).toString(Charsets.UTF_8)
            }
        }

    @Test
    fun `holders share a key, devices decrypt what they pull, a member without board private sees only shared`() = testApplication {
        val devices = BoardGroups.seed(listOf(HOLDER, HOLDER, MEMBER))
        val (ana, ben, cai) = devices
        val anaKeys = keysFor(ana)
        val benKeys = keysFor(ben)
        keysFor(cai)
        val groupKey = KeyWrap.generateContentKey() // ADR-0026's key, shared at pairing
        application {
            module(
                ServerConfig(
                    version = "0.1.0",
                    auth = MapAuth(devices.associateBy { "tok-${it.deviceId}" }),
                    devices = PgDevices(db),
                    boardStore = store,
                ),
            )
        }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)
        val anaLink = BoardLink(TestHttp(client, ana), send = { anaSocket.send(toServer(it)) })
        val benLink = BoardLink(TestHttp(client, ben), send = {})
        val caiLink = BoardLink(TestHttp(client, cai), send = {})

        // Ana verified both holders' keys (she admitted Ben's device); Ben verified hers (D16).
        val anaScope = ScopeKeys(
            anaKeys.privateKey,
            listOf(VerifiedDevice(ana.deviceId, anaKeys.publicKey), VerifiedDevice(ben.deviceId, benKeys.publicKey)),
        )
        val benScope = ScopeKeys(benKeys.privateKey, listOf(VerifiedDevice(ana.deviceId, anaKeys.publicKey)))

        // Ana bootstraps the private key and wraps it for Ben.
        val bootstrap = anaLink.scopeKey("private") as ScopeKeyAnswer.Missing
        assertEquals(1, bootstrap.bootstrapEpoch)
        val privateKey = anaScope.newKey()
        assertEquals(201, anaLink.putScopeKey("private", ana.deviceId, anaScope.wrapFor(ana.deviceId, privateKey)!!, 1).status)
        assertEquals(201, anaLink.putScopeKey("private", ben.deviceId, anaScope.wrapFor(ben.deviceId, privateKey)!!, 1).status)

        // Ben unwraps it with the wrapper's public key the server returns, which he verified.
        val held = benLink.scopeKey("private") as ScopeKeyAnswer.Held
        val benPrivateKey = (benScope.unwrap(held.wrappedKey, held.wrapperPublicKey!!) as Unwrapped.Key).key
        assertArrayEquals(privateKey, benPrivateKey)

        // Ana appends one op in each scope over the gateway.
        val group = ana.groupId
        val privateOp = UUID.randomUUID().toString()
        val privateCt = BoardCipher.seal(
            privateKey,
            BoardCipher.Place(group, BoardScopes.PRIVATE, privateOp, 1),
            "a surprise party for Cai on Friday".toByteArray(),
        )
        assertTrue(append(anaLink, anaSocket, BoardScopes.PRIVATE, privateOp, 1, privateCt) is AppendResult.Acked)
        val sharedOp = UUID.randomUUID().toString()
        val sharedCt = BoardCipher.seal(groupKey, BoardCipher.Place(group, BoardScopes.SHARED, sharedOp, 0), "buy milk".toByteArray())
        assertTrue(append(anaLink, anaSocket, BoardScopes.SHARED, sharedOp, 0, sharedCt) is AppendResult.Acked)

        assertEquals("a surprise party for Cai on Friday", pullAndOpen(benLink, group, "private", benPrivateKey)[privateOp]!!.getOrThrow())
        assertEquals("buy milk", pullAndOpen(benLink, group, "shared", groupKey)[sharedOp]!!.getOrThrow())
        assertEquals("buy milk", pullAndOpen(caiLink, group, "shared", groupKey)[sharedOp]!!.getOrThrow())
        assertEquals(HttpStatusCode.Forbidden.value, TestHttp(client, cai).get("/v1/board/ops?scope=private").status)
        assertTrue(caiLink.scopeKey("private") is ScopeKeyAnswer.Missing)

        // The same ciphertext under another op id: stored, but it opens nowhere.
        val replayOp = UUID.randomUUID().toString()
        assertTrue(append(anaLink, anaSocket, BoardScopes.PRIVATE, replayOp, 1, privateCt) is AppendResult.Acked)
        val opened = pullAndOpen(benLink, group, "private", benPrivateKey)
        assertTrue(opened[privateOp]!!.isSuccess)
        assertThrows(AEADBadTagException::class.java) { opened[replayOp]!!.getOrThrow() }
        // Nor under the other scope's key and place.
        val crossScope = runCatching {
            BoardCipher.open(groupKey, BoardCipher.Place(group, BoardScopes.SHARED, privateOp, 0), privateCt)
        }
        assertTrue(crossScope.exceptionOrNull() is AEADBadTagException)
    }
}
