package com.hopa.linkhost

import com.hopa.backend.pairing.BackendCredentials
import com.hopa.backend.pairing.BackendPairing
import com.hopa.backend.pairing.BackendPairingFailure
import com.hopa.backend.pairing.ExchangeClient
import com.hopa.backend.pairing.ExchangeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

/** The live session: the stored identity plus the in-memory access token and its expiry. */
data class ActiveSession(
    val accountId: String,
    val groupId: String,
    val deviceId: String,
    val refreshToken: String,
    val accessToken: String? = null,
    val expiresAt: String? = null,
)

/** A consistent read of what the link host currently knows. */
data class HostSnapshot(
    val session: ActiveSession?,
    val signedIn: Boolean,
    val keyHeld: Boolean,
    val connected: Boolean,
    val peers: Set<String>,
    val generation: Long,
)

/**
 * The published state. Every change of `signedIn`, `keyHeld` or `connected` emits
 * the corresponding event in the same lock that changed the field, so events can
 * never be observed out of order. A revision flow wakes the background loops.
 */
class RuntimeState(
    initialSession: ActiveSession?,
    initialKey: ByteArray?,
    private val events: EventWriter,
) {
    private val lock = Any()
    private var session: ActiveSession? = initialSession
    private var key: ByteArray? = initialKey?.copyOf()
    private var connected = false
    private var peers: Set<String> = emptySet()
    private var generation = if (initialSession != null) 1L else 0L
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun snapshot(): HostSnapshot = synchronized(lock) {
        HostSnapshot(
            session = session,
            signedIn = session != null,
            keyHeld = key != null,
            connected = connected,
            peers = peers,
            generation = generation,
        )
    }

    fun personalKey(): ByteArray? = synchronized(lock) { key?.copyOf() }

    fun installSession(next: ActiveSession) {
        synchronized(lock) {
            session = next
            generation += 1
            events.session(signedIn = true, keyHeld = key != null)
        }
        bump()
    }

    fun updateTokens(next: ActiveSession) {
        val changed = synchronized(lock) {
            val current = session ?: return@synchronized false
            if (current.accountId != next.accountId || current.deviceId != next.deviceId) return@synchronized false
            session = next
            true
        }
        if (changed) bump()
    }

    fun clearSession() {
        val changed = synchronized(lock) {
            if (session == null) {
                false
            } else {
                session = null
                events.session(signedIn = false, keyHeld = key != null)
                true
            }
        }
        if (changed) bump()
    }

    fun holdKey(nextKey: ByteArray) {
        val changed = synchronized(lock) {
            if (key != null) {
                false
            } else {
                key = nextKey.copyOf()
                events.session(signedIn = session != null, keyHeld = true)
                true
            }
        }
        if (changed) bump()
    }

    fun setConnected(next: Boolean, reason: String?) {
        val changed = synchronized(lock) {
            if (!next) peers = emptySet()
            if (connected == next) {
                false
            } else {
                connected = next
                events.linkState(next, reason)
                true
            }
        }
        if (changed) bump()
    }

    fun setPeers(next: Set<String>) {
        val changed = synchronized(lock) {
            if (peers == next) {
                false
            } else {
                peers = next
                true
            }
        }
        if (changed) bump()
    }

    private fun bump() {
        _revision.update { it + 1 }
    }
}

/** Where a sign-in assertion comes from: a file re-read each time, or the loopback dev issuer. */
interface AssertionSource {
    fun fetch(): AssertionResult
}

sealed interface AssertionResult {
    data class Ok(val assertion: String) : AssertionResult

    data class Failed(val reason: String) : AssertionResult
}

class FileAssertionSource(private val path: Path) : AssertionSource {
    override fun fetch(): AssertionResult = try {
        val value = Files.readString(path).trim()
        if (value.isEmpty()) {
            AssertionResult.Failed("assertion file is empty")
        } else {
            AssertionResult.Ok(value)
        }
    } catch (_: Exception) {
        AssertionResult.Failed("assertion file is unreadable")
    }
}

class IssuerAssertionSource(private val baseUrl: String) : AssertionSource {
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
        .build()

