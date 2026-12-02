package com.hopa.app.link.provider

import com.hopa.app.link.oauth.OAuthTokens
import com.hopa.catalog.registry.GrantStore
import com.hopa.contracts.turn.ProviderCallOutcome
import com.hopa.contracts.turn.ProviderCallPort
import com.hopa.contracts.turn.ProviderCallRequest
import com.hopa.contracts.turn.ProviderOperationInfo
import com.hopa.stores.LinkedAccountStore
import com.hopa.stores.OAuthProvider
import com.hopa.stores.OAuthProviderStore
import com.hopa.stores.OAuthTokenStore
import com.hopa.stores.ProviderCallBudget
import com.hopa.stores.ProviderOperation
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The provider API channel on Android.
 *
 * A call is resolved against the registry first: an operation the provider does
 * not declare is refused before a socket is opened. The grant and the linked
 * account are checked next, then the access token is read from the keystore and
 * injected at the HTTP boundary. The model sees only the bounded response text;
 * a token never enters a prompt, a record or an error message.
 *
 * A 401 refreshes once and retries; a 403 is a missing scope; a 429 or a 5xx is
 * retried once with a bounded wait. There is no fallback to UI automation: a
 * provider failure is a provider failure.
 */
class ProviderCallClient(
    private val providers: OAuthProviderStore,
    private val accounts: LinkedAccountStore,
    private val tokens: OAuthTokenStore,
    private val refreshToken: suspend (OAuthProvider, String) -> OAuthTokens,
    private val grants: () -> GrantStore?,
    private val clock: () -> Long = System::currentTimeMillis,
    /** A debug build may call a sandbox endpoint; a release refuses it. */
    private val allowSandbox: Boolean = false,
    private val http: OkHttpClient = OkHttpClient(),
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val budget: ProviderCallBudget = ProviderCallBudget(),
) : ProviderCallPort {

    override suspend fun resolve(request: ProviderCallRequest): ProviderOperationInfo =
        withContext(Dispatchers.IO) { resolveNow(request) }

    private fun resolveNow(request: ProviderCallRequest): ProviderOperationInfo {
        val provider = providers.byId(request.provider)
            ?: throw IllegalArgumentException("unknown provider: ${request.provider}")
        val operation = provider.operations.firstOrNull {
            it.id.equals(request.operation, ignoreCase = true)
        } ?: throw IllegalArgumentException(
            "${provider.id} does not declare the operation ${request.operation}",
        )
        validate(provider, operation)
        val parameters = runCatching {
            json.parseToJsonElement(request.parameters) as? JsonObject
        }.getOrNull() ?: throw IllegalArgumentException("api.call parameters must be a JSON object")
        val missing = operation.requiredParams.filterNot { parameters.containsKey(it) }
        if (missing.isNotEmpty()) {
            throw IllegalArgumentException(
                "${operation.id} needs the parameter(s) ${missing.joinToString(", ")}",
            )
        }
        return ProviderOperationInfo(
            provider = provider.id,
            app = provider.app,
            operation = operation.id,
            scope = operation.scope,
            write = operation.write,
            payment = operation.payment,
            description = operation.description,
            amount = parameters.string("amount"),
            merchant = parameters.string("merchant"),
        )
    }

    override suspend fun call(
        request: ProviderCallRequest,
        approved: Boolean,
    ): ProviderCallOutcome = withContext(Dispatchers.IO) {
        val info = resolve(request)
        if (info.write && !approved) {
            throw IllegalStateException("${info.operation} is a write and was not approved")
        }
        checkLinked(info)
        budget.take(info.provider, request.runId, clock())

        val provider = requireNotNull(providers.byId(info.provider))
        val operation = requireNotNull(
            provider.operations.firstOrNull { it.id.equals(info.operation, ignoreCase = true) },
        )

        var access = tokens.access(provider.id)
        if (access.isBlank()) {
            throw IllegalStateException("${provider.id} is not linked; link it again")
        }
        var reply = send(provider, operation, request, info, access)
        if (reply.status == 401) {
            // One refresh only. A second 401 is a re-link, never a password prompt.
            access = refresh(provider)
                ?: throw IllegalStateException("${provider.id} rejected the token; link it again")
            reply = send(provider, operation, request, info, access)
            if (reply.status == 401) {
                throw IllegalStateException("${provider.id} rejected the token; link it again")
            }
        }
        if (reply.status == 429) {
            sleep(reply.retryAfterMillis.coerceIn(0, MAX_WAIT_MILLIS))
            reply = send(provider, operation, request, info, access)
            if (reply.status == 429) {
                throw IllegalStateException("${provider.id} is rate limited; try again later")
            }
        }
        if (reply.status in 500..599) {
            sleep(SHORT_WAIT_MILLIS)
            reply = send(provider, operation, request, info, access)
            if (reply.status in 500..599) {
                throw IllegalStateException("${provider.id} is unavailable (${reply.status})")
            }
        }
        when {
            reply.status == 403 -> throw IllegalStateException(
                "${provider.id} refused the call: the linked account is missing the " +
                    "'${operation.scope}' scope",
            )
            reply.status !in 200..299 -> throw IllegalStateException(
                "${provider.id} returned status ${reply.status} for ${operation.id}",
            )
        }
        ProviderCallOutcome(
            text = shape(provider, operation, reply.body),
            scope = operation.scope,
            status = reply.status,
        )
    }

    /** The token is fetched only after the grant and the linked account allow it. */
    private fun checkLinked(info: ProviderOperationInfo) {
        if (!accounts.may(info.provider, info.scope)) {
            throw IllegalStateException(
                "${info.provider} is not linked for '${info.scope}'; " +
                    "link it in Connected apps",
            )
        }
        val store = grants()
            ?: throw IllegalStateException("no grant store; the call is refused")
        if (!store.may(info.app, info.scope)) {
            throw IllegalStateException(
                "${info.app} has no active '${info.scope}' grant; " +
                    "grant it in Connected apps",
            )
        }
    }

    private suspend fun refresh(provider: OAuthProvider): String? {
        val refresh = tokens.refresh(provider.id)
        if (refresh.isBlank()) {
            return null
        }
        val result = runCatching { refreshToken(provider, refresh) }.getOrNull()
            ?: return null
        if (result.access.isBlank()) {
            return null
        }
        // A provider may rotate the refresh token; keep the new one or the old.
        tokens.save(provider.id, result.access, result.refresh.ifBlank { refresh })
        if (result.expiresInSeconds > 0) {
            accounts.renew(provider.id, clock() + result.expiresInSeconds * 1_000)
        }
        return result.access
    }

    private fun validate(provider: OAuthProvider, operation: ProviderOperation) {
        if (provider.sandbox) {
            if (!allowSandbox) {
                throw IllegalArgumentException("${provider.id} is a sandbox provider; this build refuses it")
            }
            if (!provider.apiBase.startsWith("http://") && !provider.apiBase.startsWith("https://")) {
                throw IllegalArgumentException("${provider.id} needs an http(s) sandbox apiBase")
            }
        } else if (!provider.apiBase.startsWith("https://")) {
            throw IllegalArgumentException("${provider.id} needs an https apiBase")
        }
        if (operation.scope != "read" && operation.scope != "act") {
            throw IllegalArgumentException(
                "${operation.id} needs the scope read or act, not '${operation.scope}'",
            )
        }
        if (operation.method.uppercase() !in METHODS) {
            throw IllegalArgumentException("${operation.id} uses an unsupported method ${operation.method}")
        }
        if (!operation.path.startsWith("/")) {
            throw IllegalArgumentException("${operation.id} path must start with /")
        }
        if (operation.version.isBlank()) {
            throw IllegalArgumentException("${operation.id} has no contract version")
        }
    }

    private fun send(
        provider: OAuthProvider,
        operation: ProviderOperation,
        request: ProviderCallRequest,
        info: ProviderOperationInfo,
        token: String,
    ): Reply {
        val method = operation.method.uppercase()
        val parameters = json.parseToJsonElement(request.parameters) as JsonObject
        val remaining = parameters.toMutableMap()
        val path = operation.path.replace(PLACEHOLDER) { match ->
            val key = match.groupValues[1]
            val value = remaining.remove(key)?.jsonPrimitive?.content
                ?: throw IllegalArgumentException("${operation.id} needs the parameter '$key'")
            encode(value)
        }
        val url = buildString {
            append(provider.apiBase.trimEnd('/'))
            append(path)
            if (method == "GET" || method == "DELETE") {
                val query = remaining.entries
                    .mapNotNull { (key, value) -> (value as? JsonPrimitive)?.content?.let { "$key=${encode(it)}" } }
                    .joinToString("&")
                if (query.isNotEmpty()) {
                    append(if ('?' in path) '&' else '?')
                    append(query)
                }
            }
        }
        val body = if (method == "GET" || method == "DELETE") {
            null
        } else {
            JsonObject(remaining).toString().toRequestBody(JSON)
        }
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
        if (info.write) {
            // Stable across a retry of the same step, so a redelivery cannot
            // create a second order.
            builder.header("Idempotency-Key", info.idempotencyKey(request))
        }
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            else -> builder.method(method, body)
        }
        http.newCall(builder.build()).execute().use { response ->
            return Reply(
                status = response.code,
                body = response.body?.string().orEmpty(),
                retryAfterMillis = retryAfterMillis(response.header("Retry-After")),
            )
        }
    }

    /**
     * A changed response shape is a refusal, not a silent parse: the operation
     * version and its required top-level fields are the contract.
     */
    private fun shape(provider: OAuthProvider, operation: ProviderOperation, body: String): String {
        if (operation.response == "json") {
            val parsed = runCatching { json.parseToJsonElement(body) }.getOrNull()
                ?: throw IllegalStateException(
                    "${provider.id} returned no JSON for ${operation.id} " +
                        "(version ${operation.version})",
                )
            if (operation.requiredFields.isNotEmpty()) {
                val objectBody = parsed as? JsonObject
                val missing = operation.requiredFields.filter {
                    objectBody?.containsKey(it) != true
                }
                if (missing.isNotEmpty()) {
                    throw IllegalStateException(
                        "${provider.id} ${operation.id} version ${operation.version} " +
                            "no longer returns ${missing.joinToString(", ")}",
                    )
                }
            }
        }
        return if (body.length <= MAX_TEXT) {
            body
        } else {
            body.take(MAX_TEXT) + "\n[truncated]"
        }
    }

    private fun retryAfterMillis(header: String?): Long {
        val seconds = header?.trim()?.toLongOrNull() ?: return 0
        return (seconds * 1_000).coerceAtLeast(0)
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun JsonObject.string(key: String): String =
        (this[key] as? JsonPrimitive)?.content.orEmpty()

    private data class Reply(
        val status: Int,
        val body: String,
        val retryAfterMillis: Long,
    )

    private companion object {
        const val MAX_TEXT = 8_000
        const val MAX_WAIT_MILLIS = 2_000L
        const val SHORT_WAIT_MILLIS = 250L
        val JSON = "application/json".toMediaType()
        val METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE")
        // Both braces must be escaped: Android's ICU regex rejects a lone `}`,
        // even though the desktop JVM accepts it.
        val PLACEHOLDER = Regex("\\{([A-Za-z0-9_]+)\\}")
    }
}
