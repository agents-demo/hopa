package com.hopa.backend.sync.client

import com.hopa.backend.crypto.PayloadCipher
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.Base64
import javax.crypto.AEADBadTagException

class SyncCodecTest {
    private val key = ByteArray(32) { (it + 1).toByte() }

    private fun remote(op: SealedOp): RemoteSyncOp = RemoteSyncOp(
        seq = 1,
        opId = op.opId,
        kind = op.kind,
        threadId = op.threadId,
        turnId = op.turnId,
        fromDevice = "d-1",
        memberId = "m-1",
        clientAt = op.clientAt,
        at = "2026-11-29T00:00:00Z",
        ciphertext = Base64.getDecoder().decode(op.ct),
    )

    @Test
    fun `seal then open round trips both kinds`() {
        val codec = SyncCodec(key)
        val threadPayload = buildJsonObject {
            put("title", "Groceries")
            put("deletedAt", 0)
            put("clientAt", 1733000000000)
        }
        val thread = SyncDraft("op-thread", SyncKind.THREAD_UPSERT, "c-1", null, threadPayload, 1733000000000)
        val sealedThread = codec.seal(thread)
        assertEquals("op-thread", sealedThread.opId)
        assertEquals(SyncKind.THREAD_UPSERT, sealedThread.kind)
        assertEquals("c-1", sealedThread.threadId)
        assertEquals(null, sealedThread.turnId)
        assertEquals(1733000000000, sealedThread.clientAt)
        assertFalse(sealedThread.ct.isBlank())
        assertEquals(threadPayload, codec.open(remote(sealedThread)))

        val turnPayload = buildJsonObject {
            put("role", "assistant")
            put("text", "the bins are out")
            put("at", 1733000001000)
        }
        val turn = SyncDraft("m-1", SyncKind.TURN_APPEND, "c-1", "m-1", turnPayload, 1733000001000)
        val sealedTurn = codec.seal(turn)
        assertEquals(SyncKind.TURN_APPEND, sealedTurn.kind)
        assertEquals("m-1", sealedTurn.turnId)
        assertEquals(turnPayload, codec.open(remote(sealedTurn)))
    }

    @Test
    fun `another key cannot open the payload`() {
        val sealed = SyncCodec(key).seal(
            SyncDraft("m-1", SyncKind.TURN_APPEND, "c-1", "m-1", buildJsonObject { put("text", "hi") }, 1),
        )
        val other = SyncCodec(ByteArray(32) { (it + 99).toByte() })
        assertThrows(AEADBadTagException::class.java) { other.open(remote(sealed)) }
    }

    @Test
    fun `a ciphertext over the cap is refused without echoing the payload`() {
        val codec = SyncCodec(key)
        val payload = buildJsonObject {
            put("role", "user")
            put("text", "secret-token " + "x".repeat(70_000))
            put("at", 1)
        }
        val draft = SyncDraft("m-1", SyncKind.TURN_APPEND, "c-1", "m-1", payload, 1)
        val failure = assertThrows(IllegalArgumentException::class.java) { codec.seal(draft) }
        assertFalse(failure.message.orEmpty().contains("secret-token"))
    }

    @Test
    fun `a decrypted payload that is not json does not echo its content`() {
        val codec = SyncCodec(key)
        val secret = "secret-plaintext"
        val op = RemoteSyncOp(
            seq = 1,
            opId = "o-1",
            kind = SyncKind.TURN_APPEND,
            threadId = "c-1",
            turnId = "m-1",
            fromDevice = "d-1",
            memberId = "m-1",
            clientAt = 1,
            at = "2026-11-29T00:00:00Z",
            ciphertext = PayloadCipher.seal(key, secret.toByteArray()),
        )
        val failure = assertThrows(IllegalArgumentException::class.java) { codec.open(op) }
        assertFalse(failure.message.orEmpty().contains(secret))
    }

    @Test
    fun `blank ids and mismatched turn ids are refused`() {
        val codec = SyncCodec(key)
        val turnPayload = buildJsonObject { put("text", "hi") }
        fun draft(opId: String = "m-1", threadId: String = "c-1", turnId: String? = "m-1") =
            SyncDraft(opId, SyncKind.TURN_APPEND, threadId, turnId, turnPayload, 1)

        assertThrows(IllegalArgumentException::class.java) { codec.seal(draft(opId = " ")) }
        assertThrows(IllegalArgumentException::class.java) { codec.seal(draft(threadId = "")) }
        assertThrows(IllegalArgumentException::class.java) { codec.seal(draft(turnId = null)) }
        assertThrows(IllegalArgumentException::class.java) { codec.seal(draft(turnId = " ")) }
        val upsert = SyncDraft("t-1", SyncKind.THREAD_UPSERT, "c-1", "m-1", turnPayload, 1)
        assertThrows(IllegalArgumentException::class.java) { codec.seal(upsert) }
    }
}
