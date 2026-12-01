package com.hopa.backend.tools

import com.hopa.backend.sync.SyncService
import com.hopa.backend.sync.client.PullAnswer
import com.hopa.backend.sync.client.PushAck
import com.hopa.backend.sync.client.PushAnswer
import com.hopa.backend.sync.client.RemoteSyncOp
import com.hopa.backend.sync.client.SealedOp
import com.hopa.backend.sync.client.SyncCodec
import com.hopa.backend.sync.client.SyncDraft
import com.hopa.backend.sync.client.SyncHttp
import com.hopa.backend.sync.client.SyncHttpException
import com.hopa.backend.sync.client.SyncKind
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/**
 * The sync half of the week-2 exit check (plan M7), automatable part: the two
 * devices of one household exchange a sealed turn each way over the real
 * `POST/GET /v1/sync/ops` routes, and the report proves the stored bytes are
 * ciphertext, a revoked device is refused, and a second member of the same
 * household reads none of the first member's ops.
 *
 * It talks to [baseUrl] exactly as the apps do: the shared client engine's
 * [SyncCodec] seals and opens, [SyncHttp] moves base64 ciphertext, and only the
 * bearer differs per device. It never opens a payload on the server side and it
 * keeps no plaintext in a report.
 */
object SyncExitRun {
    /** The thread every exit-run turn lands in; a stable thread keeps the check one conversation. */
    const val THREAD_ID = "c-exit-run"

    /** The batch thread, so a 20-op push does not collide with the round loop. */
    const val THREAD_ID_BATCH = "c-exit-run-batch"

    /** Prefix of every phone turn's plaintext: the string the stored bytes must not contain. */
    const val PHONE_TEXT = "exit run phone round"

    /** Prefix of every PC turn's plaintext. */
    const val PC_TEXT = "exit run pc round"

    /** Prefix of every batch turn's plaintext. */
    const val BATCH_TEXT = "exit run batch op"

    /** The shortest marker a plaintext scan can look for. */
    const val MARKER = "exit run"

    /** One page of a pull: the server's maximum, so one round rarely pages. */
    private const val PAGE = SyncService.MAX_PAGE

    /** AES-256-GCM's key length, as [com.hopa.backend.crypto.PayloadCipher] requires. */
    private const val KEY_BYTES = 32

    /**
     * What the run measured. Times are wall-clock milliseconds from just before
     * the sender's `POST` to just after the receiver's `GET` returned the op.
     */
    data class SyncExitReport(
        val phoneToPcMs: List<Long>,
        val pcToPhoneMs: List<Long>,
        val ciphertextOnly: Boolean,
        val revokedRefused: Boolean,
        val otherMemberIsolated: Boolean,
    ) {
        /** The quotable line: rounds, p50 and max per direction, then the three booleans. */
        fun summary(): String =
            "sync exit run summary: rounds=${phoneToPcMs.size} " +
                "phone->PC p50=${p50(phoneToPcMs)}ms max=${phoneToPcMs.maxOrNull() ?: 0}ms " +
                "PC->phone p50=${p50(pcToPhoneMs)}ms max=${pcToPhoneMs.maxOrNull() ?: 0}ms " +
                "ciphertextOnly=$ciphertextOnly revokedRefused=$revokedRefused " +
                "otherMemberIsolated=$otherMemberIsolated"

        private fun p50(values: List<Long>): Long {
            if (values.isEmpty()) return 0
            val sorted = values.sorted()
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
        }
    }

    /** One batch push's answer: [ops] went out in one request, [pageOps] came back in one pull. */
    data class BatchRun(
        val pushed: Int,
        val accepted: Int,
        val pageOps: Int,
        val hasMore: Boolean,
        val ms: Long,
    )

