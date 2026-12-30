package com.hopa.backend.pairing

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
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Whether the freshly admitted device already holds a wrap of the personal key. */
enum class KeyState { HELD, WAITING }

/**
 * The answer to `POST /v1/session/exchange`: the [SignedInAccount] fields plus
 * whether this call provisioned the account and the device's key state. Tokens
 * are bearer capabilities and are redacted from [toString].
 */
data class ExchangedAccount(
    val accountId: String,
    val deviceId: String,
    val groupId: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: String,
    val provisioned: Boolean,
    val keyState: KeyState,
) {
    /** The signed-in account fields, for callers that store a [SignedInAccount]. */
    fun signedIn(): SignedInAccount = SignedInAccount(
        accountId = accountId,
        deviceId = deviceId,
        groupId = groupId,
        accessToken = accessToken,
        refreshToken = refreshToken,
        expiresAt = expiresAt,
    )

    override fun toString(): String = "ExchangedAccount(accountId=$accountId, deviceId=$deviceId, " +
        "groupId=$groupId, accessToken=<redacted>, refreshToken=<redacted>, " +
        "expiresAt=$expiresAt, provisioned=$provisioned, keyState=$keyState)"
}

/** A refused or unreadable exchange, with the server's stable code and whether a retry may help. */
class ExchangeException(
    val code: String,
    val status: Int,
    val retryable: Boolean = false,
    message: String = code,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * `POST /v1/session/exchange`: trade a DigitalMate identity assertion for HOPA
 * tokens, optionally with the first device's self-wrapped key. Every caller
 * secret is scrubbed from error messages and a malformed body is never echoed.
 */
class ExchangeClient(
    gatewayUrl: String,
    private val http: OkHttpClient = OkHttpClient(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val base = BackendUrls.httpBase(gatewayUrl)

    suspend fun exchange(
        assertion: String,
        platform: String,
        name: String,
        publicKey: String,
        alg: String = "x25519",
        selfWrappedKey: String? = null,
        pushToken: String? = null,
    ): ExchangedAccount {
        val body = buildJsonObject {
            put("assertion", assertion)
            put("platform", platform)
            put("name", name)
            put("publicKey", publicKey)
            put("alg", alg)
            if (selfWrappedKey != null) put("selfWrappedKey", selfWrappedKey)
            if (pushToken != null) put("pushToken", pushToken)
        }
        val secrets = listOf(assertion, publicKey, selfWrappedKey.orEmpty(), pushToken.orEmpty())
        return withContext(dispatcher) {
            val request = Request.Builder()
                .url(base + "/v1/session/exchange")
                .post(body.toString().toRequestBody(JSON))
                .build()
            val client = http.newBuilder().callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
            val response = try {
                client.newCall(request).execute()
            } catch (error: IOException) {
                throw unavailable(error)
            }
            response.use { answer ->
                val text = try {
                    answer.body?.string().orEmpty()
                } catch (error: IOException) {
                    throw unavailable(error)
                }
                if (!answer.isSuccessful) throw refusal(answer.code, text, secrets)
                parse(text, answer.code)
            }
        }
    }

    private fun refusal(status: Int, text: String, secrets: List<String>): ExchangeException {
        val error = errorOf(text)
        val retryable = error.retryable ?: (status == 429 || status >= 500)
        val code = error.code ?: fallbackCode(status)
        val message = if (error.code != null) {
            "exchange refused: $code ${scrub(error.message.orEmpty(), secrets)}".trim()
        } else {
            "exchange refused: $code"
        }
        return ExchangeException(code, status, retryable, message)
    }

    private fun fallbackCode(status: Int): String = when (status) {
        401 -> "E_AUTH"
        404 -> "E_AUTH_MODE"
        409 -> "E_FIRST_DEVICE"
        429 -> "E_RATE"
        in 500..599 -> "E_UNAVAILABLE"
        else -> "E_SCHEMA"
    }

    private fun parse(text: String, status: Int): ExchangedAccount {
        val payload = runCatching { HopaJson.element.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw schemaFailure(status)
        val accountId = payload.requiredString("accountId") ?: throw schemaFailure(status)
        val deviceId = payload.requiredString("deviceId") ?: throw schemaFailure(status)
        val groupId = payload.requiredString("groupId") ?: throw schemaFailure(status)
        val accessToken = payload.requiredString("accessToken") ?: throw schemaFailure(status)
        val refreshToken = payload.requiredString("refreshToken") ?: throw schemaFailure(status)
        val expiresAt = payload.requiredString("expiresAt") ?: throw schemaFailure(status)
        val provisioned = (payload["provisioned"] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull && !it.isString }
            ?.booleanOrNull
            ?: throw schemaFailure(status)
        val keyState = when (payload.requiredString("keyState")) {
            "held" -> KeyState.HELD
            "waiting" -> KeyState.WAITING
            else -> throw schemaFailure(status)
        }
        return ExchangedAccount(
            accountId = accountId,
            deviceId = deviceId,
            groupId = groupId,
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAt = expiresAt,
            provisioned = provisioned,
            keyState = keyState,
        )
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

    private fun schemaFailure(status: Int): ExchangeException =
        ExchangeException("E_SCHEMA", status, false, "exchange failed: E_SCHEMA")

    private fun unavailable(cause: Throwable? = null): ExchangeException =
        ExchangeException("E_UNAVAILABLE", 0, true, "exchange failed: E_UNAVAILABLE", cause)

    /** A refusal may echo any caller secret; none may leave here. */
    private fun scrub(message: String, secrets: List<String>): String = secrets.filter { it.isNotBlank() }
        .sortedByDescending { it.length }
        .fold(message) { text, secret -> text.replace(secret, "<redacted>") }

    private data class ServerError(val code: String?, val message: String?, val retryable: Boolean?)

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        val CODE = Regex("[A-Z][A-Z0-9_]{0,63}")
        const val TIMEOUT_SECONDS = 20L
    }
}
