package com.hopa.backend.crypto

import com.hopa.backend.pairing.BackendUrls
import com.hopa.contracts.json.HopaJson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

/** This device's personal-key wrap; [wrappedKey] is IV(12) || key(32) || tag(16). */
data class PersonalKeyWrap(
    val deviceId: String,
    val wrappedKey: ByteArray,
    val wrappedAt: String,
    val wrapperDeviceId: String?,
    val wrapperPublicKey: ByteArray?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PersonalKeyWrap) return false
        return deviceId == other.deviceId &&
            wrappedKey.contentEquals(other.wrappedKey) &&
            wrappedAt == other.wrappedAt &&
            wrapperDeviceId == other.wrapperDeviceId &&
            wrapperPublicKey.sameBytesAs(other.wrapperPublicKey)
    }

    override fun hashCode(): Int {
        var result = deviceId.hashCode()
        result = 31 * result + wrappedKey.contentHashCode()
        result = 31 * result + wrappedAt.hashCode()
        result = 31 * result + (wrapperDeviceId?.hashCode() ?: 0)
        result = 31 * result + (wrapperPublicKey?.contentHashCode() ?: 0)
        return result
    }

    override fun toString(): String = "PersonalKeyWrap(deviceId=$deviceId, wrappedKey=<redacted>, " +
        "wrappedAt=$wrappedAt, wrapperDeviceId=$wrapperDeviceId, " +
        "wrapperPublicKey=${if (wrapperPublicKey == null) "null" else "<redacted>"})"
}

private fun ByteArray?.sameBytesAs(other: ByteArray?): Boolean =
    if (this == null) other == null else other != null && contentEquals(other)

/** The backend's answer to storing a wrap; the stored ciphertext is never echoed back. */
data class StoredPersonalKeyWrap(
    val deviceId: String,
    val wrapperDeviceId: String?,
) {
    override fun toString(): String = "StoredPersonalKeyWrap(deviceId=$deviceId, wrapperDeviceId=$wrapperDeviceId)"
}

