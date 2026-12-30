package com.hopa.backend.identity

import com.hopa.backend.ServerConfig
import com.hopa.backend.http.BodyTooLarge
import com.hopa.backend.http.receiveBounded
import com.hopa.backend.http.respondError
import com.hopa.backend.pairing.remoteAddress
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.post
import io.ktor.server.routing.routing

/**
 * POST /v1/session/exchange: always registered so standalone mode answers a
 * uniform 404 E_AUTH_MODE; digitalmate mode verifies and exchanges the assertion.
 */
fun Application.exchangeRoutes(config: ServerConfig) {
    routing {
        post("/v1/session/exchange") {
            if (config.authMode != AuthMode.DIGITALMATE) {
                call.respondError(HttpStatusCode.NotFound, "E_AUTH_MODE", AUTH_MODE_MESSAGE)
                return@post
            }
            val service = config.exchange
            if (service == null) {
                call.respondError(
                    HttpStatusCode.ServiceUnavailable,
                    "E_UNSUPPORTED",
                    "DigitalMate sign-in is not configured on this deployment",
                )
                return@post
            }
            val request = try {
                call.receiveBounded(ExchangeRequest.serializer())
            } catch (_: BodyTooLarge) {
                call.respondError(
                    HttpStatusCode.PayloadTooLarge,
                    "E_SCHEMA",
                    "request body is larger than 64 KiB",
                )
                return@post
            } catch (_: Exception) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "invalid JSON body")
                return@post
            }
            when (val outcome = service.exchange(request, remoteAddress(call))) {
                is ExchangeOutcome.Ok -> call.respond(HttpStatusCode.OK, outcome.value)
                is ExchangeOutcome.Refused -> {
                    val status = when (outcome.code) {
                        "E_AUTH" -> HttpStatusCode.Unauthorized
                        "E_AUTH_MODE" -> HttpStatusCode.NotFound
                        "E_FIRST_DEVICE" -> HttpStatusCode.Conflict
                        "E_RATE" -> HttpStatusCode.TooManyRequests
                        else -> HttpStatusCode.BadRequest
                    }
                    call.respondError(status, outcome.code, outcome.message, outcome.retryable)
                }
            }
        }
    }
}
