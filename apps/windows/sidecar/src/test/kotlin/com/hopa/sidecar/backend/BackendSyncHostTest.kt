package com.hopa.sidecar.backend

import com.hopa.backend.sync.client.PullAnswer
import com.hopa.backend.sync.client.PushAck
import com.hopa.backend.sync.client.PushAnswer
import com.hopa.backend.sync.client.RemoteSyncOp
import com.hopa.backend.sync.client.SealedOp
import com.hopa.backend.sync.client.SyncCodec
import com.hopa.backend.sync.client.SyncDraft
import com.hopa.backend.sync.client.SyncHttp
import com.hopa.backend.sync.client.SyncKind
import com.hopa.contracts.chat.ChatMessage
import com.hopa.sidecar.store.ChatStore
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * One pull-then-push pass against a fake op log: the store rules live in
 * [ChatStore], the wire rules in the shared engine, and this class only maps
 * the two and decides when a pass runs.
 */
class BackendSyncHostTest {
    @Test
    fun `a signed-out pc makes no call`() = runBlocking {
        Harness(signedIn = false).use { harness ->
            assertEquals(0, harness.host().syncNow())
            assertEquals(0, harness.server.pulls)
            assertTrue(harness.server.pushBatches.isEmpty())
        }
    }

    @Test
    fun `a remote turn is applied once and the pass announces its thread`() = runBlocking {
        Harness().use { harness ->
            harness.server.seed(
                kind = SyncKind.TURN_APPEND,
                threadId = "c-remote",
                turnId = "m-remote",
                payload = turnPayload("user", "from the pc", 42),
                opId = "m-remote",
                clientAt = 42,
            )
            val host = harness.host()

            assertEquals(1, host.syncNow())

            val thread = harness.chats.allWithDeleted().single { it.id == "c-remote" }
            assertEquals(listOf("m-remote"), thread.messages.map { it.id })
            assertEquals("from the pc", thread.messages.single().text)
            assertEquals(42L, thread.messages.single().timestamp)
            assertEquals(listOf("c-remote"), harness.notified)

            // A second pass pulls nothing new and does not touch the store.
            assertEquals(0, host.syncNow())
            assertEquals(1, harness.chats.allWithDeleted().single { it.id == "c-remote" }.messages.size)
            assertEquals(listOf("c-remote"), harness.notified)
        }
    }

    @Test
    fun `a local turn is pushed under the turn's own id`() = runBlocking {
        Harness().use { harness ->
            val conversation = harness.chats.create()
            val message = harness.chats.append(conversation.id, "user", "hello")!!.messages.single()

            assertEquals(0, harness.host().syncNow())

            val batch = harness.server.pushBatches.single()
            val turn = batch.single { it.kind == SyncKind.TURN_APPEND && it.opId == message.id }
            assertEquals(message.id, turn.turnId)
            assertEquals(1, harness.server.opCount(message.id))
        }
    }

    @Test
    fun `the cursor survives a new host instance`() = runBlocking {
        Harness().use { harness ->
            harness.server.seed(
                SyncKind.TURN_APPEND,
                "c-1",
                "m-1",
                turnPayload("user", "hello", 10),
                opId = "m-1",
                clientAt = 10,
            )

            assertEquals(1, harness.host().syncNow())
            val cursorPath = harness.dataDir.resolve(CURSOR_FILE)
            assertEquals(1L, cursorSeq(cursorPath))
            assertEquals("h1", ownerOf(cursorPath))
            assertEquals(DEVICE, deviceOf(cursorPath))

            // A new process over the same files asks after the applied seq.
            harness.host().syncNow()
            assertEquals(listOf(0L, 1L), harness.server.pullAfters)
            assertEquals(1, harness.chats.allWithDeleted().single { it.id == "c-1" }.messages.size)
        }
    }