    override fun fetch(): AssertionResult = try {
        val request = HttpRequest.newBuilder()
            .uri(URI(baseUrl.trim().trimEnd('/') + "/assertion"))
            .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
            .header("Content-Type", "application/json; charset=utf-8")
            .POST(HttpRequest.BodyPublishers.ofString("""{"audience":"hopa"}"""))
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            AssertionResult.Failed("issuer refused: HTTP ${response.statusCode()}")
        } else {
            parseAssertion(response.body())
        }
    } catch (cancelled: InterruptedException) {
        Thread.currentThread().interrupt()
        AssertionResult.Failed("issuer unreachable")
    } catch (_: Exception) {
        AssertionResult.Failed("issuer unreachable")
    }

    private fun parseAssertion(text: String): AssertionResult = try {
        val payload = com.hopa.contracts.json.HopaJson.element.parseToJsonElement(text).jsonObject
        val value = payload["assertion"] as? JsonPrimitive
        val assertion = value?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
        if (assertion == null) {
            AssertionResult.Failed(
                "issuer returned an invalid assertion",
            )
        } else {
            AssertionResult.Ok(assertion)
        }
    } catch (_: Exception) {
        AssertionResult.Failed("issuer returned an invalid assertion")
    }

    private companion object {
        const val TIMEOUT_SECONDS = 5L
    }
}

sealed interface SignInOutcome {
    data class Success(val session: ActiveSession) : SignInOutcome

    data class Retry(val delayMs: Long) : SignInOutcome
}

sealed interface RefreshOutcome {
    data class Refreshed(val credentials: BackendCredentials) : RefreshOutcome

    data object Refused : RefreshOutcome

    data object Unavailable : RefreshOutcome

    data object NotSignedIn : RefreshOutcome
}

/**
 * Exchange, token refresh and credential persistence. Sign-in never sends a
 * self-wrapped key: the phone is the key root. On E_FIRST_DEVICE or a network
 * error the host stays up and retries in 30 s; an E_AUTH refusal retries with a
 * fresh assertion in 60 s. No assertion, token or key ever reaches a log line.
 */
