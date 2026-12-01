package com.hopa.backend.link

import com.hopa.backend.crypto.PayloadCipher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

/**
 * The one place a client seals a `task.create`. The body is the R29 shape
 * (`{"sealed": base64url}`) so the PC's gateway opens exactly what the phone
 * wrote, and the plaintext `goal` path stays valid for a server-authored task.
 */
class TaskDraftTest {
    private val key = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun `a sealed body round-trips the goal`() {
        val body = TaskDraft.sealedBody(key, "open the settings app")

        val sealed = body["sealed"]!!.jsonPrimitive.content
        assertFalse(sealed.contains('='), "base64url must not be padded")
        assertFalse(sealed.contains('+') || sealed.contains('/'), "base64url must be url-safe")
        val plaintext = PayloadCipher.open(key, Base64.getUrlDecoder().decode(sealed))
        val opened = Json.parseToJsonElement(String(plaintext, Charsets.UTF_8)).jsonObject
        assertEquals("open the settings app", opened["goal"]!!.jsonPrimitive.content)
        assertEquals("open the settings app", TaskDraft.goalOf(key, body))
    }

    @Test
    fun `a sealed body round-trips the four file fields`() {
        val file = FileFields(
            fileId = "f-1",
            name = "photo.png",
            size = 12_345,
            sha256 = "a".repeat(64),
        )
        val body = TaskDraft.sealedBody(key, "send this file", file)

        val sealed = body["sealed"]!!.jsonPrimitive.content
        val plaintext = PayloadCipher.open(key, Base64.getUrlDecoder().decode(sealed))
        val opened = Json.parseToJsonElement(String(plaintext, Charsets.UTF_8)).jsonObject
        assertEquals("send this file", opened["goal"]!!.jsonPrimitive.content)
        assertEquals("f-1", opened["fileId"]!!.jsonPrimitive.content)
        assertEquals("photo.png", opened["name"]!!.jsonPrimitive.content)
        assertEquals(12_345L, opened["size"]!!.jsonPrimitive.long)
        assertEquals("a".repeat(64), opened["sha256"]!!.jsonPrimitive.content)
    }

    @Test
    fun `fileOf reads the four fields and is null for a goal-only body`() {
        val file = FileFields(
            fileId = "f-9",
            name = "report.txt",
            size = 7,
            sha256 = "b".repeat(64),
        )
        val withFile = TaskDraft.sealedBody(key, "send this file", file)
        assertEquals(file, TaskDraft.fileOf(key, withFile))

        val goalOnly = TaskDraft.sealedBody(key, "open settings")
        assertNull(TaskDraft.fileOf(key, goalOnly))
    }

    @Test
    fun `a draft without a file produces exactly today's body`() {
        val body = TaskDraft.sealedBody(key, "open settings")

        val sealed = body["sealed"]!!.jsonPrimitive.content
        val plaintext = PayloadCipher.open(key, Base64.getUrlDecoder().decode(sealed))
        val opened = Json.parseToJsonElement(String(plaintext, Charsets.UTF_8)).jsonObject
        assertEquals(setOf("goal"), opened.keys)
        assertEquals("open settings", opened["goal"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a plaintext goal is still read`() {
        val body = buildJsonObject { put("goal", "open settings") }

        assertEquals("open settings", TaskDraft.goalOf(key, body))
    }

    @Test
    fun `a sealed body under another key is null and never falls back to plaintext`() {
        val other = ByteArray(32) { (it + 40).toByte() }
        val body = JsonObject(
            TaskDraft.sealedBody(other, "open settings") +
                ("goal" to JsonPrimitive("leaked")),
        )

        assertNull(TaskDraft.goalOf(key, body))
    }

    @Test
    fun `a tampered sealed body is null, not an exception`() {
        val body = TaskDraft.sealedBody(key, "open settings")
        val bytes = Base64.getUrlDecoder().decode(body["sealed"]!!.jsonPrimitive.content)
        bytes[12] = (bytes[12].toInt() xor 0x01).toByte()
        val tampered = buildJsonObject {
            put("sealed", Base64.getUrlEncoder().withoutPadding().encodeToString(bytes))
        }

        assertNull(TaskDraft.goalOf(key, tampered))
    }

    @Test
    fun `a blank goal is refused`() {
        assertThrows(IllegalArgumentException::class.java) { TaskDraft.sealedBody(key, "   ") }
    }

    @Test
    fun `an over-long goal is refused`() {
        assertThrows(IllegalArgumentException::class.java) { TaskDraft.sealedBody(key, "a".repeat(2_001)) }
    }

    @Test
    fun `a create frame is addressed, versioned and traced`() {
        val frame = TaskDraft.create(key, toDeviceId = "pc-1", fromDeviceId = "phone-1", goal = "open settings")

        assertEquals(1, frame.v)
        assertEquals("task.create", frame.type)
        assertEquals("pc-1", frame.to)
        assertEquals("phone-1", frame.from)
        assertTrue(frame.id.isNotBlank())
        assertTrue(TRACEPARENT.matches(frame.trace.orEmpty()), "a fresh traceparent: ${frame.trace}")
        assertEquals("open settings", TaskDraft.goalOf(key, frame.body))
    }

    @Test
    fun `two creates do not share an id or a trace`() {
        val first = TaskDraft.create(key, "pc-1", "phone-1", "one")
        val second = TaskDraft.create(key, "pc-1", "phone-1", "two")

        assertFalse(first.id == second.id)
        assertFalse(first.trace == second.trace)
    }

    private companion object {
        val TRACEPARENT = Regex("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$")
    }
}