    /**
     * One sealed turn each way per round, [phoneToken] and [pcToken] being two
     * devices of the same member, [otherToken] a device of another member of the
     * same household.
     *
     * Each round: the phone seals `{"role":"user","text":"exit run phone round N","at":…}`
     * and pushes it; the PC's pull after its cursor must deliver exactly that op.
     * Then the PC answers the same way and the phone pulls. Both cursors advance
     * to the pulled seq. Afterwards the other member pulls (must see nothing) and
     * is revoked through `DELETE /v1/devices/{id}`; the same push with its token
     * must answer 401 and leave the household head where it was.
     */
    fun run(
        baseUrl: String,
        phoneToken: String,
        pcToken: String,
        otherToken: String,
        rounds: Int = 10,
    ): SyncExitReport {
        require(rounds > 0) { "rounds must be positive" }
        return runBlocking {
            KtorSyncHttp().use { http ->
                val codec = SyncCodec(ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes))
                val phoneToPc = mutableListOf<Long>()
                val pcToPhone = mutableListOf<Long>()
                var ciphertextOnly = true
                var phoneCursor = 0L
                var pcCursor = 0L

                repeat(rounds) { index ->
                    val round = index + 1

                    // The phone seals a user turn and pushes it.
                    val phoneText = "$PHONE_TEXT $round"
                    val phoneDraft = turnDraft(THREAD_ID, "user", phoneText)
                    val phoneOp = codec.seal(phoneDraft)
                    val phoneStarted = System.nanoTime()
                    val phonePush = http.push(phoneToken, baseUrl, listOf(phoneOp))
                    check(phonePush.accepted.size == 1 && !phonePush.accepted.single().duplicate) {
                        "round $round: the phone's push was not acked once: $phonePush"
                    }
                    // A device never re-reads its own op: the ack names its seq.
                    phoneCursor = maxOf(phoneCursor, phonePush.accepted.single().seq)
                    val delivered = http.pull(pcToken, baseUrl, pcCursor, PAGE)
                    val phoneToPcMs = millisSince(phoneStarted)

                    val atPc = singleNew(delivered, pcCursor, round, "phone->PC")
                    check(atPc.opId == phoneOp.opId) {
                        "round $round: the PC pulled ${atPc.opId}, expected ${phoneOp.opId}"
                    }
                    check(atPc.kind == SyncKind.TURN_APPEND && atPc.turnId == phoneDraft.turnId) {
                        "round $round: the PC pulled an op with the wrong kind or turn id: $atPc"
                    }
                    val openedAtPc = open(codec, atPc, round, "phone->PC")
                    check(openedAtPc["text"]?.jsonPrimitive?.contentOrNull == phoneText) {
                        "round $round: the turn the PC opened is not the one the phone typed"
                    }
                    if (leaks(atPc.ciphertext, phoneText) || leaks(atPc.ciphertext, phoneDraft.payload.toString())) {
                        ciphertextOnly = false
                    }
                    phoneToPc += phoneToPcMs
                    pcCursor = atPc.seq

                    // The PC answers, and the phone pulls the reply.
                    val pcText = "$PC_TEXT $round"
                    val pcDraft = turnDraft(THREAD_ID, "assistant", pcText)
                    val pcOp = codec.seal(pcDraft)
                    val pcStarted = System.nanoTime()
                    val pcPush = http.push(pcToken, baseUrl, listOf(pcOp))
                    check(pcPush.accepted.size == 1 && !pcPush.accepted.single().duplicate) {
                        "round $round: the PC's push was not acked once: $pcPush"
                    }
                    pcCursor = maxOf(pcCursor, pcPush.accepted.single().seq)
                    val reply = http.pull(phoneToken, baseUrl, phoneCursor, PAGE)
                    val pcToPhoneMs = millisSince(pcStarted)

                    val atPhone = singleNew(reply, phoneCursor, round, "PC->phone")
                    check(atPhone.opId == pcOp.opId) {
                        "round $round: the phone pulled ${atPhone.opId}, expected ${pcOp.opId}"
                    }
                    val openedAtPhone = open(codec, atPhone, round, "PC->phone")
                    check(openedAtPhone["text"]?.jsonPrimitive?.contentOrNull == pcText) {
                        "round $round: the reply the phone opened is not the one the PC typed"
                    }
                    if (leaks(atPhone.ciphertext, pcText) || leaks(atPhone.ciphertext, pcDraft.payload.toString())) {
                        ciphertextOnly = false
                    }
                    pcToPhone += pcToPhoneMs
                    phoneCursor = atPhone.seq
                }

                // A second member's device shares the household head but not the log.
                val head = http.pull(phoneToken, baseUrl, 0, 1).head
                val otherPull = http.pull(otherToken, baseUrl, 0, PAGE)
                val otherMemberIsolated = head > 0 && otherPull.ops.isEmpty()

                // Revoke that device through the product route, then retry the push.
                val otherDevice = http.devices(baseUrl, otherToken)
                    .singleOrNull { it["current"]?.jsonPrimitive?.booleanOrNull == true }
                    ?.get("id")?.jsonPrimitive?.contentOrNull
                val revoked = otherDevice != null && http.revoke(baseUrl, phoneToken, otherDevice) == 204
                val refusedPush = runCatching {
                    http.push(
                        otherToken,
                        baseUrl,
                        listOf(codec.seal(turnDraft(THREAD_ID, "user", "$PHONE_TEXT revoked"))),
                    )
                }
                val refusedAsAuth = (refusedPush.exceptionOrNull() as? SyncHttpException)?.status == 401
                val headAfter = http.pull(phoneToken, baseUrl, 0, 1).head
                val revokedRefused = revoked && refusedAsAuth && headAfter == head

                SyncExitReport(
                    phoneToPcMs = phoneToPc,
                    pcToPhoneMs = pcToPhone,
                    ciphertextOnly = ciphertextOnly,
                    revokedRefused = revokedRefused,
                    otherMemberIsolated = otherMemberIsolated,
                )
            }
        }
    }

    /**
     * [ops] sealed turns in one `POST`, then one `GET` after the PC's cursor: the
     * batch must move through a single request and a single pull, and stay inside
     * the same wall-clock bound as one turn. The cursor is aligned with an
     * untimed pull first, so [ms] covers only the measured push and pull.
     */
    fun pushBatch(baseUrl: String, phoneToken: String, pcToken: String, ops: Int = 20): BatchRun {
        require(ops in 1..SyncService.MAX_OPS_PER_PUSH) {
            "a push carries 1..${SyncService.MAX_OPS_PER_PUSH} ops"
        }
        return runBlocking {
            KtorSyncHttp().use { http ->
                val codec = SyncCodec(ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes))
                var cursor = 0L
                while (true) {
                    val page = http.pull(pcToken, baseUrl, cursor, PAGE)
                    page.ops.forEach { cursor = maxOf(cursor, it.seq) }
                    if (!page.hasMore) break
                }

                val sealed = (1..ops).map { index ->
                    codec.seal(turnDraft(THREAD_ID_BATCH, "user", "$BATCH_TEXT $index"))
                }
                val started = System.nanoTime()
                val answer = http.push(phoneToken, baseUrl, sealed)
                val page = http.pull(pcToken, baseUrl, cursor, PAGE)
                val ms = millisSince(started)

                BatchRun(
                    pushed = ops,
                    accepted = answer.accepted.count { !it.duplicate },
                    pageOps = page.ops.count { it.seq > cursor },
                    hasMore = page.hasMore,
                    ms = ms,
                )
            }
        }
    }

    /** A `turn.append` draft with a fresh op and turn id, the shape the apps seal. */
    private fun turnDraft(threadId: String, role: String, text: String): SyncDraft {
        val at = System.currentTimeMillis()
        return SyncDraft(
            opId = java.util.UUID.randomUUID().toString(),
            kind = SyncKind.TURN_APPEND,
            threadId = threadId,
            turnId = "m-" + java.util.UUID.randomUUID(),
            payload = buildJsonObject {
                put("role", role)
                put("text", text)
                put("at", at)
            },
            clientAt = at,
        )
    }

    /** The only op a pull after [after] may carry, without a second page. */
    private fun singleNew(page: PullAnswer, after: Long, round: Int, direction: String): RemoteSyncOp {
        val fresh = page.ops.filter { it.seq > after }
        check(fresh.size == 1) { "round $round ($direction): expected one new op, got ${fresh.size}" }
        check(!page.hasMore) { "round $round ($direction): the pull paged before the op" }
        return fresh.single()
    }

    /** Opens a pulled op, or fails with the round and direction (never the ciphertext). */
    private fun open(codec: SyncCodec, op: RemoteSyncOp, round: Int, direction: String): JsonObject =
        runCatching { codec.open(op) }.getOrElse { problem ->
            error("round $round ($direction): the pulled op does not open: ${problem.javaClass.simpleName}")
        }

    /** True when [stored] holds the UTF-8 bytes of [plaintext] anywhere. */
    private fun leaks(stored: ByteArray, plaintext: String): Boolean {
        val needle = plaintext.toByteArray(Charsets.UTF_8)
        if (needle.isEmpty() || needle.size > stored.size) return false
        outer@ for (start in 0..stored.size - needle.size) {
            for (offset in needle.indices) {
                if (stored[start + offset] != needle[offset]) continue@outer
            }
            return true
        }
        return false
    }

    private fun millisSince(nanos: Long): Long = (System.nanoTime() - nanos) / 1_000_000
}

