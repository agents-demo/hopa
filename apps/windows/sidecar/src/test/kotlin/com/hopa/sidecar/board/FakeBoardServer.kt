package com.hopa.sidecar.board

import com.hopa.backend.board.client.BoardCipher
import com.hopa.backend.board.client.BoardHttp
import com.hopa.backend.board.client.BoardLink
import com.hopa.backend.board.client.HttpAnswer
import com.hopa.backend.wire.BackendEnvelope
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The board routes and the gateway's `board.op` answer, in memory, as the backend behaves for them:
 * one seq per group, a duplicate op id answered as a duplicate, ciphertext never read, the
 * member and device attested from the caller. Enough for the sidecar's tests; the real server has
 * its own suite.
 */
internal class FakeBoardServer(private val group: String = BoardKit.GROUP) {
    class Stored(
        val seq: Long,
        val scope: String,
        val opId: String,
        val device: String,
        val member: String,
        val permissions: List<String>,
        val keyEpoch: Int,
        val ct: ByteArray,
    )

    class Device(val id: String, val member: String, var publicKey: ByteArray? = null, var revoked: Boolean = false)

    class Wrap(val wrapped: ByteArray, val wrapper: String)

    data class FakeMember(val id: String, val name: String, val permissions: List<String>, val hasAccount: Boolean = true)

    val ops = mutableListOf<Stored>()
    val members = mutableListOf<FakeMember>()
    val devices = mutableListOf<Device>()
    val wraps = mutableMapOf<Pair<String, Int>, Wrap>()
    val sharedWraps = mutableMapOf<Pair<String, Int>, Wrap>()
    var sharedEpoch: Int? = 0
    val cursors = mutableMapOf<Pair<String, String>, Long>()
    var currentEpoch: Int? = null

    /** Makes the next appends from a device fail with this code (`E_SCOPE`, ...). */
    var refuseNext: String? = null
    var refuseRetryable = false

    /** When false, `board.op` is never answered (a lost socket). */
    var answering = true

    /** When true, `board.op` is stored but its ack never arrives (the socket dropped after the append). */
    var ackLost = false
    var appendCalls = 0
    var keyRequests = 0
    val httpCalls = mutableListOf<String>()

    fun memberOf(device: String) = devices.first { it.id == device }.member

    private fun permissionsOf(member: String) = members.first { it.id == member }.permissions

    /** Another device appends directly (already sealed by the test). */
    fun appendFrom(device: String, scope: String, opId: String, keyEpoch: Int, ct: ByteArray): Long {
        ops.firstOrNull { it.opId == opId }?.let { return it.seq }
        val member = memberOf(device)
        val seq = (ops.maxOfOrNull { it.seq } ?: 0) + 1
        ops += Stored(seq, scope, opId, device, member, permissionsOf(member), keyEpoch, ct)
        return seq
    }

    /** Seals [op] with [key] at its place and appends it as [device]. */
    fun appendOp(device: String, scope: String, op: JsonObject, key: ByteArray, keyEpoch: Int = 0): Long {
        val opId = op.getValue("opId").jsonPrimitive.content
        val ct = BoardCipher.seal(key, BoardCipher.Place(group, scope, opId, keyEpoch), op.toString().toByteArray())
        return appendFrom(device, scope, opId, keyEpoch, ct)
    }

    fun opsIn(scope: String) = ops.filter { it.scope == scope }

    /** The gateway's side of `board.op` for [device]: answers on [link] in send order. */
    fun sender(device: String, link: () -> BoardLink): suspend (BackendEnvelope) -> Unit = lambda@{ frame ->
        appendCalls += 1
        if (answering) {
            val refusal = refuseNext
            val answer = if (refusal != null) {
                if (!refuseRetryable) refuseNext = null
                BackendEnvelope(
                    id = "e-${frame.id}",
                    type = "error",
                    ts = 0,
                    body = buildJsonObject {
                        put("code", refusal)
                        put("retryable", refuseRetryable)
                    },
                )
            } else {
                val scope = frame.body.getValue("scope").jsonPrimitive.content
                val duplicate = ops.any { it.opId == frame.id }
                val seq = appendFrom(
                    device,
                    scope,
                    frame.id,
                    frame.body.getValue("keyEpoch").jsonPrimitive.int,
                    Base64.getDecoder().decode(frame.body.getValue("ct").jsonPrimitive.content),
                )
                if (ackLost) return@lambda
                BackendEnvelope(
                    id = "a-${frame.id}",
                    type = "board.op.ack",
                    ts = 0,
                    body = buildJsonObject {
                        put("scope", scope)
                        put("seq", seq)
                        put("duplicate", duplicate)
                    },
                )
            }
            link().receive(answer)
        }
    }

