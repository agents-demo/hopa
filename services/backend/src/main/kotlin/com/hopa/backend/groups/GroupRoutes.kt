package com.hopa.backend.groups

import com.hopa.backend.ServerConfig
import com.hopa.backend.http.bearerDevice
import com.hopa.backend.http.respondError
import com.hopa.backend.http.statusFor
import com.hopa.backend.members.GroupAccess
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
internal class GroupsResponse(val groups: List<GroupView>)

/**
 * The group read API (week 4): the caller account's groups and one group's
 * metadata with the caller's permissions. The group list is built from the
 * caller's own member rows; a single group is checked through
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

private fun isUuid(value: String): Boolean =
    runCatching { UUID.fromString(value).toString() == value.lowercase() }.getOrDefault(false)
