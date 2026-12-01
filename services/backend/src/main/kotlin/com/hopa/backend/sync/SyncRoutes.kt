package com.hopa.backend.sync

import com.hopa.backend.ServerConfig
import com.hopa.backend.http.BodyTooLarge
import com.hopa.backend.http.bearerDevice
import com.hopa.backend.http.receiveBounded
import com.hopa.backend.http.respondError
import com.hopa.backend.http.statusFor
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable

/** One op as a device pushes it: the sealed body arrives base64, never as plaintext. */
@Serializable
internal class SyncPushOp(
    val opId: String,
    val kind: String,
    val threadId: String,
    val turnId: String? = null,
    val ct: String,
    val clientAt: Long,
)

@Serializable
internal class SyncPushRequest(val ops: List<SyncPushOp>)

@Serializable
internal class SyncAckView(val opId: String, val seq: Long, val duplicate: Boolean)

@Serializable
internal class SyncPushResponse(val head: Long, val accepted: List<SyncAckView>)

/** One op as a device pulls it: the server-attested actor and the ciphertext. */
@Serializable
internal class SyncOpView(
    val seq: Long,
    val opId: String,
    val kind: String,
    val threadId: String,
    val turnId: String? = null,
    val fromDevice: String,
    val memberId: String,
    val clientAt: Long,
    val at: String,
    val ct: String,
)

@Serializable
internal class SyncOpsResponse(val ops: List<SyncOpView>, val hasMore: Boolean, val head: Long)

/**
 * Sync v0 (issue #32 Phase 2): push a batch of sealed ops, pull the caller's
 * member log after a seq. The household and member always come from the bearer
 * token, never from the wire, and no route ever reads an op body.
 *
 * A push with at least one new op tells the sender's other online devices of
 * the same member (one `sync.changed` for the highest new seq); a batch that is
 * entirely duplicates tells nobody, because the first push already did.
 */
fun Application.syncRoutes(
    config: ServerConfig,
    service: SyncService = SyncService(config.syncStore),
    gateway: SyncGateway = SyncGateway(config.registry, config.traces),
) {
    routing {
        post("/v1/sync/ops") {
            val identity = call.bearerDevice(config) ?: return@post
            val request = try {
                call.receiveBounded(SyncPushRequest.serializer(), SyncService.MAX_BODY_BYTES)
            } catch (_: BodyTooLarge) {
                call.respondError(HttpStatusCode.PayloadTooLarge, "E_SCHEMA", "body is too large")
                return@post
            } catch (_: SerializationException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs ops")
                return@post
            } catch (_: IllegalArgumentException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs ops")
                return@post
            }
            val ops = try {
                request.ops.map(::newOp)
            } catch (_: IllegalArgumentException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "ct is not base64")
                return@post
            }
            when (val result = service.push(identity, ops)) {
                is SyncResult.Ok -> {
                    val fresh = result.value.filter { !it.duplicate }
                    if (fresh.isNotEmpty()) {
                        // One frame per push, not per op: the peer pulls
                        // everything after its cursor anyway.
                        gateway.changed(identity, fresh.maxOf { it.seq })
                    }
                    call.respond(
                        SyncPushResponse(
                            head = service.head(identity),
                            accepted = result.value.map { SyncAckView(it.opId, it.seq, it.duplicate) },
                        ),
                    )
                }

                is SyncResult.Failed -> call.respondFailure(result)
            }
        }

        get("/v1/sync/ops") {
            val identity = call.bearerDevice(config) ?: return@get
            val parameters = call.request.queryParameters
            val after = parameters["after"]?.let { it.toLongOrNull() ?: -1L } ?: 0L
            val limit = when (val raw = parameters["limit"]) {
                null -> null
                else -> raw.toIntOrNull() ?: run {
                    call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "limit must be a number")
                    return@get
                }
            }
            when (val result = service.pull(identity, after, limit)) {
                is SyncResult.Ok -> call.respond(
                    SyncOpsResponse(
                        ops = result.value.ops.map(::view),
                        hasMore = result.value.hasMore,
                        head = result.value.head,
                    ),
                )

                is SyncResult.Failed -> call.respondFailure(result)
            }
        }
    }
}

private fun newOp(op: SyncPushOp) = NewSyncOp(
    opId = op.opId,
    kind = op.kind,
    threadId = op.threadId,
    turnId = op.turnId,
    body = Base64.getDecoder().decode(op.ct),
    clientAt = op.clientAt,
)

private fun view(op: SyncOp) = SyncOpView(
    seq = op.seq,
    opId = op.opId,
    kind = op.kind,
    threadId = op.threadId,
    turnId = op.turnId,
    fromDevice = op.fromDevice,
    memberId = op.memberId,
    clientAt = op.clientAt,
    at = Instant.ofEpochMilli(op.createdAt).toString(),
    ct = Base64.getEncoder().encodeToString(op.body),
)

internal suspend fun ApplicationCall.respondFailure(result: SyncResult.Failed) {
    respondError(statusFor(result.error.code), result.error.code, result.error.message)
}
