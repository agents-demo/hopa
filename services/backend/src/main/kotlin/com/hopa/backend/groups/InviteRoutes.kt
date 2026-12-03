package com.hopa.backend.groups

import com.hopa.backend.ServerConfig
import com.hopa.backend.http.BodyTooLarge
import com.hopa.backend.http.bearerDevice
import com.hopa.backend.http.receiveBounded
import com.hopa.backend.http.respondError
import com.hopa.backend.http.statusFor
import com.hopa.backend.members.GroupAccess
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.request.contentLength
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.util.UUID
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable

@Serializable
internal class InvitesResponse(val invites: List<InviteView>)

@Serializable
internal class CreateInviteRequest(val kind: String)

@Serializable
internal class AcceptInviteRequest(val displayName: String? = null)

/**
 * Invites (week 4, V12.6): a manager creates one from the group template's
 * kinds, every manager reads state only, and any signed-in account accepts a
 * secret once. The group routes are membership-checked before any tenant read;
 * the accept route has no group in the path and finds the invite by its hash.
 */
fun Application.inviteRoutes(
    config: ServerConfig,
    service: InviteService = InviteService(
        store = config.invites,
        groups = config.groups,
        members = config.members,
        access = GroupAccess(config.membership),
    ),
) {
    routing {
        post("/v1/groups/{id}/invites") {
            val identity = call.bearerDevice(config) ?: return@post
            val groupId = call.parameters["id"].orEmpty()
            if (!isUuid(groupId)) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "group id must be a UUID")
                return@post
            }
            val body = try {
                call.receiveBounded(CreateInviteRequest.serializer())
            } catch (_: BodyTooLarge) {
                call.respondError(HttpStatusCode.PayloadTooLarge, "E_SCHEMA", "body is too large")
                return@post
            } catch (_: SerializationException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs kind")
                return@post
            } catch (_: IllegalArgumentException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs kind")
                return@post
            }
            when (val outcome = service.create(identity, groupId, body.kind)) {
                is InviteOutcome.Created -> call.respond(HttpStatusCode.Created, outcome.invite)
                is InviteOutcome.Refused -> call.refuse(outcome)
                else -> call.respondError(HttpStatusCode.InternalServerError, "E_UNSUPPORTED", "unexpected invite outcome")
            }
        }

        get("/v1/groups/{id}/invites") {
            val identity = call.bearerDevice(config) ?: return@get
            val groupId = call.parameters["id"].orEmpty()
            if (!isUuid(groupId)) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "group id must be a UUID")
                return@get
            }
            when (val outcome = service.list(identity, groupId)) {
                is InviteOutcome.Listed -> call.respond(InvitesResponse(outcome.invites))
                is InviteOutcome.Refused -> call.refuse(outcome)
                else -> call.respondError(HttpStatusCode.InternalServerError, "E_UNSUPPORTED", "unexpected invite outcome")
            }
        }

        post("/v1/invites/{secret}/accept") {
            val identity = call.bearerDevice(config) ?: return@post
            val secret = call.parameters["secret"].orEmpty()
            val body = try {
                if (call.request.contentLength() == 0L) {
                    AcceptInviteRequest()
                } else {
                    call.receiveBounded(AcceptInviteRequest.serializer())
                }
            } catch (_: BodyTooLarge) {
                call.respondError(HttpStatusCode.PayloadTooLarge, "E_SCHEMA", "body is too large")
                return@post
            } catch (_: SerializationException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body must be an object")
                return@post
            } catch (_: IllegalArgumentException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body must be an object")
                return@post
            }
            when (val outcome = service.accept(identity, secret, body.displayName)) {
                is InviteOutcome.Accepted -> call.respond(outcome.accepted)
                is InviteOutcome.Refused -> call.refuse(outcome)
                else -> call.respondError(HttpStatusCode.InternalServerError, "E_UNSUPPORTED", "unexpected invite outcome")
            }
        }
    }
}

private suspend fun io.ktor.server.application.ApplicationCall.refuse(outcome: InviteOutcome.Refused) {
    respondError(statusFor(outcome.error.code), outcome.error.code, outcome.error.message)
}

private fun isUuid(value: String): Boolean =
    runCatching { UUID.fromString(value).toString() == value.lowercase() }.getOrDefault(false)
