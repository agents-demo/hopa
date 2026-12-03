package com.hopa.backend.board

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.http.BodyTooLarge
import com.hopa.backend.http.bearerDevice
import com.hopa.backend.http.receiveBounded
import com.hopa.backend.http.respondError
import com.hopa.backend.http.statusFor
import com.hopa.backend.members.GroupAccess
import com.hopa.backend.members.GroupResolution
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import java.time.Instant
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable

/**
 * One op as a device pulls it: the server-attested actor, the author's permissions when it was
 * appended, and the ciphertext the server never read.
 */
@Serializable
internal class BoardOpView(
    val seq: Long,
    val opId: String,
    val fromDevice: String,
    val memberId: String,
    val actorPermissions: List<String>,
    val at: String,
    val keyEpoch: Int,
    val ct: String,
)

@Serializable
internal class BoardOpsResponse(val scope: String, val ops: List<BoardOpView>, val hasMore: Boolean)

@Serializable
internal class BoardHeadResponse(val heads: Map<String, Long>)

@Serializable
internal class BoardCursorRequest(val scope: String, val seq: Long)

/**
 * The board's pull side (ADR-0033, ADR-0034): ops after a seq, the head of every
 * scope the device may read, and the device's cursor. Every route answers `E_SCOPE`
 * (403) for `private` unless the device holds the current private-scope key.
 *
 * A `group` query names the group the board belongs to. It is membership-checked
 * before any tenant read and the operations then run as the member's grant in
 * that group. Without it the token's group is used, which is the device's
 * personal space after V12.3; a board client always names its shared group.
 */
fun Application.boardRoutes(
    config: ServerConfig,
    service: BoardService = BoardService(config.boardStore),
    access: GroupAccess = GroupAccess(config.membership),
) {
    routing {
        get("/v1/board/ops") {
            val identity = call.bearerDevice(config) ?: return@get
            val scoped = call.boardIdentity(identity, access) ?: return@get
            val parameters = call.request.queryParameters
            val scope = parameters["scope"]
            val after = parameters["after"]?.let { it.toLongOrNull() ?: -1L } ?: 0L
            val limit = parameters["limit"]?.let { it.toIntOrNull() ?: 0 }
            if (scope == null) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "scope is required")
                return@get
            }
            when (val result = service.opsAfter(scoped, scope, after, limit)) {
                is BoardResult.Ok -> call.respond(
                    BoardOpsResponse(scope, result.value.ops.map(::view), result.value.hasMore),
                )

                is BoardResult.Failed -> call.respondFailure(result)
            }
        }

        get("/v1/board/head") {
            val identity = call.bearerDevice(config) ?: return@get
            val scoped = call.boardIdentity(identity, access) ?: return@get
            call.respond(BoardHeadResponse(service.head(scoped)))
        }

        put("/v1/board/cursor") {
            val identity = call.bearerDevice(config) ?: return@put
            val scoped = call.boardIdentity(identity, access) ?: return@put
            val request = try {
                call.receiveBounded(BoardCursorRequest.serializer())
            } catch (_: BodyTooLarge) {
                call.respondError(HttpStatusCode.PayloadTooLarge, "E_SCHEMA", "body is too large")
                return@put
            } catch (_: SerializationException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs scope and seq")
                return@put
            } catch (_: IllegalArgumentException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs scope and seq")
                return@put
            }
            when (val result = service.putCursor(scoped, request.scope, request.seq)) {
                is BoardResult.Ok -> call.respond(HttpStatusCode.NoContent)
                is BoardResult.Failed -> call.respondFailure(result)
            }
        }
    }
}

/**
 * The identity the board routes run as: the token's own grant when no group is
 * named, otherwise the membership grant of the named group. An unknown or
 * foreign group is the same 404 `E_TENANT`.
 */
private suspend fun io.ktor.server.application.ApplicationCall.boardIdentity(
    identity: DeviceIdentity,
    access: GroupAccess,
): DeviceIdentity? {
    val raw = request.queryParameters["group"] ?: return identity
    val canonical = runCatching { UUID.fromString(raw).toString() }.getOrNull()
    if (canonical == null) {
        respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "group must be a uuid")
        return null
    }
    return when (val resolution = access.resolve(identity, canonical)) {
        is GroupResolution.Refused -> {
            respondError(statusFor(resolution.error.code), resolution.error.code, resolution.error.message)
            null
        }

        is GroupResolution.Allowed -> identity.copy(
            groupId = resolution.grant.groupId,
            memberId = resolution.grant.memberId,
        )
    }
}

private fun view(op: BoardOp) = BoardOpView(
    seq = op.seq,
    opId = op.opId,
    fromDevice = op.fromDevice,
    memberId = op.memberId,
    actorPermissions = op.actorPermissions,
    at = Instant.ofEpochMilli(op.createdAt).toString(),
    keyEpoch = op.keyEpoch,
    ct = Base64.getEncoder().encodeToString(op.body),
)

internal suspend fun ApplicationCall.respondFailure(result: BoardResult.Failed) {
    respondError(statusFor(result.error.code), result.error.code, result.error.message)
}
