package com.hopa.backend.board

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.http.BodyTooLarge
import com.hopa.backend.http.bearerDevice
import com.hopa.backend.http.newTraceId
import com.hopa.backend.http.receiveBounded
import com.hopa.backend.http.respondError
import com.hopa.backend.http.statusFor
import com.hopa.backend.members.GroupAccess
import com.hopa.backend.members.GroupGrant
import com.hopa.backend.members.GroupResolution
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable

/** This device's wrap of the scope key at the current epoch, and who wrapped it. */
@Serializable
internal class ScopeKeyView(
    val scope: String,
    val keyEpoch: Int,
    val wrappedKey: String,
    val wrapperDeviceId: String? = null,
    val wrapperPublicKey: String? = null,
)

/**
 * The 404 answer: the standard error fields, plus where the key stands. With
 * no key in the group, [bootstrapEpoch] is the epoch a device creates next
 * (`shared` starts at 0, `private` one above the last used), and [lostEpoch]
 * (when set) is the earlier epoch whose ops no device can read any more: the
 * client must say so.
 */
@Serializable
internal class ScopeKeyMissing(
    val code: String,
    val message: String,
    val retryable: Boolean = false,
    val traceId: String,
    val currentEpoch: Int? = null,
    val bootstrapEpoch: Int? = null,
    val lostEpoch: Int? = null,
)

@Serializable
internal class ScopeKeyWrapRequest(val deviceId: String, val wrappedKey: String, val keyEpoch: Int)

@Serializable
internal class ScopeKeyStored(
    val scope: String,
    val deviceId: String,
    val keyEpoch: Int,
    val bootstrap: Boolean,
    val lostEpoch: Int? = null,
)

/**
 * Scope keys (ADR-0033, ADR-0034): a device reads its own wrap of a scope key,
 * and a device holding the current epoch hands the key to another device in the
 * group, or bootstraps it.
 *
 * `private` follows `board.private` and may name its group with `?group=`;
 * without it the token's group is used. `shared` must name its group with
 * `?group=`. Both names are membership-checked with the same `E_TENANT` as
 * every other group route; the family group key is the old household key at
 * epoch 0.
 *
 * The private scope must name the group whose board it protects after V12.3:
 * the token now names the personal space, and a member's device may live there
 * while the private wrap lives in a shared group (R37).
 *
 * The server stores 60-byte wraps it cannot open; which public key a wrap is
 * for was verified on the devices (D16), never here.
 */
fun Application.scopeKeyRoutes(
    config: ServerConfig,
    store: BoardStore = config.boardStore,
    access: GroupAccess = GroupAccess(config.membership),
) {
    routing {
        get("/v1/scope-keys/{scope}") {
            val identity = call.bearerDevice(config) ?: return@get
            val scope = call.scopeName() ?: return@get
            val grant = call.scopeGrant(identity, scope, access) ?: return@get
            val wrap = store.scopeKeyWrap(grant.groupId, identity.deviceId, scope)
            if (wrap != null) {
                call.respond(
                    ScopeKeyView(
                        scope = scope,
                        keyEpoch = wrap.keyEpoch,
                        wrappedKey = encode(wrap.wrappedKey),
                        wrapperDeviceId = wrap.wrapperDeviceId,
                        wrapperPublicKey = wrap.wrapperPublicKey?.let(::encode),
                    ),
                )
                return@get
            }
            val state = store.scopeKeyState(grant.groupId, scope)
            call.respond(
                HttpStatusCode.NotFound,
                ScopeKeyMissing(
                    code = "E_SCOPE",
                    message = if (state.currentEpoch == null) {
                        "no device holds a key for scope $scope"
                    } else {
                        "this device holds no current key for scope $scope"
                    },
                    traceId = newTraceId(),
                    currentEpoch = state.currentEpoch,
                    bootstrapEpoch = state.bootstrapEpoch,
                    lostEpoch = state.lostEpoch,
                ),
            )
        }

        post("/v1/scope-keys/{scope}") {
            val identity = call.bearerDevice(config) ?: return@post
            val scope = call.scopeName() ?: return@post
            val grant = call.scopeGrant(identity, scope, access) ?: return@post
            val body = try {
                call.receiveBounded(ScopeKeyWrapRequest.serializer())
            } catch (_: BodyTooLarge) {
                call.respondError(HttpStatusCode.PayloadTooLarge, "E_SCHEMA", "body is too large")
                return@post
            } catch (_: SerializationException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs deviceId, wrappedKey and keyEpoch")
                return@post
            } catch (_: IllegalArgumentException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs deviceId, wrappedKey and keyEpoch")
                return@post
            }
            val deviceId = canonicalUuid(body.deviceId)
            val wrapped = decode(body.wrappedKey)
            when {
                deviceId == null ->
                    call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "deviceId must be a uuid")

                wrapped == null || wrapped.size != WRAP_BYTES ->
                    call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "wrappedKey must be $WRAP_BYTES bytes of base64")

                body.keyEpoch < 0 || (scope == BoardScopes.PRIVATE && body.keyEpoch < 1) ->
                    call.respondError(
                        HttpStatusCode.BadRequest,
                        "E_SCHEMA",
                        if (scope == BoardScopes.PRIVATE) "keyEpoch must be positive" else "keyEpoch must not be negative",
                    )

                else -> {
                    val request = WrapRequest(scope, identity.deviceId, deviceId, body.keyEpoch, wrapped)
                    when (val outcome = store.writeWrap(grant.groupId, request)) {
                        is WrapOutcome.Stored -> call.respond(
                            HttpStatusCode.Created,
                            ScopeKeyStored(scope, deviceId, outcome.keyEpoch, outcome.bootstrap, outcome.lostEpoch),
                        )

                        is WrapOutcome.Refused -> call.respondError(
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

/** The KeyWrap device blob: IV(12) || key(32) || tag(16). */
private const val WRAP_BYTES = 60

/** The scope named in the path: both scopes have a key now (ADR-0034). */
private suspend fun ApplicationCall.scopeName(): String? {
    val scope = parameters["scope"]
    if (scope !in BoardScopes.ALL) {
        respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "scope must be private or shared")
        return null
    }
    return scope
}

/**
 * The group the scope's wraps live in. `shared` must name it; `private` may
 * name it and otherwise uses the token's group. A named group is checked against
 * the caller's membership before any tenant read, so a device living in its
 * personal group can reach the private board of a shared group it belongs to.
 */
private suspend fun ApplicationCall.scopeGrant(
    identity: DeviceIdentity,
    scope: String,
    access: GroupAccess,
): GroupGrant? {
    val group = request.queryParameters["group"]
    val requested = if (group == null) {
        if (scope == BoardScopes.SHARED) {
            respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "the shared scope needs ?group=")
            return null
        }
        null
    } else {
        if (canonicalUuid(group) == null) {
            respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "group must be a uuid")
            return null
        }
        group
    }
    return when (val resolution = access.resolve(identity, requested)) {
        is GroupResolution.Refused -> {
            respondError(statusFor(resolution.error.code), resolution.error.code, resolution.error.message)
            null
        }

        is GroupResolution.Allowed -> resolution.grant
    }
}

private fun canonicalUuid(value: String): String? =
    runCatching { UUID.fromString(value).toString() }
        .getOrNull()
        ?.takeIf { it == value.lowercase() }

private fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

/** base64 or base64url, padded or not, as the pairing routes accept wraps. */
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
