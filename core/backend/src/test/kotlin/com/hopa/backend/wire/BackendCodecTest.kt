package com.hopa.backend.wire

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class BackendCodecTest {
    @Test
    fun `round trip keeps the fields and drops nothing`() {
        val frame = BackendEnvelope(
            id = "i1",
            type = "task.ack",
            ts = 5,
            trace = "t1",
            to = "d2",
            task = "k1",
            body = buildJsonObject { put("state", "delivered") },
        )
        val decoded = BackendCodec.decodeOrNull(BackendCodec.encode(frame))!!
        assertEquals(frame, decoded)
    }

    @Test
    fun `a group id survives the round trip and is absent from the wire by default`() {
        val groupId = "11111111-1111-4111-8111-111111111111"
        val named = BackendEnvelope(
            id = "i1",
            type = "board.op",
            ts = 5,
            groupId = groupId,
            body = buildJsonObject { put("scope", "shared") },
        )
        val decoded = BackendCodec.decodeOrNull(BackendCodec.encode(named))!!
        assertEquals(groupId, decoded.groupId)
        assertEquals(named, decoded)

        val plain = BackendEnvelope(id = "i2", type = "ping", ts = 6)
        assertFalse(BackendCodec.encode(plain).contains("groupId"))
        assertNull(BackendCodec.decodeOrNull(BackendCodec.encode(plain))!!.groupId)
    }

    @Test
    fun `unknown extra fields are ignored`() {
        val decoded = BackendCodec.decodeOrNull("""{"v":1,"id":"i1","type":"presence","ts":1,"extra":true}""")!!
        assertEquals("presence", decoded.type)
    }

    @Test
    fun `a frame with no type or id is refused`() {
        assertNull(BackendCodec.decodeOrNull("""{"v":1,"id":"i1","ts":1}"""))
        assertNull(BackendCodec.decodeOrNull("not json"))
        assertNull(BackendCodec.decodeOrNull(""))
    }

    @Test
    fun `a frame whose major version is not one is refused`() {
        assertNull(BackendCodec.decodeOrNull("""{"v":2,"id":"i1","type":"presence","ts":1}"""))
        assertEquals(1, BackendCodec.decodeOrNull("""{"v":1,"id":"i1","type":"presence","ts":1}""")!!.v)
    }

    @Test
    fun `hello carries the push token only when there is one`() {
        val withToken = BackendCodec.hello("Xiaomi 15T Pro", "0.1.0", "tok")
        assertEquals("tok", withToken.body["pushToken"]!!.jsonPrimitive.content)
        assertNull(BackendCodec.hello("Xiaomi 15T Pro", "0.1.0", null).body["pushToken"])
    }
}