/** A refused or unreadable key-wrap call, with the server's stable code and retry hint. */
class KeyWrapException(
    val code: String,
    val status: Int,
    val retryable: Boolean = false,
    message: String = code,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * `GET`/`POST /v1/personal-key-wraps` with the caller's bearer. A device with
 * no wrap yet answers 404 `E_KEY`, which is the normal wait and reads as null.
 * Tokens, key bytes and raw response bodies never reach an error message.
 */
class KeyWrapClient(
    gatewayUrl: String,
    private val http: OkHttpClient = OkHttpClient(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val base = BackendUrls.httpBase(gatewayUrl)

    suspend fun read(accessToken: String): PersonalKeyWrap? = withContext(dispatcher) {
        val request = Request.Builder()
            .url(base + PATH)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val response = call(request)
        response.use { answer ->
            val text = readBody(answer)
            if (answer.code == 404 && errorOf(text).code == "E_KEY") return@withContext null
            if (!answer.isSuccessful) throw refusal(answer.code, text, listOf(accessToken))
            parseWrap(text) ?: throw schemaFailure(answer.code)
        }
    }

    suspend fun store(accessToken: String, deviceId: String, wrappedKey: ByteArray): StoredPersonalKeyWrap {
        require(wrappedKey.size == WRAP_BYTES) { "wrappedKey must be $WRAP_BYTES bytes" }
        val body = buildJsonObject {
            put("deviceId", deviceId)
            put("wrappedKey", encodeKey(wrappedKey))
        }
        val secrets = listOf(accessToken) + keyEncodings(wrappedKey)
        return withContext(dispatcher) {
            val request = Request.Builder()
                .url(base + PATH)
                .header("Authorization", "Bearer $accessToken")
                .post(body.toString().toRequestBody(JSON))
                .build()
            val response = call(request)
            response.use { answer ->
                val text = readBody(answer)
                if (!answer.isSuccessful) throw refusal(answer.code, text, secrets)
                parseStored(text) ?: throw schemaFailure(answer.code)
            }
        }
    }

    private fun call(request: Request): Response = try {
        http.newBuilder()
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
            .newCall(request)
            .execute()
    } catch (error: IOException) {
        throw unavailable(error)
    }

    private fun readBody(answer: Response): String = try {
        answer.body?.string().orEmpty()
    } catch (error: IOException) {
        throw unavailable(error)
    }

    private fun refusal(status: Int, text: String, secrets: List<String>): KeyWrapException {
        val error = errorOf(text)
        val retryable = error.retryable ?: (status == 429 || status >= 500)
        val code = error.code ?: fallbackCode(status)
        val message = if (error.code != null) {
            "key wrap refused: $code ${scrub(error.message.orEmpty(), secrets)}".trim()
        } else {
            "key wrap refused: $code"
        }
        return KeyWrapException(code, status, retryable, message)
    }

    private fun fallbackCode(status: Int): String = when (status) {
        401 -> "E_AUTH"
        400, 404, 413 -> "E_SCHEMA"
        429 -> "E_RATE"
        in 500..599 -> "E_UNAVAILABLE"
        else -> "E_SCHEMA"
    }

    private fun parseWrap(text: String): PersonalKeyWrap? {
        val payload = runCatching { HopaJson.element.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val deviceId = payload.requiredString("deviceId") ?: return null
        val wrappedAt = payload.requiredString("wrappedAt") ?: return null
        val encodedKey = payload.requiredString("wrappedKey") ?: return null
        val wrappedKey = decodeBase64(encodedKey)?.takeIf { it.size == WRAP_BYTES } ?: return null
        val wrapperDeviceId = when (val value = payload["wrapperDeviceId"]) {
            null -> null
            is JsonNull -> null
            is JsonPrimitive -> {
                if (!value.isString) return null
                val valueText = value.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                valueText
            }
            else -> return null
        }
        val wrapperPublicKey = when (val value = payload["wrapperPublicKey"]) {
            null -> null
            is JsonNull -> null
            is JsonPrimitive -> {
                if (!value.isString) return null
                val encoded = value.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                decodeBase64(encoded)?.takeIf { it.size == X25519_BYTES } ?: return null
            }
            else -> return null
        }
        return PersonalKeyWrap(deviceId, wrappedKey, wrappedAt, wrapperDeviceId, wrapperPublicKey)
    }

    private fun parseStored(text: String): StoredPersonalKeyWrap? {
        val payload = runCatching { HopaJson.element.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val deviceId = payload.requiredString("deviceId") ?: return null
        val wrapperDeviceId = when (val value = payload["wrapperDeviceId"]) {
            null -> null
            is JsonNull -> null
            is JsonPrimitive -> {
                if (!value.isString) return null
                val valueText = value.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                valueText
            }
            else -> return null
        }
        return StoredPersonalKeyWrap(deviceId, wrapperDeviceId)
    }

    private fun errorOf(text: String): ServerError {
        val payload = runCatching { HopaJson.element.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: return ServerError(null, null, null)
        val retryable = (payload["retryable"] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull && !it.isString }
            ?.booleanOrNull
        val code = payload.stringOrNull("code")?.takeIf { CODE.matches(it) }
        return ServerError(code, payload.stringOrNull("message"), retryable)
    }

    private fun JsonObject.requiredString(key: String): String? = stringOrNull(key)?.takeIf { it.isNotBlank() }

    private fun JsonObject.stringOrNull(key: String): String? {
        val value = this[key] as? JsonPrimitive ?: return null
        if (value is JsonNull || !value.isString) return null
        return value.contentOrNull
    }

    private fun decodeBase64(value: String): ByteArray? =
        runCatching { Base64.getUrlDecoder().decode(value) }.getOrNull()
            ?: runCatching { Base64.getDecoder().decode(value) }.getOrNull()

    private fun encodeKey(key: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(key)

    private fun keyEncodings(key: ByteArray): List<String> = listOf(
        Base64.getEncoder().encodeToString(key),
        Base64.getEncoder().withoutPadding().encodeToString(key),
        Base64.getUrlEncoder().encodeToString(key),
        Base64.getUrlEncoder().withoutPadding().encodeToString(key),
    )

    private fun schemaFailure(status: Int): KeyWrapException =
        KeyWrapException("E_SCHEMA", status, false, "key wrap failed: E_SCHEMA")

    private fun unavailable(cause: Throwable? = null): KeyWrapException =
        KeyWrapException("E_UNAVAILABLE", 0, true, "key wrap failed: E_UNAVAILABLE", cause)

    /** A refusal may echo the bearer or any encoding of the wrap; none may leave here. */
    private fun scrub(message: String, secrets: List<String>): String = secrets.filter { it.isNotBlank() }
        .sortedByDescending { it.length }
        .fold(message) { text, secret -> text.replace(secret, "<redacted>") }

    private data class ServerError(val code: String?, val message: String?, val retryable: Boolean?)

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        val CODE = Regex("[A-Z][A-Z0-9_]{0,63}")
        const val TIMEOUT_SECONDS = 20L
        const val WRAP_BYTES = 60
        const val X25519_BYTES = 32
        const val PATH = "/v1/personal-key-wraps"
    }
}