    @Test
    fun `a duplicate push is a no-op`() = runBlocking {
        Harness().use { harness ->
            val conversation = harness.chats.create()
            val message = harness.chats.append(conversation.id, "user", "hello")!!.messages.single()
            val host = harness.host()

            host.syncNow()
            host.syncNow()

            assertEquals(2, harness.server.pushBatches.size)
            assertEquals(1, harness.server.opCount(message.id))
            assertEquals(1, harness.chats.allWithDeleted().single { it.id == conversation.id }.messages.size)
        }
    }

    @Test
    fun `a pulled title is recorded and never echoed back`() = runBlocking {
        Harness().use { harness ->
            harness.server.seed(
                SyncKind.THREAD_UPSERT,
                "c-1",
                null,
                threadPayload("Peer", deletedAt = 0, clientAt = 10),
                opId = "peer-title",
                clientAt = 10,
            )
            val host = harness.host()

            host.syncNow()
            assertEquals("Peer", harness.chats.get("c-1")?.title)
            assertTrue(harness.server.pushBatches.isEmpty())

            host.syncNow()
            assertTrue(harness.server.pushBatches.isEmpty())
        }
    }

    @Test
    fun `a message does not push a stale title`() = runBlocking {
        Harness().use { harness ->
            harness.chats.mergeRemote("c-1", "Trip", 0, 1, ChatMessage("m-1", "user", "hi", 1))
            val host = harness.host()
            host.syncNow()
            assertEquals("Trip", harness.server.titleOf("c-1"))

            harness.chats.append("c-1", "assistant", "hello")
            host.syncNow()

            val last = harness.server.pushBatches.last()
            assertTrue(last.any { it.kind == SyncKind.TURN_APPEND })
            assertEquals(0, last.count { it.kind == SyncKind.THREAD_UPSERT })
            assertEquals("Trip", harness.server.titleOf("c-1"))
        }
    }

    @Test
    fun `a rename back to an earlier title still lands as a new op`() = runBlocking {
        Harness().use { harness ->
            harness.chats.mergeRemote("c-1", "A", 0, 1, ChatMessage("m-1", "user", "hi", 1))
            val host = harness.host()

            host.syncNow()
            harness.chats.rename("c-1", "B")
            host.syncNow()
            harness.chats.rename("c-1", "A")
            host.syncNow()

            val titles = harness.server.pushBatches.map { batch ->
                batch.single { it.kind == SyncKind.THREAD_UPSERT }
            }
            assertEquals(3, titles.size)
            assertNotEquals(titles[0].opId, titles[2].opId)
            assertEquals("A", harness.server.titleOf("c-1"))
        }
    }

    @Test
    fun `a tombstone is pushed with the deletion time`() = runBlocking {
        Harness().use { harness ->
            harness.chats.mergeRemote("c-1", "Trip", 0, 1, ChatMessage("m-1", "user", "hi", 1))
            val host = harness.host()
            host.syncNow()
            harness.chats.delete("c-1")

            host.syncNow()

            val tombstone = harness.server.pushBatches.last().single {
                it.kind == SyncKind.THREAD_UPSERT && it.opId.contains(":deleted:")
            }
            assertEquals("c-1", tombstone.threadId)
            assertNull(tombstone.turnId)
            assertEquals(0, harness.server.pushBatches.last().count {
                it.kind == SyncKind.THREAD_UPSERT && !it.opId.contains(":deleted:")
            })
            assertTrue(harness.chats.get("c-1")!!.deletedAt > 0)
        }
    }

    @Test
    fun `a pass reads one session snapshot so the key matches the token`() = runBlocking {
        Harness().use { harness ->
            val first = session(household = "h1", device = DEVICE, key = KEY)
            val second = session(household = "h2", device = "d-2", key = OTHER_KEY)
            var loads = 0
            val conversation = harness.chats.create()
            harness.chats.append(conversation.id, "user", "hello")

            // A re-pair lands between two reads of the session file: the pass
            // must not seal household A's ops under household B's key.
            val host = harness.host(
                sessionSource = {
                    loads += 1
                    if (loads == 1) first else second
                },
            )

            assertEquals(0, host.syncNow())

            assertEquals(1, loads)
            assertEquals(listOf("token-h1"), harness.server.pullTokens)
            assertTrue(harness.server.pushBatches.single().all { harness.server.opensWith(KEY, it) })
        }
    }

