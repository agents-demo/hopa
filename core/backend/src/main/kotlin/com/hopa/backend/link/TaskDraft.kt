package com.hopa.backend.link

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.wire.BackendEnvelope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/**
 * The file a `task.create` hands off. Every field rides inside the sealed body
 * next to the goal, so the server stores and relays only ciphertext.
 */
data class FileFields(
    val fileId: String,
    val name: String,
    val size: Long,
    /** Lowercase hex of the file's plaintext sha256. */
    val sha256: String,
)

/**
 * The one place a client builds a `task.create`.
 *
 * The body is the R29 convention the apps already read: a real task travels as
 * `{"sealed": base64url(IV || ciphertext || tag)}` under the household content
 * key, so the server stores and relays ciphertext it cannot open. [goalOf]
 * still accepts a plaintext `{"goal": …}` for the server-authored
 * `admin.action` path; a sealed body that does not open is never replaced by a
 * plaintext goal beside it.
 */
object TaskDraft {
    /** The longest goal a composer accepts, matching the server's own cap. */
    const val MAX_GOAL_CHARS = 2_000

    /**
     * `{"sealed": base64url(PayloadCipher.seal(contentKey, body))}` where the
     * body is `{"goal": goal}` plus, when [file] is present, the four file
     * fields. Without [file] the body is exactly today's shape.
     */
    fun sealedBody(contentKey: ByteArray, goal: String, file: FileFields? = null): JsonObject {
        require(goal.isNotBlank()) { "a task needs a goal" }
        require(goal.length <= MAX_GOAL_CHARS) { "goal must be 1..$MAX_GOAL_CHARS characters" }
        val plaintext = buildJsonObject {
            put("goal", goal)
            if (file != null) {
                put("fileId", file.fileId)
                put("name", file.name)
                put("size", file.size)
                put("sha256", file.sha256)
            }
        }.toString().toByteArray(Charsets.UTF_8)
        return buildJsonObject {
            put("sealed", base64Url(PayloadCipher.seal(contentKey, plaintext)))
        }
    }

    /** A `task.create` addressed to [toDeviceId], with a fresh UUID id and traceparent. */
    fun create(
        contentKey: ByteArray,
        toDeviceId: String,
        fromDeviceId: String,
        goal: String,
        ts: Long = System.currentTimeMillis(),
        trace: String = newTraceparent(),
        file: FileFields? = null,
    ): BackendEnvelope = BackendEnvelope(
        id = UUID.randomUUID().toString(),
        type = "task.create",
        ts = ts,
        trace = trace,
        from = fromDeviceId,
        to = toDeviceId,
        body = sealedBody(contentKey, goal, file),
    )

    /**
     * The file handoff inside a sealed body, or null when the body carries no
     * `fileId` (a goal-only task) or does not open. A wrong key, a bad tag, a
     * malformed blob or a body without a `fileId` is null, never a partial read.
     */
    fun fileOf(contentKey: ByteArray, body: JsonObject): FileFields? = try {
        val sealed = (body["sealed"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val blob = Base64.getUrlDecoder().decode(sealed)
        val plaintext = PayloadCipher.open(contentKey, blob)
        val opened = Json.parseToJsonElement(String(plaintext, Charsets.UTF_8)).jsonObject
        val fileId = (opened["fileId"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: return null
        FileFields(
            fileId = fileId,
            name = (opened["name"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.contentOrNull
                .orEmpty(),
            size = (opened["size"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
            sha256 = (opened["sha256"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.contentOrNull
                .orEmpty(),
        )
    } catch (unreadable: Exception) {
        null
    }

    /** The goal inside a sealed or plaintext body; null when neither parses. */
    fun goalOf(contentKey: ByteArray, body: JsonObject): String? {
        val sealed = (body["sealed"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
        if (sealed != null) {
            // A sealed body that does not open is a failure, never a fallback.
            return openGoal(contentKey, sealed)
        }
        return (body["goal"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    /** Null for a wrong key, a bad tag, a malformed blob or a body without a goal. */
    private fun openGoal(contentKey: ByteArray, sealed: String): String? = try {
        val blob = Base64.getUrlDecoder().decode(sealed)
        val plaintext = PayloadCipher.open(contentKey, blob)
        val body = Json.parseToJsonElement(String(plaintext, Charsets.UTF_8)).jsonObject
        (body["goal"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
    } catch (unreadable: Exception) {
        // AEADBadTagException, a wrong key size or a malformed body: all null.
        null
    }

    /**
     * A fresh W3C traceparent, `00-<32 hex>-<16 hex>-01`, the same shape the
     * server accepts and echoes. The server-owned `TraceIds` lives in the
     * service module, which this client module cannot depend on.
     *
     * A reply echoes it, so a sender can correlate its acceptance ack or its
     * refusal with the frame it sent.
     */
    fun newTraceparent(): String = "00-${hex(16)}-${hex(8)}-01"

    private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

private val traceRandom = SecureRandom()

private fun hex(bytes: Int): String {
    val buffer = ByteArray(bytes)
    traceRandom.nextBytes(buffer)
    return buffer.joinToString("") { "%02x".format(it) }
}