    fun http(device: String): BoardHttp = object : BoardHttp {
        override suspend fun get(path: String): HttpAnswer {
            httpCalls += "GET $path"
            return handleGet(device, path)
        }

        override suspend fun post(path: String, json: String): HttpAnswer {
            httpCalls += "POST $path"
            return handlePost(device, path, json)
        }

        override suspend fun put(path: String, json: String): HttpAnswer {
            httpCalls += "PUT $path"
            val body = Json.parseToJsonElement(json).jsonObject
            cursors[device to body.getValue("scope").jsonPrimitive.content] = body.getValue("seq").jsonPrimitive.content.toLong()
            return HttpAnswer(204, "")
        }
    }

    private fun holds(device: String) = "board.private" in permissionsOf(memberOf(device))

    private fun handleGet(device: String, path: String): HttpAnswer {
        val route = path.substringBefore('?')
        val query = path.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
        return when (route) {
            "/v1/board/ops" -> {
                val scope = query.getValue("scope")
                if (scope == "private" && !holds(device)) return HttpAnswer(403, "{\"code\":\"E_SCOPE\"}")
                val after = query["after"]?.toLong() ?: 0
                val limit = query["limit"]?.toInt() ?: 500
                val page = opsIn(scope).filter { it.seq > after }
                HttpAnswer(
                    200,
                    buildJsonObject {
                        put("scope", scope)
                        put("hasMore", page.size > limit)
                        put(
                            "ops",
                            buildJsonArray {
                                page.take(limit).forEach { op ->
                                    add(
                                        buildJsonObject {
                                            put("seq", op.seq)
                                            put("opId", op.opId)
                                            put("fromDevice", op.device)
                                            put("memberId", op.member)
                                            put("actorPermissions", buildJsonArray { op.permissions.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                                            put("at", "2026-11-29T08:00:00.000Z")
                                            put("keyEpoch", op.keyEpoch)
                                            put("ct", Base64.getEncoder().encodeToString(op.ct))
                                        },
                                    )
                                }
                            },
                        )
                    }.toString(),
                )
            }
            "/v1/groups/$group/members" -> HttpAnswer(
                200,
                buildJsonObject {
                    put("selfMemberId", devices.firstOrNull { it.id == device }?.member.orEmpty())
                    put(
                        "members",
                        buildJsonArray {
                            members.forEach { member ->
                                add(
                                    buildJsonObject {
                                        put("id", member.id)
                                        put("displayName", member.name)
                                        put(
                                            "grants",
                                            buildJsonArray {
                                                member.permissions.forEach {
                                                    add(buildJsonObject { put("permission", it) })
                                                }
                                            },
                                        )
                                        put("hasAccount", member.hasAccount)
                                        val memberDevices = devices.filter { it.member == member.id && !it.revoked }
                                        put(
                                            "pendingKey",
                                            sharedEpoch != null && memberDevices.none {
                                                sharedWraps[it.id to sharedEpoch] != null
                                            },
                                        )
                                        put(
                                            "devices",
                                            buildJsonArray {
                                                memberDevices.forEach { d ->
                                                    add(
                                                        buildJsonObject {
                                                            put("id", d.id)
                                                            put("memberId", member.id)
                                                            d.publicKey?.let { put("publicKey", b64url(it)) }
                                                            put("name", "device")
                                                        },
                                                    )
                                                }
                                            },
                                        )
                                    },
                                )
                            }
                        },
                    )
                }.toString(),
            )
            "/v1/devices" -> HttpAnswer(
                200,
                buildJsonArray {
                    devices.forEach { d ->
                        add(
                            buildJsonObject {
                                put("id", d.id)
                                put("memberId", d.member)
                                put("platform", "windows")
                                put("name", "device")
                                put("current", d.id == device)
                                if (d.revoked) put("revokedAt", "2026-11-29T00:00:00Z")
                                d.publicKey?.let { put("publicKey", b64url(it)) }
                            },
                        )
                    }
                }.toString(),
            )
            "/v1/scope-keys/private" -> {
                keyRequests += 1
                if (!holds(device)) return HttpAnswer(403, "{\"code\":\"E_SCOPE\"}")
                val epoch = currentEpoch
                val wrap = epoch?.let { wraps[device to it] }
                if (epoch == null) return HttpAnswer(404, "{\"code\":\"E_SCOPE\",\"bootstrapEpoch\":1}")
                if (wrap == null) return HttpAnswer(404, "{\"code\":\"E_SCOPE\",\"currentEpoch\":$epoch}")
                val wrapperKey = devices.first { it.id == wrap.wrapper }.publicKey
                HttpAnswer(
                    200,
                    buildJsonObject {
                        put("keyEpoch", epoch)
                        put("wrappedKey", b64url(wrap.wrapped))
                        put("wrapperDeviceId", wrap.wrapper)
                        wrapperKey?.let { put("wrapperPublicKey", b64url(it)) }
                    }.toString(),
                )
            }
            "/v1/scope-keys/shared" -> {
                val epoch = sharedEpoch
                val wrap = epoch?.let { sharedWraps[device to it] }
                if (epoch == null) return HttpAnswer(404, "{\"code\":\"E_SCOPE\",\"bootstrapEpoch\":0}")
                if (wrap == null) return HttpAnswer(404, "{\"code\":\"E_SCOPE\",\"currentEpoch\":$epoch}")
                val wrapperKey = devices.firstOrNull { it.id == wrap.wrapper }?.publicKey
                HttpAnswer(
                    200,
                    buildJsonObject {
                        put("keyEpoch", epoch)
                        put("wrappedKey", b64url(wrap.wrapped))
                        put("wrapperDeviceId", wrap.wrapper)
                        wrapperKey?.let { put("wrapperPublicKey", b64url(it)) }
                    }.toString(),
                )
            }
            else -> HttpAnswer(404, "{\"code\":\"E_NOT_FOUND\"}")
        }
    }

    private fun handlePost(device: String, path: String, json: String): HttpAnswer {
        val route = path.substringBefore('?')
        if (route == "/v1/scope-keys/shared") {
            val body = Json.parseToJsonElement(json).jsonObject
            val target = body.getValue("deviceId").jsonPrimitive.content
            val epoch = body.getValue("keyEpoch").jsonPrimitive.int
            val wrapped = Base64.getUrlDecoder().decode(body.getValue("wrappedKey").jsonPrimitive.content)
            if (epoch != (sharedEpoch ?: 0)) return HttpAnswer(409, "{\"code\":\"E_CONFLICT\"}")
            // Only a device that holds the current shared epoch may wrap for another.
            if (sharedWraps[device to epoch] == null) return HttpAnswer(403, "{\"code\":\"E_SCOPE\"}")
            sharedWraps[target to epoch] = Wrap(wrapped, device)
            return HttpAnswer(201, "{}")
        }
        if (route != "/v1/scope-keys/private") return HttpAnswer(404, "")
        if (!holds(device)) return HttpAnswer(403, "{\"code\":\"E_SCOPE\"}")
        val body = Json.parseToJsonElement(json).jsonObject
        val target = body.getValue("deviceId").jsonPrimitive.content
        val epoch = body.getValue("keyEpoch").jsonPrimitive.int
        val wrapped = Base64.getUrlDecoder().decode(body.getValue("wrappedKey").jsonPrimitive.content)
        val bootstrap = currentEpoch == null
        if (bootstrap && target != device) return HttpAnswer(409, "{\"code\":\"E_CONFLICT\"}")
        if (!bootstrap && epoch != currentEpoch) return HttpAnswer(409, "{\"code\":\"E_CONFLICT\"}")
        if (!bootstrap && wraps[device to epoch] == null) return HttpAnswer(403, "{\"code\":\"E_SCOPE\"}")
        currentEpoch = epoch
        wraps[target to epoch] = Wrap(wrapped, device)
        return HttpAnswer(201, "{}")
    }

    private fun b64url(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