/**
 * [SyncHttp] over a real Ktor CIO socket, plus the two device routes the exit
 * check needs. The in-process test client has no base URL and would time only
 * its own dispatcher, so the check measures a genuine loopback round trip.
 */
class KtorSyncHttp(private val client: HttpClient = HttpClient(CIO)) : SyncHttp, AutoCloseable {
    override suspend fun push(token: String, baseUrl: String, ops: List<SealedOp>): PushAnswer {
        val response = client.post(url(baseUrl, SYNC_PATH)) {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(pushBody(ops))
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) throw refuse(response.status.value, text)
        val root = parse(text)
        return PushAnswer(
            head = root.getValue("head").jsonPrimitive.long,
            accepted = root.getValue("accepted").jsonArray.map { element ->
                val ack = element.jsonObject
                PushAck(
                    opId = ack.getValue("opId").jsonPrimitive.content,
                    seq = ack.getValue("seq").jsonPrimitive.long,
                    duplicate = ack.getValue("duplicate").jsonPrimitive.boolean,
                )
            },
        )
    }

    override suspend fun pull(token: String, baseUrl: String, after: Long, limit: Int): PullAnswer {
        val response = client.get(url(baseUrl, "$SYNC_PATH?after=$after&limit=$limit")) {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) throw refuse(response.status.value, text)
        val root = parse(text)
        return PullAnswer(
            ops = root.getValue("ops").jsonArray.map(::parseOp),
            hasMore = root.getValue("hasMore").jsonPrimitive.boolean,
            head = root.getValue("head").jsonPrimitive.long,
        )
    }