    @Test
    fun `a failed push still reports the ops the pull applied`() = runBlocking {
        Harness().use { harness ->
            harness.server.seed(
                SyncKind.TURN_APPEND,
                "c-1",
                "m-1",
                turnPayload("user", "hello", 10),
                opId = "m-1",
                clientAt = 10,
            )
            harness.server.pushFailure = IllegalStateException("offline")

            assertEquals(1, harness.host().syncNow())
            assertTrue(harness.logs.any { it.contains("sync push failed (IllegalStateException)") })
        }
    }

    @Test
    fun `a re-pair to another household starts from zero and forgets the titles`() = runBlocking {
        Harness().use { harness ->
            // State left by the previous household in this PC's data dir.
            Files.writeString(harness.dataDir.resolve(CURSOR_FILE), """{"seq":5}""")
            Files.writeString(harness.dataDir.resolve(TITLES_FILE), """{"c-1":"Trip"}""")
            harness.chats.mergeRemote("c-1", "Trip", 0, 1, ChatMessage("m-1", "user", "hi", 1))
            val second = session(household = "h-new", device = "d-new")

            harness.host(sessionSource = { second }).syncNow()

            assertEquals(listOf(0L), harness.server.pullAfters)
            assertTrue(
                harness.server.pushBatches.single().any {
                    it.kind == SyncKind.THREAD_UPSERT && it.threadId == "c-1"
                },
            )
            assertEquals("h-new", ownerOf(harness.dataDir.resolve(CURSOR_FILE)))
            assertEquals("d-new", deviceOf(harness.dataDir.resolve(CURSOR_FILE)))
        }
    }

    @Test
    fun `a merge that could not be saved holds the cursor and the title record`() = runBlocking {
        Harness().use { harness ->
            // A directory where the store file must be: every save() fails.
            val blocked = Files.createTempDirectory("hopa-sync-blocked")
            Files.createDirectories(blocked.resolve("conversations.json"))
            val chats = ChatStore(blocked.resolve("conversations.json"))
            harness.server.seed(
                SyncKind.THREAD_UPSERT,
                "c-1",
                null,
                threadPayload("Peer", deletedAt = 0, clientAt = 10),
                opId = "peer-title",
                clientAt = 10,
            )

            assertEquals(1, harness.host(chats = chats).syncNow())

            assertEquals(0L, cursorSeq(harness.dataDir.resolve(CURSOR_FILE)))
            assertFalse(Files.exists(harness.dataDir.resolve(TITLES_FILE)))
            assertTrue(harness.logs.any { it.startsWith("sync merge not saved (") })
        }
    }

    @Test
    fun `a failed pull logs its class and applies nothing`() = runBlocking {
        Harness().use { harness ->
            harness.server.pullFailure = IllegalArgumentException("bad tag")

            assertEquals(0, harness.host().syncNow())
            assertTrue(harness.logs.any { it.contains("sync pull failed (IllegalArgumentException)") })
        }
    }

    @Test
    fun `triggers during a slow pass add one follow-up pass and cancel nothing`() = runBlocking {
        Harness().use { harness ->
            val gate = CompletableDeferred<Unit>()
            harness.server.pullGate = gate
            val host = harness.host(scope = this)
            host.start()

            // The first pass is suspended inside its pull.
            harness.server.firstPullStarted.await()
            repeat(3) { host.onRemoteChanged() }
            gate.complete(Unit)

            awaitUntil(timeoutMs = 3_000) { harness.server.completedPulls == 2 }
            delay(500)
            assertEquals(2, harness.server.pulls)
            assertEquals(2, harness.server.completedPulls)
            assertEquals(0, harness.server.cancelledPulls)
            host.stop()
        }
    }

