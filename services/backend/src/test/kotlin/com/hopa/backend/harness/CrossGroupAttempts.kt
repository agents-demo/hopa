package com.hopa.backend.harness

import com.hopa.backend.protocol.Envelope
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import java.util.Base64
import java.util.UUID
import kotlin.random.Random
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One foreign space a caller tries to reach: both ids and rows that must stay hidden. */
data class CrossGroupTarget(
    val label: String,
    val groupId: String,
    val memberId: String,
    val deviceId: String,
    val taskId: String,
    val opId: String,
    val traceId: String,
    val fileId: String,
)

/** Status and body of a refused attempt, whichever transport answered it. */
data class AttemptAnswer(val status: Int, val code: String?, val body: String)

/**
 * Every group-scoped HTTP route and every client-originated gateway frame that
 * could name another space, as one reusable list. A boundary test runs each
 * attempt against a foreign group and a foreign personal space; a passing
 * attempt would return 2xx or a frame without `error(E_TENANT)`.
 *
 * The helper reads the response once and keeps it, so an assertion failure can
 * quote the answer. It uses the real HTTP client and the real [FakeDevice]
 * socket, never a store call.
 */
class CrossGroupAttempts(
    private val client: HttpClient,
    private val token: String,
    private val socket: FakeDevice,
    private val callerDeviceId: String,
) {
    val all: List<Attempt> = listOf(
        attempt("GET /v1/groups/{id}") { target ->
            client.get("/v1/groups/${target.groupId}") { auth() }.answer()
        },
        attempt("GET /v1/groups/{id}/members") { target ->
            client.get("/v1/groups/${target.groupId}/members") { auth() }.answer()
        },
        attempt("PUT /v1/groups/{id}/members/{memberId}/permissions") { target ->
            client.put("/v1/groups/${target.groupId}/members/${target.memberId}/permissions") {
                auth()
                contentType(ContentType.Application.Json)
                setBody("""{"grants":[]}""")
            }.answer()
        },
        attempt("POST /v1/groups/{id}/invites") { target ->
            client.post("/v1/groups/${target.groupId}/invites") {
                auth()
                contentType(ContentType.Application.Json)
                setBody("""{"kind":"member"}""")
            }.answer()
        },
        attempt("GET /v1/groups/{id}/invites") { target ->
            client.get("/v1/groups/${target.groupId}/invites") { auth() }.answer()
        },
        attempt("GET /v1/board/ops?group=") { target ->
            client.get("/v1/board/ops?scope=shared&group=${target.groupId}") { auth() }.answer()
        },
        attempt("GET /v1/board/head?group=") { target ->
            client.get("/v1/board/head?group=${target.groupId}") { auth() }.answer()
        },
        attempt("PUT /v1/board/cursor?group=") { target ->
            client.put("/v1/board/cursor?group=${target.groupId}") {
                auth()
                contentType(ContentType.Application.Json)
                setBody("""{"scope":"shared","seq":1}""")
            }.answer()
        },
        attempt("GET /v1/scope-keys/private?group=") { target ->
            client.get("/v1/scope-keys/private?group=${target.groupId}") { auth() }.answer()
        },
        attempt("GET /v1/scope-keys/shared?group=") { target ->
            client.get("/v1/scope-keys/shared?group=${target.groupId}") { auth() }.answer()
        },
        attempt("POST /v1/scope-keys/private?group=") { target ->
            client.post("/v1/scope-keys/private?group=${target.groupId}") {
                auth()
                contentType(ContentType.Application.Json)
                setBody(wrapBody(target.deviceId))
            }.answer()
        },
        attempt("POST /v1/scope-keys/shared?group=") { target ->
            client.post("/v1/scope-keys/shared?group=${target.groupId}") {
                auth()
                contentType(ContentType.Application.Json)
                setBody(wrapBody(target.deviceId, epoch = 0))
            }.answer()
        },
        attempt("POST /v1/personal-key-wraps (foreign device)") { target ->
            client.post("/v1/personal-key-wraps") {
                auth()
                contentType(ContentType.Application.Json)
                setBody("""{"deviceId":"${target.deviceId}","wrappedKey":"${bytes(60)}"}""")
            }.answer()
        },
        attempt("GET /v1/files/{id}") { target ->
            client.get("/v1/files/${target.fileId}") { auth() }.answer()
        },
        attempt("GET /v1/traces/{traceId}") { target ->
            client.get("/v1/traces/${target.traceId}") { auth() }.answer()
        },
        attempt("DELETE /v1/devices/{id}") { target ->
            client.delete("/v1/devices/${target.deviceId}") { auth() }.answer()
        },
        frame("device.hello + groupId") { target -> hello(target) },
        frame("ping + groupId") { target ->
            envelope("ping", target, body = buildJsonObject { })
        },
        frame("task.create + groupId") { target ->
            envelope(
                "task.create",
                target,
                to = target.deviceId,
                body = buildJsonObject { put("goal", "open settings") },
            )
        },
        frame("task.needs_approval + groupId") { target ->
            envelope(
                "task.needs_approval",
                target,
                to = target.deviceId,
                body = buildJsonObject { put("goal", "buy milk") },
            )
        },
        frame("task.ack + groupId") { target -> taskFrame("task.ack", target) },
        frame("task.progress + groupId") { target -> taskFrame("task.progress", target) },
        frame("task.result + groupId") { target -> taskFrame("task.result", target) },
        frame("task.error + groupId") { target -> taskFrame("task.error", target) },
        frame("task.cancel + groupId") { target -> taskFrame("task.cancel", target) },
        frame("board.op + groupId") { target ->
            envelope(
                "board.op",
                target,
                body = buildJsonObject {
                    put("scope", "shared")
                    put("ct", Base64.getEncoder().encodeToString(Random.nextBytes(64)))
                    put("keyEpoch", 0)
                },
            )
        },
    )

    private fun HttpRequestBuilder.auth() {
        header("Authorization", "Bearer $token")
    }

    private fun attempt(label: String, run: suspend (CrossGroupTarget) -> AttemptAnswer): Attempt =
        Attempt(label) { target ->
            val started = System.nanoTime()
            val answer = run(target)
            answer.copy(body = "${answer.body} [${label}, ${(System.nanoTime() - started) / 1_000_000} ms]")
        }

    private fun frame(label: String, build: (CrossGroupTarget) -> Envelope): Attempt =
        Attempt(label) { target ->
            socket.send(build(target))
            val error = socket.expect("error")
            val code = error.bodyString("code")
            AttemptAnswer(
                status = if (code == "E_TENANT") 404 else 200,
                code = code,
                body = "$label -> ${error.body}",
            )
        }

    private fun hello(target: CrossGroupTarget): Envelope = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = "device.hello",
        ts = 1,
        from = callerDeviceId,
        groupId = target.groupId,
        body = buildJsonObject {
            put("platform", "android")
            put("name", "Pixel")
        },
    )

    private fun taskFrame(type: String, target: CrossGroupTarget): Envelope = envelope(
        type,
        target,
        to = target.deviceId,
        task = target.taskId,
        body = buildJsonObject { put("note", type) },
    )

    private fun envelope(
        type: String,
        target: CrossGroupTarget,
        to: String? = null,
        task: String? = null,
        body: kotlinx.serialization.json.JsonObject,
    ): Envelope = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = type,
        ts = 1,
        from = callerDeviceId,
        to = to,
        task = task,
        groupId = target.groupId,
        body = body,
    )

    private fun wrapBody(targetDevice: String, epoch: Int = 1): String =
        """{"deviceId":"$targetDevice","wrappedKey":"${bytes(60)}","keyEpoch":$epoch}"""

    private fun bytes(count: Int): String =
        Base64.getEncoder().encodeToString(Random.nextBytes(count))

    private suspend fun HttpResponse.answer(): AttemptAnswer {
        val body = bodyAsText()
        val code = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(body)
                .let { it as? kotlinx.serialization.json.JsonObject }
                ?.get("code")
                ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
                ?.content
        }.getOrNull()
        return AttemptAnswer(status.value, code, body)
    }

    class Attempt(val label: String, val run: suspend (CrossGroupTarget) -> AttemptAnswer)
}