    /** The household's devices as `GET /v1/devices` renders them. */
    suspend fun devices(baseUrl: String, token: String): List<JsonObject> {
        val response = client.get(url(baseUrl, DEVICES_PATH)) {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) throw refuse(response.status.value, text)
        return Json.parseToJsonElement(text).jsonArray.map { it.jsonObject }
    }

    /** `DELETE /v1/devices/{id}`; the status, 204 on a revoke. */
    suspend fun revoke(baseUrl: String, token: String, deviceId: String): Int =
        client.delete(url(baseUrl, "$DEVICES_PATH/$deviceId")) {
            header(HttpHeaders.Authorization, "Bearer $token")
        }.status.value

    override fun close() = client.close()

    private fun url(baseUrl: String, path: String): String = baseUrl.trimEnd('/') + path

    private fun pushBody(ops: List<SealedOp>): String = buildJsonObject {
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
    }.toString()

    private fun parse(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun parseOp(element: JsonElement): RemoteSyncOp {
        val op = element.jsonObject
        return RemoteSyncOp(
            seq = op.getValue("seq").jsonPrimitive.long,
            opId = op.getValue("opId").jsonPrimitive.content,
            kind = SyncKind.fromWire(op.getValue("kind").jsonPrimitive.content),
            threadId = op.getValue("threadId").jsonPrimitive.content,
            turnId = op["turnId"]?.jsonPrimitive?.contentOrNull,
            fromDevice = op.getValue("fromDevice").jsonPrimitive.content,
            memberId = op.getValue("memberId").jsonPrimitive.content,
            clientAt = op.getValue("clientAt").jsonPrimitive.long,
            at = op.getValue("at").jsonPrimitive.content,
            ciphertext = Base64.getDecoder().decode(op.getValue("ct").jsonPrimitive.content),
        )
    }

    private fun refuse(status: Int, text: String): SyncHttpException {
        val error = runCatching { parse(text).getValue("error").jsonObject }.getOrNull()
        return SyncHttpException(
            code = error?.get("code")?.jsonPrimitive?.contentOrNull,
            message = error?.get("message")?.jsonPrimitive?.contentOrNull ?: "sync call failed",
            status = status,
        )
    }

    private companion object {
        const val SYNC_PATH = "/v1/sync/ops"
        const val DEVICES_PATH = "/v1/devices"
    }
}
