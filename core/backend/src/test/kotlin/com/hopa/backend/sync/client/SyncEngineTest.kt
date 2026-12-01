package com.hopa.backend.sync.client

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64
import javax.crypto.AEADBadTagException

class SyncEngineTest {
    private val key = ByteArray(32) { (it + 1).toByte() }

    private val http = FakeSyncHttp()

    private fun engine(target: SyncTarget = MemoryTarget(), cursor: SyncCursor = MemoryCursor()): SyncEngine =
        SyncEngine(
            http = http,
            codec = SyncCodec(key),
            target = target,
            cursor = cursor,
            token = { "tok" },
            baseUrl = { "http://sync.test" },
        )

    /** A pull where this device's own ops are the ones to step over. */
    private fun ignoringOwn(target: SyncTarget, cursor: SyncCursor): SyncEngine {
        return SyncEngine(
            http = http,
            codec = SyncCodec(key),
            target = target,
            cursor = cursor,
            token = { "tok" },
            baseUrl = { "http://sync.test" },
            ignore = { it.fromDevice == "dev-tok" },
        )
    }

    private suspend fun seed(vararg drafts: SyncDraft) {
        http.push("tok", "http://sync.test", drafts.map { SyncCodec(key).seal(it) })
    }

    private fun turn(
        opId: String,
        threadId: String = "c-1",
        turnId: String = opId,
        text: String = "text-$opId",
        at: Long = 1,
    ): SyncDraft = SyncDraft(
        opId = opId,
        kind = SyncKind.TURN_APPEND,
        threadId = threadId,
        turnId = turnId,
        payload = buildJsonObject {
            put("role", "user")
            put("text", text)
            put("at", at)
        },
        clientAt = at,
    )

    private fun title(
        opId: String,
        threadId: String = "c-1",
        value: String,
        at: Long,
        deletedAt: Long = 0,
    ): SyncDraft = SyncDraft(
        opId = opId,
        kind = SyncKind.THREAD_UPSERT,
        threadId = threadId,
        turnId = null,
        payload = buildJsonObject {
            put("title", value)
            put("deletedAt", deletedAt)
            put("clientAt", at)
        },
        clientAt = at,
    )

    @Test
    fun `an ignored op advances the cursor and is counted apart from skips`() = runBlocking {
        seed(turn("m-1"))
        val target = MemoryTarget()
        val cursor = MemoryCursor()

        val report = ignoringOwn(target = target, cursor = cursor).pull()

        assertEquals(0, report.applied)
        assertEquals(emptyList<Long>(), report.skipped)
        assertEquals(1, report.ignored)
        assertEquals(1L, cursor.read())
        assertEquals(0, target.turnCount())
    }

    @Test
    fun `an ignored op is never opened`() = runBlocking {
        // A tag the codec would reject: an ignored op must step over it, not
        // try to decrypt it.
        http.seedRaw(
            wireKind = "turn.append",
            threadId = "c-1",
            turnId = "m-own",
            ct = Base64.getEncoder().encodeToString(ByteArray(32) { 7 }),
            fromDevice = "dev-tok",
        )
        val target = MemoryTarget()
        val cursor = MemoryCursor()

        val report = ignoringOwn(target = target, cursor = cursor).pull()

        assertEquals(1, report.ignored)
        assertEquals(emptyList<Long>(), report.skipped)
        assertEquals(1L, cursor.read())
        assertEquals(0, target.turnCount())
    }

    @Test
    fun `a clean sync reports no skips and no ignores`() = runBlocking {
        seed(turn("m-1"))

        val report = engine().pull()

        assertEquals(1, report.applied)
        assertEquals(emptyList<Long>(), report.skipped)
        assertEquals(0, report.ignored)
    }

    @Test
    fun `a turn applies once on the other device`() = runBlocking {
        val aTarget = MemoryTarget()
        val aCursor = MemoryCursor()
        val a = engine(target = aTarget, cursor = aCursor)
        val bTarget = MemoryTarget()
        val bCursor = MemoryCursor()
        val b = engine(target = bTarget, cursor = bCursor)

        a.push(listOf(turn("m-1", text = "hello", at = 100)))
        aTarget.appendTurn("c-1", "m-1", "user", "hello", 100)
        assertEquals(1, b.pull().applied)
        assertEquals(listOf("hello"), bTarget.orderedTurns().map { it.text })
        assertEquals(1L, bCursor.read())

        b.push(listOf(turn("m-2", text = "back", at = 200)))
        assertEquals(1, a.pull().applied)
        assertEquals(listOf("hello", "back"), aTarget.orderedTurns().map { it.text })
        assertEquals(2L, aCursor.read())
    }

