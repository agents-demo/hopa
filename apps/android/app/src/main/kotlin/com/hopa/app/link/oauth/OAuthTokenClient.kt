package com.hopa.app.link.oauth

import com.hopa.stores.OAuthProvider
import com.hopa.stores.OAuthRequests
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The token half of a public-client OAuth flow.
 *
 * It posts the code form with the PKCE verifier, parses only the documented
 * fields, and never logs a body. A non-2xx answer becomes an [OAuthException]
 * with the status and the provider's error code; the response body is not
 * copied into the message.
 */
class OAuthTokenClient(
    private val client: OkHttpClient = OkHttpClient(),
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    suspend fun exchange(
        provider: OAuthProvider,
        code: String,
        verifier: String,
    ): OAuthTokens = post(provider.tokenUrl, OAuthRequests.codeForm(provider, code, verifier))

    suspend fun refresh(
        provider: OAuthProvider,
        refreshToken: String,
    ): OAuthTokens = post(provider.tokenUrl, OAuthRequests.refreshForm(provider, refreshToken))

    suspend fun revoke(provider: OAuthProvider, token: String) {
        if (provider.revokeUrl.isBlank()) {
            return
        }
        withContext(Dispatchers.IO) {
            val body = FormBody.Builder()
                .add("token", token)
                .add("client_id", provider.clientId)
                .build()
            val response = client.newCall(
                Request.Builder().url(provider.revokeUrl).post(body).build(),
            ).execute()
            response.close()
        }
    }

    private suspend fun post(url: String, form: Map<String, String>): OAuthTokens =
        withContext(Dispatchers.IO) {
            val body = FormBody.Builder().apply {
                form.forEach { (key, value) -> add(key, value) }
            }.build()
            val response = client.newCall(
                Request.Builder().url(url).post(body).build(),
            ).execute()
            response.use { reply ->
                val text = reply.body?.string().orEmpty()
                if (!reply.isSuccessful) {
                    throw OAuthException(
                        "token endpoint refused (${reply.code}${errorCode(text)})",
                        status = reply.code,
                    )
                }
                val parsed = runCatching {
                    json.decodeFromString<TokenReply>(text)
                }.getOrNull() ?: throw OAuthException("token endpoint returned no token")
                if (parsed.accessToken.isBlank()) {
                    throw OAuthException("token endpoint returned no token")
                }
                OAuthTokens(
                    access = parsed.accessToken,
                    refresh = parsed.refreshToken,
                    expiresInSeconds = parsed.expiresIn,
                )
            }
        }

    /** The provider's error code only, never the body: it can be large or noisy. */
    private fun errorCode(text: String): String {
        val parsed = runCatching {
            json.decodeFromString<ErrorReply>(text)
        }.getOrNull()
        val code = parsed?.error.orEmpty()
        return if (code.isBlank()) "" else ": $code"
    }

    @Serializable
    private data class TokenReply(
        @SerialName("access_token") val accessToken: String = "",
        @SerialName("refresh_token") val refreshToken: String = "",
        @SerialName("expires_in") val expiresIn: Long = 0,
    )

    @Serializable
    private data class ErrorReply(val error: String = "")
}
