package com.hopa.backend.sync.client

import com.hopa.contracts.json.HopaJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * [SyncHttp] over OkHttp: `POST /v1/sync/ops` and `GET /v1/sync/ops?after=&limit=`
 * with the caller's bearer. It moves base64 ciphertext only; it never opens a
 * payload.
 */
class OkHttpSyncHttp(
    private val client: OkHttpClient = defaultClient(),
) : SyncHttp {
    override suspend fun push(token: String, baseUrl: String, ops: List<SealedOp>): PushAnswer {
        val request = Request.Builder()
            .url(url(baseUrl, SYNC_PATH))
            .header("Authorization", "Bearer $token")
            .post(pushBody(ops).toRequestBody(json))
            .build()
        return withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw failure(response)
                parsePush(response.body?.string().orEmpty())
            }
        }
    }

    override suspend fun pull(token: String, baseUrl: String, after: Long, limit: Int): PullAnswer {
        val request = Request.Builder()
            .url(url(baseUrl, "$SYNC_PATH?after=$after&limit=$limit"))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw failure(response)
                parsePull(response.body?.string().orEmpty())
            }
        }
    }

    private fun url(baseUrl: String, path: String): String = baseUrl.trimEnd('/') + path

    private fun pushBody(ops: List<SealedOp>): String = buildJsonObject {
        put(
            "ops",
            JsonArray(
                ops.map { op ->
                    buildJsonObject {
                        put("opId", op.opId)
                        put("kind", op.kind.wire)
                        put("threadId", op.threadId)
                        op.turnId?.let { put("turnId", it) }
                        put("ct", op.ct)
                        put("clientAt", op.clientAt)
                    }
                },
            ),
        )
    }.toString()

    private fun parsePush(text: String): PushAnswer {
        val root = HopaJson.element.parseToJsonElement(text).jsonObject
        return PushAnswer(
            head = root.getValue("head").jsonPrimitive.long,
            accepted = root.getValue("accepted").jsonArray.map { element ->
                val ack = element.jsonObject
                PushAck(
                    opId = ack.getValue("opId").jsonPrimitive.content,
                    seq = ack.getValue("seq").jsonPrimitive.long,
                    duplicate = ack.getValue("duplicate").jsonPrimitive.boolean,
                )
            },
        )
    }

    private fun parsePull(text: String): PullAnswer {
        val root = HopaJson.element.parseToJsonElement(text).jsonObject
        return PullAnswer(
            ops = root.getValue("ops").jsonArray.map(::parseOp),
            hasMore = root.getValue("hasMore").jsonPrimitive.boolean,
            head = root.getValue("head").jsonPrimitive.long,
        )
    }

    private fun parseOp(element: JsonElement): RemoteSyncOp {
        val op = element.jsonObject
        return RemoteSyncOp(
            seq = op.getValue("seq").jsonPrimitive.long,
            opId = op.getValue("opId").jsonPrimitive.content,
            kind = SyncKind.fromWire(op.getValue("kind").jsonPrimitive.content),
            threadId = op.getValue("threadId").jsonPrimitive.content,
            turnId = op["turnId"]?.jsonPrimitive?.contentOrNull,
            fromDevice = op.getValue("fromDevice").jsonPrimitive.content,
            memberId = op.getValue("memberId").jsonPrimitive.content,
            clientAt = op.getValue("clientAt").jsonPrimitive.long,
            at = op.getValue("at").jsonPrimitive.content,
            ciphertext = Base64.getDecoder().decode(op.getValue("ct").jsonPrimitive.content),
        )
    }

    private fun failure(response: Response): SyncHttpException {
        val error = runCatching {
            HopaJson.element.parseToJsonElement(response.body?.string().orEmpty())
                .jsonObject.getValue("error").jsonObject
        }.getOrNull()
        return SyncHttpException(
            code = error?.get("code")?.jsonPrimitive?.contentOrNull,
            message = error?.get("message")?.jsonPrimitive?.contentOrNull ?: DEFAULT_FAILURE,
            status = response.code,
        )
    }

    companion object {
        private const val SYNC_PATH = "/v1/sync/ops"
        private const val DEFAULT_FAILURE = "sync call failed"
        private val json = "application/json".toMediaType()

        /** The production client: a 10 s call timeout, so a sync pass cannot hang forever. */
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