    @Test
    fun `a duplicate push is acknowledged with the stored seq and applies once`() = runBlocking {
        val target = MemoryTarget()
        val pusher = engine()
        val draft = turn("m-1")

        val first = pusher.push(listOf(draft)).accepted.single()
        val second = pusher.push(listOf(draft)).accepted.single()
        assertFalse(first.duplicate)
        assertTrue(second.duplicate)
        assertEquals(first.seq, second.seq)

        assertEquals(1, engine(target = target).pull().applied)
        assertEquals(1, target.turnCount())
    }

    @Test
    fun `the later title in seq order wins`() = runBlocking {
        val target = MemoryTarget()
        engine().push(listOf(title("t-1", value = "first", at = 10)))
        engine().push(listOf(title("t-2", value = "second", at = 11)))

        engine(target = target).pull()

        assertEquals("second", target.titleOf("c-1"))
        assertEquals(listOf("first", "second"), target.appliedTitles())
    }

    @Test
    fun `a tombstone hides the thread and a later title does not resurrect it`() = runBlocking {
        val target = MemoryTarget()
        engine().push(listOf(title("t-1", value = "before", at = 10)))
        engine().push(listOf(title("t-2", value = "", at = 20, deletedAt = 123)))
        engine().push(listOf(title("t-3", value = "after", at = 30)))

        assertEquals(3, engine(target = target).pull().applied)

        assertTrue(target.isDeleted("c-1"))
        assertNull(target.titleOf("c-1"))
        assertEquals(listOf(0L, 123L, 0L), target.appliedDeletions())
    }

    @Test
    fun `pull follows pages and leaves the cursor at the head`() = runBlocking {
        seed(turn("m-1"), turn("m-2"), turn("m-3"), turn("m-4"), turn("m-5"))
        val target = MemoryTarget()
        val cursor = MemoryCursor()

        assertEquals(5, engine(target = target, cursor = cursor).pull(limit = 2).applied)

        assertEquals(listOf(0L to 2, 2L to 2, 4L to 2), http.pulls)
        assertEquals(5L, cursor.read())
        assertEquals(5, target.turnCount())
    }

    @Test
    fun `a reconnect pulls only what came after the cursor`() = runBlocking {
        seed(turn("m-1"), turn("m-2"), turn("m-3"))
        val cursor = MemoryCursor(3)
        seed(turn("m-4"), turn("m-5"), turn("m-6"))
        val target = MemoryTarget()

        assertEquals(3, engine(target = target, cursor = cursor).pull().applied)

        assertEquals(listOf("m-4", "m-5", "m-6"), target.orderedTurns().map { it.turnId })
        assertEquals(6L, cursor.read())
    }

    @Test
    fun `interleaved turns keep chronological order by at`() = runBlocking {
        engine().push(listOf(turn("m-2", text = "later", at = 200)))
        engine().push(listOf(turn("m-1", text = "earlier", at = 100)))
        val target = MemoryTarget()

        engine(target = target).pull()

        assertEquals(listOf("m-1", "m-2"), target.orderedTurns().map { it.turnId })
    }

    @Test
    fun `a bad tag throws and leaves the cursor at the last good seq`() {
        val cursor = MemoryCursor()
        assertThrows(AEADBadTagException::class.java) {
            runBlocking {
                seed(turn("m-1"))
                http.seedRaw(
                    wireKind = "turn.append",
                    threadId = "c-1",
                    turnId = "m-2",
                    ct = Base64.getEncoder().encodeToString(ByteArray(32) { 7 }),
                )
                engine(cursor = cursor).pull()
            }
        }
        assertEquals(1L, cursor.read())
    }

    @Test
    fun `a payload with a wrong field type is skipped instead of wedging the pull`() = runBlocking {
        val malformed = SyncCodec(key).seal(
            turn("m-1").copy(
                payload = buildJsonObject {
                    put("role", buildJsonObject { put("unexpected", "object") })
                    put("text", "hello")
                    put("at", 1)
                },
            ),
        )
        http.push("tok", "http://sync.test", listOf(malformed))
        val target = MemoryTarget()
        val cursor = MemoryCursor()

        val report = engine(target = target, cursor = cursor).pull()

        assertEquals(0, report.applied)
        assertEquals(listOf(1L), report.skipped)
        assertEquals(0, report.ignored)
        assertEquals(0, target.turnCount())
        assertEquals(1L, cursor.read())
    }

