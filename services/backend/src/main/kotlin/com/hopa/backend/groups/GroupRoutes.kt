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
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable

@Serializable
internal class GroupsResponse(val groups: List<GroupView>)

@Serializable
internal class CreateGroupRequest(
    val name: String,
    val type: String,
    val wrappedKey: String,
)

/**
 * The group API (week 4): the caller account's groups, one group's metadata with
 * the caller's permissions, and creation from a template. The group list is
 * built from the caller's own member rows; a single group is checked through
 * [GroupAccess] before any tenant read. An unknown group and a foreign group
 * answer the same 404 `E_TENANT`.
 */
fun Application.groupRoutes(
    config: ServerConfig,
    service: GroupService = GroupService(config.groups, GroupAccess(config.membership)),
) {
    routing {
        get("/v1/groups") {
            val identity = call.bearerDevice(config) ?: return@get
            call.respond(GroupsResponse(service.list(identity)))
        }

        post("/v1/groups") {
            val identity = call.bearerDevice(config) ?: return@post
            val body = try {
                call.receiveBounded(CreateGroupRequest.serializer())
            } catch (_: BodyTooLarge) {
                call.respondError(HttpStatusCode.PayloadTooLarge, "E_SCHEMA", "body is too large")
                return@post
            } catch (_: SerializationException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs name, type and wrappedKey")
                return@post
            } catch (_: IllegalArgumentException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs name, type and wrappedKey")
                return@post
            }
            val wrapped = decode(body.wrappedKey)
                ?: run {
                    call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "wrappedKey must be base64")
                    return@post
                }
            when (val outcome = service.create(identity, body.name, body.type, wrapped)) {
                is GroupOutcome.Found -> call.respond(HttpStatusCode.Created, outcome.group)
                is GroupOutcome.Refused -> call.respondError(
                    statusFor(outcome.error.code),
                    outcome.error.code,
                    outcome.error.message,
                )
            }
        }

        get("/v1/groups/{id}") {
            val identity = call.bearerDevice(config) ?: return@get
            val groupId = call.parameters["id"].orEmpty()
            if (!isUuid(groupId)) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "group id must be a UUID")
                return@get
            }
            when (val outcome = service.one(identity, groupId)) {
                is GroupOutcome.Found -> call.respond(outcome.group)
                is GroupOutcome.Refused -> call.respondError(
                    statusFor(outcome.error.code),
                    outcome.error.code,
                    outcome.error.message,
                )
            }
        }
    }
}

/** base64 or base64url, padded or not, as the scope-key route accepts wraps. */
private fun decode(value: String): ByteArray? =
    try {
        Base64.getDecoder().decode(value)
    } catch (_: IllegalArgumentException) {
        try {
            Base64.getUrlDecoder().decode(value)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

private fun isUuid(value: String): Boolean =
    runCatching { UUID.fromString(value).toString() == value.lowercase() }.getOrDefault(false)
