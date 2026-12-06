package com.hopa.backend.members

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
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import java.util.UUID
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable

@Serializable
internal class MembersResponse(val selfMemberId: String, val members: List<GroupMember>)

@Serializable
internal class PermissionsRequest(val grants: List<MemberGrant>)

/**
 * The group's members and their permissions (V7, V12.5). Any live member of the
 * named group reads the list; presence is visible only to a member holding
 * `presence.see`. Only a member holding `group.manage` sets another member's
 * permissions.
 *
 * The group comes from the path and is membership-checked through
 * [GroupAccess] before any tenant read, so an unknown group and a foreign group
 * answer the same 404 `E_TENANT`.
 */
fun Application.memberRoutes(
    config: ServerConfig,
    service: MemberService = MemberService(config.members, config.registry),
    access: GroupAccess = GroupAccess(config.membership),
) {
    routing {
        get("/v1/groups/{id}/members") {
            val identity = call.bearerDevice(config) ?: return@get
            val groupId = call.parameters["id"].orEmpty()
            if (!isUuid(groupId)) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "group id must be a UUID")
                return@get
            }
            when (val resolution = access.resolve(identity, groupId)) {
                is GroupResolution.Refused -> call.respondResolution(resolution)
                is GroupResolution.Allowed -> {
                    val roster = service.roster(resolution.grant)
                    call.respond(MembersResponse(roster.selfMemberId, roster.members))
                }
            }
        }

        put("/v1/groups/{id}/members/{memberId}/permissions") {
            val identity = call.bearerDevice(config) ?: return@put
            val groupId = call.parameters["id"].orEmpty()
            val memberId = call.parameters["memberId"].orEmpty()
            if (!isUuid(groupId)) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "group id must be a UUID")
                return@put
            }
            val body = try {
                call.receiveBounded(PermissionsRequest.serializer())
            } catch (_: BodyTooLarge) {
                call.respondError(HttpStatusCode.PayloadTooLarge, "E_SCHEMA", "body is too large")
                return@put
            } catch (_: SerializationException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs grants")
                return@put
            } catch (_: IllegalArgumentException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs grants")
                return@put
            }
            when (val resolution = access.resolve(identity, groupId)) {
                is GroupResolution.Refused -> call.respondResolution(resolution)
                is GroupResolution.Allowed -> {
                    when (val outcome = service.change(resolution.grant, memberId, body.grants)) {
                        is PermissionOutcome.Changed -> call.respond(outcome.member)
                        is PermissionOutcome.Refused -> call.respondError(
                            statusFor(outcome.error.code),
                            outcome.error.code,
                            outcome.error.message,
                        )
                    }
                }
            }
        }
    }
}

private suspend fun ApplicationCall.respondResolution(resolution: GroupResolution.Refused) {
    respondError(statusFor(resolution.error.code), resolution.error.code, resolution.error.message)
}

private fun isUuid(value: String): Boolean =
    runCatching { UUID.fromString(value).toString() == value.lowercase() }.getOrDefault(false)