class SessionManager(
    private val state: RuntimeState,
    private val dataDir: DataDir,
    private val devicePublicKeyBase64: String,
    private val gatewayUrl: String,
    private val deviceName: String,
    private val assertions: AssertionSource,
    private val diag: (String) -> Unit,
    private val exchangeFactory: (String) -> ExchangeClient = { ExchangeClient(it) },
    private val pairingFactory: (String) -> BackendPairing = { BackendPairing(it) },
    private val signInRetryMs: Long = 30_000L,
    private val authRetryMs: Long = 60_000L,
) {
    private val refreshGate = Mutex()

    suspend fun signInAttempt(): SignInOutcome {
        val assertion = when (val result = assertions.fetch()) {
            is AssertionResult.Ok -> result.assertion
            is AssertionResult.Failed -> {
                diag("assertion unavailable: ${result.reason}")
                return SignInOutcome.Retry(authRetryMs)
            }
        }
        val client = exchangeFactory(gatewayUrl)
        return try {
            val account = client.exchange(
                assertion = assertion,
                platform = PLATFORM,
                name = deviceName,
                publicKey = devicePublicKeyBase64,
                alg = ALG,
                selfWrappedKey = null,
            )
            val next = ActiveSession(
                accountId = account.accountId,
                groupId = account.groupId,
                deviceId = account.deviceId,
                refreshToken = account.refreshToken,
                accessToken = account.accessToken,
                expiresAt = account.expiresAt,
            )
            runCatching {
                dataDir.saveSession(
                    StoredSession(
                        accountId = next.accountId,
                        groupId = next.groupId,
                        deviceId = next.deviceId,
                        refreshToken = next.refreshToken,
                    ),
                )
            }.onFailure { diag("session file could not be saved") }
            state.installSession(next)
            diag("signed in")
            SignInOutcome.Success(next)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ExchangeException) {
            val delay = when {
                failure.code == FIRST_DEVICE || failure.status == 409 -> {
                    diag("sign-in refused: $FIRST_DEVICE")
                    signInRetryMs
                }
                failure.status == 0 || failure.code == UNAVAILABLE || failure.retryable ||
                    failure.status >= 500 || failure.code == RATE -> {
                    diag("sign-in unavailable: ${failure.code}")
                    signInRetryMs
                }
                failure.code == AUTH || failure.status == 401 -> {
                    diag("sign-in refused: $AUTH")
                    authRetryMs
                }
                else -> {
                    diag("sign-in refused: ${failure.code}")
                    authRetryMs
                }
            }
            SignInOutcome.Retry(delay)
        } catch (_: Exception) {
            diag("sign-in failed")
            SignInOutcome.Retry(signInRetryMs)
        }
    }

    /** Rotates the refresh token once, serialized; a refusal ends the session. */
    suspend fun refreshTokens(): RefreshOutcome = refreshGate.withLock {
        val current = state.snapshot().session ?: return@withLock RefreshOutcome.NotSignedIn
        val refreshed = try {
            pairingFactory(gatewayUrl).refresh(current.refreshToken)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: BackendPairingFailure.Refused) {
            handleRefreshRefused(current)
            return@withLock RefreshOutcome.Refused
        } catch (_: BackendPairingFailure.Unavailable) {
            return@withLock RefreshOutcome.Unavailable
        } catch (_: Exception) {
            return@withLock RefreshOutcome.Unavailable
        }
        val now = state.snapshot().session
        if (now == null || now.deviceId != current.deviceId || now.refreshToken != current.refreshToken) {
            val latest = state.snapshot().session ?: return@withLock RefreshOutcome.NotSignedIn
            val token = latest.accessToken ?: return@withLock RefreshOutcome.Unavailable
            return@withLock RefreshOutcome.Refreshed(credentialsOf(latest.copy(accessToken = token)))
        }
        if (refreshed.accessToken.isBlank() || refreshed.refreshToken.isBlank()) {
            return@withLock RefreshOutcome.Unavailable
        }
        val updated = current.copy(
            accessToken = refreshed.accessToken,
            refreshToken = refreshed.refreshToken,
            expiresAt = refreshed.expiresAt,
        )
        runCatching {
            dataDir.saveSession(
                StoredSession(
                    accountId = updated.accountId,
                    groupId = updated.groupId,
                    deviceId = updated.deviceId,
                    refreshToken = updated.refreshToken,
                ),
            )
        }.onFailure { diag("session file could not be saved") }
        state.updateTokens(updated)
        RefreshOutcome.Refreshed(credentialsOf(updated))
    }

    /**
     * The refresh callback for the gateway link. Unavailable is rethrown so
     * BackendClient keeps its credentials and retries; a refusal returns null
     * after the session was cleared.
     */
    suspend fun refreshForLink(): BackendCredentials? = when (val outcome = refreshTokens()) {
        is RefreshOutcome.Refreshed -> outcome.credentials
        RefreshOutcome.Unavailable -> throw BackendPairingFailure.Unavailable("token refresh unreachable")
        RefreshOutcome.Refused, RefreshOutcome.NotSignedIn -> null
    }

    fun credentialsForLink(): BackendCredentials? {
        val session = state.snapshot().session ?: return null
        val token = session.accessToken ?: return null
        return credentialsOf(session.copy(accessToken = token))
    }

    fun gatewayUrl(): String = gatewayUrl

    private fun handleRefreshRefused(current: ActiveSession) {
        diag("token refresh refused: $AUTH")
        dataDir.deleteSession()
        val now = state.snapshot().session
        if (now != null && now.deviceId == current.deviceId) {
            state.clearSession()
        }
    }

    private fun credentialsOf(session: ActiveSession): BackendCredentials = BackendCredentials(
        deviceId = session.deviceId,
        groupId = session.groupId,
        accessToken = requireNotNull(session.accessToken),
        refreshToken = session.refreshToken,
        expiresAt = session.expiresAt.orEmpty(),
        gatewayUrl = gatewayUrl,
    )

    companion object {
        const val PLATFORM = "digitalmate-server"
        const val ALG = "x25519"
        private const val FIRST_DEVICE = "E_FIRST_DEVICE"
        private const val UNAVAILABLE = "E_UNAVAILABLE"
        private const val AUTH = "E_AUTH"
        private const val RATE = "E_RATE"

        fun parseExpiry(text: String?): Long? =
            text?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
    }
}
