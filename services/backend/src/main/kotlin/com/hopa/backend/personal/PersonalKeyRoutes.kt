package com.hopa.backend.personal

import com.hopa.backend.ServerConfig
import com.hopa.backend.http.BodyTooLarge
import com.hopa.backend.http.bearerDevice
import com.hopa.backend.http.receiveBounded
import com.hopa.backend.http.respondError
import com.hopa.backend.http.statusFor
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable

/** This device's personal-key wrap; [wrapperPublicKey] is the X25519 key that made it. */
@Serializable
internal class PersonalKeyView(
    val deviceId: String,
    val wrappedKey: String,
    val wrappedAt: String,
    val wrapperDeviceId: String? = null,
    val wrapperPublicKey: String? = null,
)

@Serializable
internal class PersonalKeyWrapRequest(val deviceId: String, val wrappedKey: String)

@Serializable
internal class PersonalKeyStored(val deviceId: String, val wrapperDeviceId: String? = null)

/**
 * The personal-space key (ADR-0034 §3.13, R28): the first device to find no
 * wrap creates the key and writes a wrap for itself and the account's other
 * devices. The server stores the ciphertext; it never sees the key.
 *
 * The token's group is already the account's personal space after V12.3. The
 * store checks that it is personal and owned by the caller's account, so a
 * shared group can never hold a personal key.
 */
fun Application.personalKeyRoutes(config: ServerConfig, store: PersonalKeyStore = config.personalKeys) {
    routing {
        get("/v1/personal-key-wraps") {
            val identity = call.bearerDevice(config) ?: return@get
            when (val outcome = store.read(identity.groupId, identity.accountId, identity.deviceId)) {
                is PersonalKeyRead.Found -> call.respond(
                    PersonalKeyView(
                        deviceId = outcome.wrap.deviceId,
                        wrappedKey = encode(outcome.wrap.wrappedKey),
                        wrappedAt = outcome.wrap.wrappedAt,
                        wrapperDeviceId = outcome.wrap.wrapperDeviceId,
                        wrapperPublicKey = outcome.wrap.wrapperPublicKey?.let(::encode),
                    ),
                )

                PersonalKeyRead.Missing -> call.respondError(
                    HttpStatusCode.NotFound,
                    "E_KEY",
                    "this device holds no personal key wrap",
                )

                is PersonalKeyRead.Refused -> call.respondError(
                    statusFor(outcome.code),
                    outcome.code,
                    outcome.message,
                )
            }
        }

        post("/v1/personal-key-wraps") {
            val identity = call.bearerDevice(config) ?: return@post
            val body = try {
                call.receiveBounded(PersonalKeyWrapRequest.serializer())
            } catch (_: BodyTooLarge) {
                call.respondError(HttpStatusCode.PayloadTooLarge, "E_SCHEMA", "body is too large")
                return@post
            } catch (_: SerializationException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs deviceId and wrappedKey")
                return@post
            } catch (_: IllegalArgumentException) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "body needs deviceId and wrappedKey")
                return@post
            }
            val deviceId = canonicalUuid(body.deviceId)
            val wrapped = decode(body.wrappedKey)
            when {
                deviceId == null ->
                    call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "deviceId must be a uuid")

                wrapped == null || wrapped.size != WRAP_BYTES ->
                    call.respondError(
                        HttpStatusCode.BadRequest,
                        "E_SCHEMA",
                        "wrappedKey must be $WRAP_BYTES bytes of base64",
                    )

                else -> when (
                    val outcome = store.write(
                        identity.groupId,
                        identity.accountId,
                        identity.deviceId,
                        deviceId,
                        wrapped,
                    )
                ) {
                    is PersonalKeyWrite.Stored -> call.respond(
                        HttpStatusCode.Created,
                        PersonalKeyStored(outcome.deviceId, outcome.wrapperDeviceId),
                    )

                    is PersonalKeyWrite.Refused -> call.respondError(
                        statusFor(outcome.code),
                        outcome.code,
                        outcome.message,
                    )
                }
            }
        }
    }
}

/** The personal-key wrap: IV(12) || key(32) || tag(16). */
private const val WRAP_BYTES = 60

private fun canonicalUuid(value: String): String? =
    runCatching { UUID.fromString(value).toString() }
        .getOrNull()
        ?.takeIf { it == value.lowercase() }

private fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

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
