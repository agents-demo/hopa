package com.hopa.backend.board.client

import com.hopa.backend.wire.BackendEnvelope
import com.hopa.contracts.json.HopaJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.util.Base64

/**
 * The client side of the family board's wire (PLAN §4): `board.op` over the gateway socket, the pull,
 * head and cursor routes, the scope-key routes, and the group's members and devices the private key
 * goes to (D16, D17). It moves ciphertext only; [BoardCipher] seals and
 * opens. The app wires [receive] to the gateway's board frames (`BackendLink.onBoard`) and [send] to
 * `BackendLink.send`.
 *
 * Appends are one at a time: the gateway answers in send order, so the next `board.op.ack` or
 * `error` on the socket is the answer to the op in flight.
 */
class BoardLink(
    private val http: BoardHttp,
    private val send: suspend (BackendEnvelope) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ackTimeoutMs: Long = DEFAULT_ACK_TIMEOUT_MS,
    /**
     * The shared group this link's `board.*` frames name (ADR-0034). Null only
     * while resolving it; the sidecar sets it before the board starts.
     */
    var groupId: String? = null,
) {
    private val appending = Mutex()

    @Volatile
    private var inFlight: CompletableDeferred<AppendResult>? = null

    /** Called with `board.changed {scope, seq}`: someone else appended; pull [scope] after your cursor. */
    @Volatile
    var onChanged: (suspend (scope: String, seq: Long) -> Unit)? = null

    fun opFrame(scope: String, opId: String, keyEpoch: Int, ct: ByteArray): BackendEnvelope = BackendEnvelope(
        id = opId,
        type = "board.op",
        ts = clock(),
        groupId = groupId,
        body = buildJsonObject {
            put("scope", scope)
            put("ct", Base64.getEncoder().encodeToString(ct))
            put("keyEpoch", keyEpoch)
        },
    )

    /** Appends one sealed op and waits for the server's answer. The envelope id is the op id. */
    suspend fun append(scope: String, opId: String, keyEpoch: Int, ct: ByteArray): AppendResult = appending.withLock {
        val answer = CompletableDeferred<AppendResult>()
        inFlight = answer
        try {
            send(opFrame(scope, opId, keyEpoch, ct))
            withTimeout(ackTimeoutMs) { answer.await() }
        } finally {
            inFlight = null
        }
    }

    /** Board frames from the gateway: acks and errors answer the op in flight; changes are passed on. */
    suspend fun receive(frame: BackendEnvelope) {
        when (frame.type) {
            "board.op.ack" -> inFlight?.complete(
                AppendResult.Acked(
                    scope = frame.body.getValue("scope").jsonPrimitive.content,
                    seq = frame.body.getValue("seq").jsonPrimitive.long,
                    duplicate = frame.body["duplicate"]?.jsonPrimitive?.boolean ?: false,
                ),
            )
            "error" -> inFlight?.complete(
                AppendResult.Refused(
                    code = frame.body["code"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    retryable = frame.body["retryable"]?.jsonPrimitive?.boolean ?: false,
                ),
            )
            "board.changed" -> onChanged?.invoke(
                frame.body.getValue("scope").jsonPrimitive.content,
                frame.body.getValue("seq").jsonPrimitive.long,
            )
        }
    }

    /** One page of [scope] after [after]. The group is this link's board group when one is set. */
    suspend fun pull(scope: String, after: Long, limit: Int = MAX_PAGE): BoardPage {
        val answer = http.get(withGroup("/v1/board/ops?scope=$scope&after=$after&limit=$limit"))
        val body = ok(answer)
        return BoardPage(
            scope = body.getValue("scope").jsonPrimitive.content,
            hasMore = body.getValue("hasMore").jsonPrimitive.boolean,
            ops = body.getValue("ops").jsonArray.map { element ->
                val op = element.jsonObject
                RemoteOp(
                    seq = op.getValue("seq").jsonPrimitive.long,
                    opId = op.getValue("opId").jsonPrimitive.content,
                    fromDevice = op.getValue("fromDevice").jsonPrimitive.content,
                    memberId = op.getValue("memberId").jsonPrimitive.content,
                    actorPermissions = op.getValue("actorPermissions").jsonArray.map { it.jsonPrimitive.content },
                    at = op.getValue("at").jsonPrimitive.content,
                    keyEpoch = op.getValue("keyEpoch").jsonPrimitive.int,
                    ct = Base64.getDecoder().decode(op.getValue("ct").jsonPrimitive.content),
                )
            },
        )
    }

    /** Every op of [scope] after [after], page by page. */
    suspend fun pullAll(scope: String, after: Long): List<RemoteOp> {
        val out = mutableListOf<RemoteOp>()
        var cursor = after
        do {
            val page = pull(scope, cursor)
            out += page.ops
            cursor = page.ops.lastOrNull()?.seq ?: cursor
        } while (page.hasMore && page.ops.isNotEmpty())
        return out
    }

    /** The latest seq of each scope this device may read in this link's board group. */
    suspend fun head(): Map<String, Long> = ok(http.get(withGroup("/v1/board/head")))
        .getValue("heads").jsonObject.mapValues { it.value.jsonPrimitive.long }

    /** Records what this device has applied in [scope]. */
    suspend fun putCursor(scope: String, seq: Long) {
        val answer = http.put(
            withGroup("/v1/board/cursor"),
            buildJsonObject {
                put("scope", scope)
                put("seq", seq)
            }.toString(),
        )
        if (answer.status != NO_CONTENT && answer.status != OK) throw failure(answer)
    }

    /** The caller account's groups (`GET /v1/groups`); the board picks the `shared` one. */
    suspend fun groups(): List<BoardGroup> = ok(
        http.get("/v1/groups"),
    ).getValue("groups").jsonArray.map { element ->
        val group = element.jsonObject
        BoardGroup(
            id = group.getValue("id").jsonPrimitive.content,
            kind = group.getValue("kind").jsonPrimitive.content,
            type = group["type"]?.jsonPrimitive?.contentOrNull,
            name = group.getValue("name").jsonPrimitive.content,
            permissions = group["permissions"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
        )
    }

    /**
     * This device's wrap of [scope] at the current epoch. A `shared` scope names
     * its group; a `private` scope leaves [group] off and uses the token's group
     * (the server refuses a group parameter on `private`).
     */
    suspend fun scopeKey(scope: String, group: String? = null): ScopeKeyAnswer {
        val answer = http.get(path("/v1/scope-keys/$scope", group))
        val body = parse(answer)
        return when (answer.status) {
            OK -> ScopeKeyAnswer.Held(
                keyEpoch = body.getValue("keyEpoch").jsonPrimitive.int,
                wrappedKey = b64url(body.getValue("wrappedKey").jsonPrimitive.content),
                wrapperDeviceId = body["wrapperDeviceId"]?.jsonPrimitive?.contentOrNull,
                wrapperPublicKey = body["wrapperPublicKey"]?.jsonPrimitive?.contentOrNull?.let(::b64url),
            )
            NOT_FOUND -> ScopeKeyAnswer.Missing(
                currentEpoch = body["currentEpoch"]?.jsonPrimitive?.intOrNull,
                bootstrapEpoch = body["bootstrapEpoch"]?.jsonPrimitive?.intOrNull,
                lostEpoch = body["lostEpoch"]?.jsonPrimitive?.intOrNull,
            )
            else -> ScopeKeyAnswer.Refused(answer.status, body["code"]?.jsonPrimitive?.contentOrNull)
        }
    }

    /** Stores [wrappedKey] for [deviceId] at [keyEpoch] (a bootstrap when it is this device's own). */
    suspend fun putScopeKey(
        scope: String,
        deviceId: String,
        wrappedKey: ByteArray,
        keyEpoch: Int,
        group: String? = null,
    ): HttpAnswer = http.post(
        path("/v1/scope-keys/$scope", group),
        buildJsonObject {
            put("deviceId", deviceId)
            put("wrappedKey", Base64.getUrlEncoder().withoutPadding().encodeToString(wrappedKey))
            put("keyEpoch", keyEpoch)
        }.toString(),
    )

    private fun path(base: String, group: String?): String = if (group == null) base else "$base?group=$group"

    /**
     * After V12.3 the token's group is the personal space, so the HTTP board
     * reads must name the resolved shared group, exactly as `board.op` frames
     * do. Without a resolved group the path stays unchanged.
     */
    private fun withGroup(base: String): String {
        val group = groupId ?: return base
        val separator = if (base.contains('?')) '&' else '?'
        return "$base${separator}group=$group"
    }

    /**
     * The resolved group's members, their grants and devices, plus this device's
     * own shared member id (`GET /v1/groups/{id}/members`, D17, R48). The shared
     * group is named in the path; after V12.3 it is not the token's personal
     * group.
     */
    suspend fun members(): GroupRoster {
        val group = requireNotNull(groupId) { "the member roster needs the resolved group" }
        val body = ok(http.get("/v1/groups/$group/members"))
        val members = body.getValue("members").jsonArray.map { element ->
            val member = element.jsonObject
            GroupMember(
                id = member.getValue("id").jsonPrimitive.content,
                displayName = member.getValue("displayName").jsonPrimitive.content,
                grants = member.getValue("grants").jsonArray.map { grant ->
                    val fields = grant.jsonObject
                    MemberGrant(
                        permission = fields.getValue("permission").jsonPrimitive.content,
                        subjectMemberId = fields["subjectMemberId"]?.jsonPrimitive?.contentOrNull,
                    )
                },
                hasAccount = member.getValue("hasAccount").jsonPrimitive.boolean,
                pendingKey = member["pendingKey"]?.jsonPrimitive?.boolean ?: false,
                devices = member["devices"]?.jsonArray?.map { device ->
                    val fields = device.jsonObject
                    MemberDevice(
                        id = fields.getValue("id").jsonPrimitive.content,
                        memberId = fields.getValue("memberId").jsonPrimitive.content,
                        publicKey = fields["publicKey"]?.jsonPrimitive?.contentOrNull,
                        name = fields["name"]?.jsonPrimitive?.contentOrNull,
                    )
                }.orEmpty(),
            )
        }
        return GroupRoster(
            selfMemberId = body.getValue("selfMemberId").jsonPrimitive.content,
            members = members,
        )
    }

    /** The group's devices and whose each is (`GET /v1/devices`). */
    suspend fun devices(): List<GroupDevice> {
        val answer = http.get("/v1/devices")
        if (answer.status != OK) throw failure(answer)
        return HopaJson.element.parseToJsonElement(answer.body).jsonArray.map { element ->
            val device = element.jsonObject
            GroupDevice(
                id = device.getValue("id").jsonPrimitive.content,
                memberId = device.getValue("memberId").jsonPrimitive.content,
                revoked = device["revokedAt"]?.jsonPrimitive?.contentOrNull != null,
                current = device.getValue("current").jsonPrimitive.boolean,
                publicKey = device["publicKey"]?.jsonPrimitive?.contentOrNull,
            )
        }
    }

    private fun b64url(text: String): ByteArray = Base64.getUrlDecoder().decode(text)

    private fun parse(answer: HttpAnswer): JsonObject = if (answer.body.isBlank()) {
        JsonObject(
            emptyMap(),
        )
    } else {
        HopaJson.element.parseToJsonElement(answer.body).jsonObject
    }

    private fun ok(answer: HttpAnswer): JsonObject = if (answer.status == OK) parse(answer) else throw failure(answer)

    private fun failure(answer: HttpAnswer): BoardLinkException {
        val code = runCatching { parse(answer)["code"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        return BoardLinkException(answer.status, code)
    }

    companion object {
        const val MAX_PAGE = 500
        const val DEFAULT_ACK_TIMEOUT_MS = 15_000L
        private const val OK = 200
        private const val NO_CONTENT = 204
        private const val NOT_FOUND = 404
    }
}
