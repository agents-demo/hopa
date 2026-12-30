package com.hopa.embed

import com.hopa.contracts.json.HopaJson
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Debug-only issuer for the local dev issuer (`contracts/dm-identity-assertion.md`):
 * `POST <baseUrl>/assertion` with `{"audience":"hopa"}` answers
 * `{"assertion":"<jwt>"}`. Never in release builds (rule 5, FR-010).
 */
class DevIssuerProvider(private val baseUrl: String) : AssertionProvider {
    private val client = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    override fun assertion(): String {
        val request = buildRequest()
            ?: throw IllegalStateException("dev issuer is not configured")
        val response = try {
            client.newCall(request).execute()
        } catch (_: IOException) {
            throw IllegalStateException("dev issuer unreachable")
        } catch (_: Exception) {
            throw IllegalStateException("dev issuer failed")
        }
        response.use { answer ->
            val text = try {
                answer.body?.string().orEmpty()
            } catch (_: IOException) {
                throw IllegalStateException("dev issuer unreachable")
            } catch (_: Exception) {
                throw IllegalStateException("dev issuer failed")
            }
            if (!answer.isSuccessful) {
                throw IllegalStateException("dev issuer refused: HTTP ${answer.code}")
            }
            return parseAssertion(text)
                ?: throw IllegalStateException("dev issuer returned an invalid assertion")
        }
    }

    private fun buildRequest(): Request? {
        val url = baseUrl.trim().trimEnd('/') + PATH
        return try {
            Request.Builder()
                .url(url)
                .post(BODY.toRequestBody(JSON))
                .build()
        } catch (_: Exception) {
            null
        }
    }

    private fun parseAssertion(text: String): String? = try {
        val payload = HopaJson.element.parseToJsonElement(text).jsonObject
        val value = payload["assertion"] as? JsonPrimitive
        value?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val PATH = "/assertion"
        const val BODY = """{"audience":"hopa"}"""
        const val TIMEOUT_SECONDS = 5L
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