    @Test
    fun `wrong values are recorded as skips and the cursor advances`() = runBlocking {
        val codec = SyncCodec(key)
        val blank = codec.seal(turn("m-blank")).ct
        val badRole = codec.seal(
            turn("m-role").copy(
                payload = buildJsonObject {
                    put("role", "system")
                    put("text", "hello")
                    put("at", 1)
                },
            ),
        ).ct
        val blankText = codec.seal(
            turn("m-text").copy(
                payload = buildJsonObject {
                    put("role", "user")
                    put("text", " ")
                    put("at", 1)
                },
            ),
        ).ct
        http.seedRaw("turn.append", "c-1", turnId = " ", ct = blank)
        http.seedRaw("turn.append", "c-1", turnId = "m-role", ct = badRole)
        http.seedRaw("turn.append", "c-1", turnId = "m-text", ct = blankText)
        val target = MemoryTarget()
        val cursor = MemoryCursor()

        val report = engine(target = target, cursor = cursor).pull()

        assertEquals(0, report.applied)
        assertEquals(listOf(1L, 2L, 3L), report.skipped)
        assertEquals(0, target.turnCount())
        assertEquals(3L, cursor.read())
    }

    @Test
    fun `a thread payload with a wrong deletedAt type is recorded as skipped`() = runBlocking {
        val malformed = SyncCodec(key).seal(
            title("t-1", value = "keep", at = 5).copy(
                payload = buildJsonObject {
                    put("title", "keep")
                    put("deletedAt", buildJsonObject { put("unexpected", "object") })
                    put("clientAt", 5)
                },
            ),
        )
        http.push("tok", "http://sync.test", listOf(malformed))
        val target = MemoryTarget()
        val cursor = MemoryCursor()

        val report = engine(target = target, cursor = cursor).pull()

        assertEquals(0, report.applied)
        assertEquals(listOf(1L), report.skipped)
        assertTrue(target.appliedTitles().isEmpty())
        assertEquals(1L, cursor.read())
    }

    @Test
    fun `a bad tag on an already held turn still throws and holds the cursor`() {
        val target = MemoryTarget()
        val cursor = MemoryCursor()
        assertThrows(AEADBadTagException::class.java) {
            runBlocking {
                seed(turn("m-1"))
                engine(target = target, cursor = cursor).pull()
                http.seedRaw(
                    wireKind = "turn.append",
                    threadId = "c-1",
                    turnId = "m-1",
                    ct = Base64.getEncoder().encodeToString(ByteArray(32) { 7 }),
                )
                engine(target = target, cursor = cursor).pull()
            }
        }
        assertEquals(1L, cursor.read())
    }

