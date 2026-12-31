package com.hopa.backend.devices

import com.hopa.backend.pairing.BackendUrls
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * `GET /v1/devices` with the caller's bearer. Both apps need the group's
 * devices to offer a task target, so the call lives here, not in either app.
 *
 * A non-2xx answer, an unreachable server or a body that is not a JSON array is
 * a [DeviceListException] with a stable code. A device without an id is dropped
 * rather than guessed at; an id is the only field the sender cannot do without.
 */
class DeviceListClient(
    private val http: OkHttpClient = defaultHttp(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun list(gatewayUrl: String, accessToken: String): List<GroupDevice> {
        return withContext(dispatcher) {
            val request = Request.Builder()
                .url("${BackendUrls.httpBase(gatewayUrl)}/v1/devices")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            val response = try {
                http.newCall(request).execute()
            } catch (failed: IOException) {
                throw DeviceListException("E_SYNC")
            }
            response.use { answer ->
                val text = answer.body?.string().orEmpty()
                if (!answer.isSuccessful) {
                    throw DeviceListException(codeOf(text, answer.code), answer.code)
                }
                parse(text) ?: throw DeviceListException("E_SCHEMA", answer.code)
            }
        }
    }

    /**
     * `DELETE /v1/devices/{id}` with the caller's bearer. The server answers
     * 204 on success, 404 `E_TENANT` for a device not in this group and 4xx
     * codes with their own body; each failure is a stable [DeviceListException].
     */
    suspend fun revoke(gatewayUrl: String, accessToken: String, deviceId: String) {
        withContext(dispatcher) {
            val request = Request.Builder()
                .url("${BackendUrls.httpBase(gatewayUrl)}/v1/devices/$deviceId")
                .header("Authorization", "Bearer $accessToken")
                .delete()
                .build()
            val response = try {
                http.newCall(request).execute()
            } catch (failed: IOException) {
                throw DeviceListException("E_SYNC")
            }
            response.use { answer ->
                val text = answer.body?.string().orEmpty()
                if (!answer.isSuccessful) {
                    throw DeviceListException(codeOf(text, answer.code), answer.code)
                }
            }
        }
    }

    /** Null for a body that is not an array; ids that are not strings are skipped. */
    private fun parse(text: String): List<GroupDevice>? = runCatching {
        Json.parseToJsonElement(text).jsonArray.mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            val id = entry["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            GroupDevice(
                id = id,
                memberId = entry["memberId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                platform = entry["platform"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                name = entry["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                lastSeenAt = entry["lastSeenAt"]?.jsonPrimitive?.contentOrNull,
                revokedAt = entry["revokedAt"]?.jsonPrimitive?.contentOrNull,
                current = entry["current"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                publicKey = entry["publicKey"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            )
        }
    }.getOrNull()

    /** The server's `{"code": …}` when present, else 401 = auth and anything else = sync. */
    private fun codeOf(text: String, status: Int): String {
        val code = runCatching {
            Json.parseToJsonElement(text).jsonObject["code"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        return code?.takeIf { it.isNotBlank() } ?: if (status == 401) "E_AUTH" else "E_SYNC"
    }

    private companion object {
        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
