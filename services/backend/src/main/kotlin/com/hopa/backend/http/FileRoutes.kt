package com.hopa.backend.http

import com.hopa.backend.ServerConfig
import com.hopa.backend.admin.UUID_PATTERN
import com.hopa.backend.files.FILE_MAX_BYTES
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.request.contentType
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.util.UUID
import kotlinx.serialization.Serializable

/** The upload answer: the stored file's id and its expiry as epoch millis. */
@Serializable
data class FileUploadResponse(val id: String, val expiresAt: Long)

/**
 * The two file routes (#32): store ciphertext and hand it back, scoped to the
 * bearer's household. Bodies are opaque — no route reads a name, a hash or a
 * plaintext byte, and the household and member always come from the token.
 */
fun Application.fileRoutes(config: ServerConfig) {
    val store = config.blobStore ?: return

    routing {
        post("/v1/files") {
            val identity = call.bearerDevice(config) ?: return@post

            if (!call.request.contentType().match(ContentType.Application.OctetStream)) {
                call.respondError(
                    HttpStatusCode.UnsupportedMediaType,
                    "E_SCHEMA",
                    "content type must be application/octet-stream",
                )
                return@post
            }

            val bytes = try {
                call.receiveBytesBounded(FILE_MAX_BYTES)
            } catch (_: BodyTooLarge) {
                call.respondError(HttpStatusCode.PayloadTooLarge, "E_SCHEMA", "body is too large")
                return@post
            }

            if (bytes.isEmpty()) {
                call.respondError(HttpStatusCode.BadRequest, "E_SCHEMA", "file must not be empty")
                return@post
            }

            val now = System.currentTimeMillis()
            // The sweep is best-effort: a stale row must never fail an upload.
            runCatching { store.sweepExpired(identity.householdId, now) }

            val stored = store.put(identity.householdId, identity.memberId, bytes, now)
            call.respond(FileUploadResponse(stored.id, stored.expiresAt))
        }

        get("/v1/files/{id}") {
            val identity = call.bearerDevice(config) ?: return@get

            val raw = call.parameters["id"].orEmpty()
            val fileId = if (UUID_PATTERN.matches(raw)) UUID.fromString(raw).toString() else null
            if (fileId == null) {
                call.respondError(HttpStatusCode.NotFound, "E_TENANT", "unknown file")
                return@get
            }

            val bytes = store.open(identity.householdId, fileId)
            if (bytes == null) {
                // The same answer as another household's or an expired file:
                // existence is not something a caller may probe.
                call.respondError(HttpStatusCode.NotFound, "E_TENANT", "unknown file")
                return@get
            }
            call.respondBytes(bytes, ContentType.Application.OctetStream)
        }
    }
}