    @Test
    fun `an unknown kind is skipped and the cursor moves past it`() = runBlocking {
        http.seedRaw(
            wireKind = "thread.rename",
            threadId = "c-1",
            turnId = null,
            ct = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)),
        )
        seed(turn("m-1"))
        val target = MemoryTarget()
        val cursor = MemoryCursor()

        val report = engine(target = target, cursor = cursor).pull()

        assertEquals(1, report.applied)
        assertEquals(listOf(1L), report.skipped)
        assertEquals(1, target.turnCount())
        assertEquals(2L, cursor.read())
    }

    @Test
    fun `a large push is sent in batches of at most a hundred`() = runBlocking {
        val cursor = MemoryCursor(7)
        val drafts = (1..150).map { turn("m-$it") }

        val answer = engine(cursor = cursor).push(drafts)

        assertEquals(listOf(100, 50), http.pushBatches.map { it.size })
        assertEquals(150, answer.accepted.size)
        assertEquals(150L, answer.head)
        assertEquals(7L, cursor.read())
    }

    @Test
    fun `near cap ops are split so no push body exceeds the server cap`() = runBlocking {
        val text = "x".repeat(65_476)
        val drafts = (1..3).map { turn("m-$it", text = text, at = it.toLong()) }

        val answer = engine().push(drafts)

        assertEquals(3, answer.accepted.size)
        assertTrue(http.pushBatches.size >= 2, "one body would exceed the server cap")
        assertEquals(3, http.pushBatches.sumOf { it.size })
        http.pushBatches.forEach { assertTrue(bodyBytes(it) < MAX_BODY_BYTES) }
    }

    @Test
    fun `a large op mixed with small ones still makes progress`() = runBlocking {
        val large = turn("m-large", text = "x".repeat(65_476), at = 9)
        val small = (1..120).map { turn("m-$it", text = "y".repeat(1_800), at = it.toLong()) }

        val answer = engine().push(listOf(large) + small)

        assertEquals(121, answer.accepted.size)
        assertEquals(121L, answer.head)
        assertEquals(121, http.pushBatches.sumOf { it.size })
        assertEquals(1, http.pushBatches.sumOf { batch -> batch.count { it.opId == "m-large" } })
        http.pushBatches.forEach { assertTrue(bodyBytes(it) < MAX_BODY_BYTES) }
    }

    @Test
    fun `an empty push makes no request`() = runBlocking {
        val cursor = MemoryCursor(4)

        assertEquals(PushAnswer(4, emptyList()), engine(cursor = cursor).push(emptyList()))
        assertTrue(http.pushBatches.isEmpty())
    }

    /** The same JSON shape and encoding OkHttpSyncHttp puts on the wire. */
    private fun bodyBytes(ops: List<SealedOp>): Int = buildJsonObject {
        put(
            "ops",
            JsonArray(
                ops.map { op ->
                    buildJsonObject {
                        put("opId", op.opId)
                        put("kind", op.kind.wire)
                        put("threadId", op.threadId)
                        op.turnId?.let { put("turnId", it) }
                        put("ct", op.ct)
                        put("clientAt", op.clientAt)
                    }
                },
            ),
        )
    }.toString().toByteArray(Charsets.UTF_8).size

    private companion object {
        const val MAX_BODY_BYTES = 256 * 1024
    }

    private class MemoryCursor(private var seq: Long = 0) : SyncCursor {
        override fun read(): Long = seq

        override fun write(seq: Long) {
            this.seq = seq
        }
    }

    private class MemoryTarget : SyncTarget {
        data class Turn(val threadId: String, val turnId: String, val role: String, val text: String, val at: Long)

        private val turns = mutableListOf<Turn>()
        private val titles = mutableMapOf<String, String?>()
        private val deleted = mutableSetOf<String>()
        private val applications = mutableListOf<Triple<String, String?, Long>>()

        override suspend fun hasTurn(threadId: String, turnId: String): Boolean =
            turns.any { it.threadId == threadId && it.turnId == turnId }

        override suspend fun appendTurn(threadId: String, turnId: String, role: String, text: String, at: Long) {
            turns += Turn(threadId, turnId, role, text, at)
        }

        override suspend fun applyThread(threadId: String, title: String?, deletedAt: Long, clientAt: Long) {
            applications += Triple(threadId, title, deletedAt)
            if (deletedAt > 0) {
                deleted += threadId
                titles.remove(threadId)
            } else if (threadId !in deleted) {
                titles[threadId] = title
            }
        }

        fun orderedTurns(): List<Turn> = turns.sortedWith(compareBy({ it.at }, { it.turnId }))

        fun titleOf(threadId: String): String? = titles[threadId]

        fun isDeleted(threadId: String): Boolean = threadId in deleted

        fun turnCount(): Int = turns.size

        fun appliedTitles(): List<String?> = applications.map { it.second }

        fun appliedDeletions(): List<Long> = applications.map { it.third }
    }

    private class FakeSyncHttp : SyncHttp {
        private data class Stored(
            val seq: Long,
            val opId: String,
            val wireKind: String,
            val threadId: String,
            val turnId: String?,
            val ct: String,
            val clientAt: Long,
            val fromDevice: String,
        )

        private val stored = mutableListOf<Stored>()
        private var nextSeq = 0L

        val pushBatches = mutableListOf<List<SealedOp>>()
        val pulls = mutableListOf<Pair<Long, Int>>()

        override suspend fun push(token: String, baseUrl: String, ops: List<SealedOp>): PushAnswer {
            pushBatches += ops
            val acks = ops.map { op ->
                val existing = stored.firstOrNull { it.opId == op.opId }
                if (existing != null) {
                    PushAck(op.opId, existing.seq, true)
                } else {
                    val seq = ++nextSeq
                    stored += Stored(
                        seq = seq,
                        opId = op.opId,
                        wireKind = op.kind.wire,
                        threadId = op.threadId,
                        turnId = op.turnId,
                        ct = op.ct,
                        clientAt = op.clientAt,
                        fromDevice = "dev-$token",
                    )
                    PushAck(op.opId, seq, false)
                }
            }
            return PushAnswer(nextSeq, acks)
        }

        override suspend fun pull(token: String, baseUrl: String, after: Long, limit: Int): PullAnswer {
            pulls += after to limit
            val rest = stored.filter { it.seq > after }.sortedBy { it.seq }
            val page = rest.take(limit)
            return PullAnswer(page.map(::remote), rest.size > limit, nextSeq)
        }

        fun seedRaw(wireKind: String, threadId: String, turnId: String?, ct: String, fromDevice: String = "dev-other") {
            val seq = ++nextSeq
            stored += Stored(seq, "raw-$seq", wireKind, threadId, turnId, ct, 1, fromDevice)
        }

        private fun remote(op: Stored): RemoteSyncOp = RemoteSyncOp(
            seq = op.seq,
            opId = op.opId,
            kind = SyncKind.fromWire(op.wireKind),
            threadId = op.threadId,
            turnId = op.turnId,
            fromDevice = op.fromDevice,
            memberId = "m-1",
            clientAt = op.clientAt,
            at = "2026-11-29T00:00:00Z",
            ciphertext = Base64.getDecoder().decode(op.ct),
        )
    }
}