    private suspend fun awaitUntil(timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            delay(10)
        }
        throw AssertionError("condition not met within ${timeoutMs}ms")
    }

    private class Harness(signedIn: Boolean = true) : AutoCloseable {
        val dataDir: Path = Files.createTempDirectory("hopa-sync")
        val chats = ChatStore(dataDir.resolve("conversations.json"))
        val server = FakeSyncServer()
        val notified = mutableListOf<String>()
        val logs = mutableListOf<String>()
        private val sessions = BackendSessionStore(dataDir.resolve("backend-session.json"))
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        init {
            if (signedIn) {
                sessions.save(session())
            }
        }

        fun host(
            sessionSource: (() -> BackendSession?)? = null,
            chats: ChatStore = this.chats,
            scope: CoroutineScope = this.scope,
        ): BackendSyncHost = BackendSyncHost(
            sessions = sessionSource ?: sessions::load,
            chats = chats,
            cursorFile = dataDir.resolve(CURSOR_FILE),
            notify = { id -> notified += id },
            log = { line -> logs += line },
            http = server,
            scope = scope,
        )

        override fun close() = scope.cancel()
    }

    /** Plays the household op log; it seals and opens only for its own checks. */
    private class FakeSyncServer(
        private val device: String = DEVICE,
        private val key: ByteArray = KEY,
    ) : SyncHttp {
        private val log = mutableListOf<RemoteSyncOp>()
        private val seqByOpId = mutableMapOf<String, Long>()
        private val threadOps = mutableListOf<SealedOp>()
        val pullAfters = mutableListOf<Long>()
        val pullTokens = mutableListOf<String>()
        val pushBatches = mutableListOf<List<SealedOp>>()
        var pulls = 0
        var completedPulls = 0
        var cancelledPulls = 0
        var pullGate: CompletableDeferred<Unit>? = null
        var pushFailure: Exception? = null
        var pullFailure: Exception? = null
        val firstPullStarted = CompletableDeferred<Unit>()
        private var heldOnce = false

        private val head: Long get() = log.maxOfOrNull { it.seq } ?: 0L

        override suspend fun pull(token: String, baseUrl: String, after: Long, limit: Int): PullAnswer {
            pullFailure?.let { throw it }
            pulls += 1
            pullAfters += after
            pullTokens += token
            firstPullStarted.complete(Unit)
            val gate = pullGate
            if (gate != null && !heldOnce) {
                heldOnce = true
                try {
                    gate.await()
                } catch (cancelled: CancellationException) {
                    cancelledPulls += 1
                    throw cancelled
                }
            }
            val page = log.filter { it.seq > after }.sortedBy { it.seq }.take(limit)
            completedPulls += 1
            return PullAnswer(
                ops = page,
                hasMore = page.isNotEmpty() && log.any { it.seq > page.last().seq },
                head = head,
            )
        }

        override suspend fun push(token: String, baseUrl: String, ops: List<SealedOp>): PushAnswer {
            pushFailure?.let { throw it }
            pushBatches += ops
            return PushAnswer(head = head, accepted = ops.map(::accept))
        }

        fun seed(
            kind: SyncKind,
            threadId: String,
            turnId: String?,
            payload: JsonObject,
            opId: String,
            clientAt: Long,
            fromDevice: String = "peer",
        ) {
            val sealed = SyncCodec(key).seal(SyncDraft(opId, kind, threadId, turnId, payload, clientAt))
            val seq = head + 1
            seqByOpId[opId] = seq
            log += RemoteSyncOp(
                seq = seq,
                opId = opId,
                kind = kind,
                threadId = threadId,
                turnId = turnId,
                fromDevice = fromDevice,
                memberId = "member-1",
                clientAt = clientAt,
                at = "2026-11-30T00:00:00Z",
                ciphertext = Base64.getDecoder().decode(sealed.ct),
            )
        }

        fun opCount(opId: String): Int = log.count { it.opId == opId }

        /** The newest accepted title for [threadId], opened from the sealed op. */
        fun titleOf(threadId: String): String? = threadOps
            .lastOrNull { it.threadId == threadId && it.turnId == null }
            ?.let { op ->
                open(op)["title"]?.jsonPrimitive?.contentOrNull
            }

        private fun accept(op: SealedOp): PushAck {
            seqByOpId[op.opId]?.let { known -> return PushAck(op.opId, known, duplicate = true) }
            val seq = head + 1
            seqByOpId[op.opId] = seq
            log += RemoteSyncOp(
                seq = seq,
                opId = op.opId,
                kind = op.kind,
                threadId = op.threadId,
                turnId = op.turnId,
                fromDevice = device,
                memberId = "member-1",
                clientAt = op.clientAt,
                at = "2026-11-30T00:00:00Z",
                ciphertext = Base64.getDecoder().decode(op.ct),
            )
            if (op.kind == SyncKind.THREAD_UPSERT) {
                threadOps += op
            }
            return PushAck(op.opId, seq, duplicate = false)
        }

        private fun open(op: SealedOp): JsonObject = SyncCodec(key).open(remote(op))

        /** True when [op] was sealed under [key], i.e. the pass used this household. */
        fun opensWith(key: ByteArray, op: SealedOp): Boolean = runCatching {
            SyncCodec(key).open(remote(op))
        }.isSuccess

        private fun remote(op: SealedOp): RemoteSyncOp = RemoteSyncOp(
            seq = 0,
            opId = op.opId,
            kind = op.kind,
            threadId = op.threadId,
            turnId = op.turnId,
            fromDevice = device,
            memberId = "member-1",
            clientAt = op.clientAt,
            at = "",
            ciphertext = Base64.getDecoder().decode(op.ct),
        )
    }

    private companion object {
        const val DEVICE = "d-1"
        const val CURSOR_FILE = "sync-cursor.json"
        const val TITLES_FILE = "synced-titles.json"
        val KEY = ByteArray(32) { index -> index.toByte() }
        val OTHER_KEY = ByteArray(32) { index -> (index + 1).toByte() }

        /** The seq in a cursor file, or 0 when the pass never wrote one. */
        fun cursorSeq(file: Path): Long {
            if (!Files.exists(file)) return 0L
            return Json.parseToJsonElement(Files.readString(file)).jsonObject["seq"]
                ?.jsonPrimitive
                ?.longOrNull
                ?: 0L
        }

        fun ownerOf(file: Path): String? = cursorField(file, "householdId")

        fun deviceOf(file: Path): String? = cursorField(file, "deviceId")

        private fun cursorField(file: Path, key: String): String? {
            if (!Files.exists(file)) return null
            return Json.parseToJsonElement(Files.readString(file)).jsonObject[key]
                ?.jsonPrimitive
                ?.contentOrNull
        }

        fun session(
            household: String = "h1",
            device: String = DEVICE,
            key: ByteArray = KEY,
        ): BackendSession = BackendSession(
            deviceId = device,
            householdId = household,
            accessToken = "token-$household",
            refreshToken = "refresh-$household",
            expiresAt = "2026-11-30T00:15:00Z",
            gatewayUrl = "wss://hopa.test/v1/gateway",
            contentKeyBase64 = Base64.getEncoder().encodeToString(key),
            privateKeyBase64 = "cA==",
        )

        fun turnPayload(role: String, text: String, at: Long): JsonObject = buildJsonObject {
            put("role", role)
            put("text", text)
            put("at", at)
        }

        fun threadPayload(title: String?, deletedAt: Long, clientAt: Long): JsonObject = buildJsonObject {
            if (title != null) put("title", title)
            put("deletedAt", deletedAt)
            put("clientAt", clientAt)
        }
    }
}
