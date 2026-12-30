package com.hopa.embed.link

import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.crypto.KeyWrapClient
import com.hopa.backend.crypto.KeyWrapException
import com.hopa.backend.crypto.PersonalKeyWrap
import com.hopa.backend.pairing.BackendUrls
import com.hopa.backend.pairing.ExchangeClient
import com.hopa.backend.pairing.ExchangeException
import com.hopa.backend.pairing.ExchangedAccount
import com.hopa.backend.pairing.KeyState
import com.hopa.backend.pairing.X25519Keys
import com.hopa.embed.AssertionProvider
import com.hopa.embed.BackendAuth
import com.hopa.embed.BackendConfig
import com.hopa.embed.BackendStatus
import com.hopa.stores.SettingsRepository
import java.io.IOException
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * DigitalMate sign-in for the embedded backend link (003 US2, FR-010/FR-011).
 *
 * The first device creates its X25519 key and a content key, self-wraps the
 * content key and retries once after `E_FIRST_DEVICE` with a fresh assertion.
 * A later device is admitted with `keyState: waiting` and polls the personal
 * key wrap until it unwraps and stores the content key. Every failure maps to
 * a safe [BackendStatus]; no token, key, assertion or wrap leaves here.
 */
internal class BackendSignIn(
    private val settings: SettingsRepository,
    private val onSignedIn: suspend () -> Unit,
    private val onSignedOut: suspend () -> Unit,
    private val deviceName: String,
    private val pushToken: () -> String?,
    private val refreshAccessToken: suspend () -> String? = { null },
    private val exchangeFactory: (String) -> ExchangeClient = { ExchangeClient(it) },
    private val keyWrapFactory: (String) -> KeyWrapClient = { KeyWrapClient(it) },
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pollIntervalMs: Long = 5_000L,
) : BackendAuth {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val lock = Any()
    private val persistGate = Mutex()
    private val generation = AtomicLong(0)
    private val status = AtomicReference<BackendStatus>(BackendStatus.SIGNED_OUT)

    @Volatile
    private var config: BackendConfig? = null
    private var job: Job? = null

    init {
        scope.launch {
            val initial = try {
                storedStatus()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                BackendStatus.SIGNED_OUT
            }
            synchronized(lock) {
                if (generation.get() == 0L) {
                    status.set(initial)
                }
            }
        }
    }

    override fun configure(config: BackendConfig) {
        this.config = config
    }

    override fun status(): BackendStatus = status.get()

    override fun signIn(callback: (BackendStatus) -> Unit) {
        val activeConfig = config
        if (activeConfig == null) {
            replaceStatus(BackendStatus.ERROR(NO_ISSUER), callback)
            return
        }
        var op = 0L
        var previous: Job? = null
        synchronized(lock) {
            op = generation.incrementAndGet()
            previous = job
            job = null
            status.set(BackendStatus.SIGNING_IN)
        }
        previous?.cancel()
        val launched = scope.launch(start = CoroutineStart.LAZY) {
            runSignIn(op, activeConfig, callback)
        }
        synchronized(lock) {
            if (generation.get() != op) {
                launched.cancel()
                return
            }
            job = launched
        }
        launched.start()
    }

    override fun signOut() {
        var previous: Job? = null
        synchronized(lock) {
            generation.incrementAndGet()
            previous = job
            job = null
            status.set(BackendStatus.SIGNED_OUT)
        }
        previous?.cancel()
        // UNDISPATCHED lets an in-memory settings store clear before signOut
        // returns; a suspending store resumes on the scope without blocking the caller.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            persistGate.withLock {
                clearStored()
                try {
                    onSignedOut()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Signing out already forgot the identity; a closed socket is fine.
                }
            }
        }
    }

    private suspend fun storedStatus(): BackendStatus {
        val current = settings.settings.first()
        val hasIdentity = current.backendDeviceId.isNotBlank() &&
            current.backendUrl.isNotBlank() &&
            settings.backendAccessToken().isNotBlank() &&
            settings.backendRefreshToken().isNotBlank()
        if (!hasIdentity) {
            return BackendStatus.SIGNED_OUT
        }
        return BackendStatus.SIGNED_IN(keyHeld = BackendContentKey.of(settings) != null)
    }

    private fun replaceStatus(next: BackendStatus, callback: ((BackendStatus) -> Unit)?) {
        synchronized(lock) {
            generation.incrementAndGet()
            job?.cancel()
            job = null
            status.set(next)
        }
        if (callback != null) {
            runCatching { callback(next) }
        }
    }

    private suspend fun runSignIn(
        op: Long,
        config: BackendConfig,
        callback: (BackendStatus) -> Unit,
    ) {
        try {
            val privateKey = X25519Keys.generatePrivateKey()
            val publicBytes = X25519Keys.publicKeyBytes(privateKey)
            val publicKey = urlEncode(publicBytes)
            val name = deviceName.trim().ifBlank { DEFAULT_DEVICE_NAME }
            val push = pushToken()?.takeIf { it.isNotBlank() }
            val gatewayUrl = BackendUrls.gatewayUrl(config.baseUrl)
            val client = exchangeFactory(gatewayUrl)
            val assertion = assertionOf(config.assertions)
                ?: return finish(op, BackendStatus.ERROR(NO_ISSUER), callback)
            discardIfStale(op)
            val first = try {
                client.exchange(
                    assertion = assertion,
                    platform = PLATFORM,
                    name = name,
                    publicKey = publicKey,
                    alg = ALG,
                    selfWrappedKey = null,
                    pushToken = push,
                )
            } catch (error: ExchangeException) {
                if (error.code != FIRST_DEVICE) {
                    finishExchangeError(op, error, callback)
                    return
                }
                null
            }
            if (first != null) {
                signInExisting(op, first, privateKey, gatewayUrl, callback)
                return
            }

            val contentKey = KeyWrap.generateContentKey()
            val wrapped = KeyWrap.wrapForDevice(contentKey, publicBytes, privateKey)
            val selfWrappedKey = urlEncode(wrapped)
            val retryAssertion = assertionOf(config.assertions)
                ?: return finish(op, BackendStatus.ERROR(NO_ISSUER), callback)
            discardIfStale(op)
            val second = try {
                client.exchange(
                    assertion = retryAssertion,
                    platform = PLATFORM,
                    name = name,
                    publicKey = publicKey,
                    alg = ALG,
                    selfWrappedKey = selfWrappedKey,
                    pushToken = push,
                )
            } catch (error: ExchangeException) {
                finishExchangeError(op, error, callback)
                return
            }
            persist(op, second, privateKey, gatewayUrl, contentKey)
            val keyHeld = second.keyState == KeyState.HELD || second.provisioned
            if (!transition(op, BackendStatus.SIGNED_IN(keyHeld), callback)) {
                return
            }
            if (second.keyState == KeyState.WAITING && !keyHeld) {
                pollForKey(op, gatewayUrl, privateKey, callback)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ExchangeException) {
            finishExchangeError(op, error, callback)
        } catch (error: KeyWrapException) {
            finishKeyWrapError(op, error, callback)
        } catch (_: IOException) {
            finish(op, BackendStatus.OFFLINE, callback)
        } catch (_: Exception) {
            finish(op, BackendStatus.ERROR(SCHEMA), callback)
        }
    }

    private suspend fun signInExisting(
        op: Long,
        account: ExchangedAccount,
        privateKey: ByteArray,
        gatewayUrl: String,
        callback: (BackendStatus) -> Unit,
    ) {
        persist(op, account, privateKey, gatewayUrl, contentKey = null)
        discardIfStale(op)
        if (!transition(op, BackendStatus.SIGNED_IN(keyHeld = false), callback)) {
            return
        }
        pollForKey(op, gatewayUrl, privateKey, callback)
    }

    private suspend fun pollForKey(
        op: Long,
        gatewayUrl: String,
        privateKey: ByteArray,
        callback: (BackendStatus) -> Unit,
    ) {
        val client = keyWrapFactory(gatewayUrl)
        var refreshTried = false
        while (generation.get() == op) {
            val token = settings.backendAccessToken()
            if (token.isBlank()) {
                finish(op, BackendStatus.ERROR(AUTH), callback)
                return
            }
            val wrap = try {
                client.read(token)
            } catch (error: KeyWrapException) {
                when {
                    error.code == AUTH && !refreshTried -> {
                        refreshTried = true
                        val refreshed = try {
                            refreshAccessToken()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        if (!refreshed.isNullOrBlank()) {
                            continue
                        }
                        finish(op, BackendStatus.ERROR(AUTH), callback)
                        return
                    }
                    error.code == AUTH -> {
                        finish(op, BackendStatus.ERROR(AUTH), callback)
                        return
                    }
                    error.code == UNAVAILABLE -> {
                        transition(op, BackendStatus.OFFLINE, callback)
                        delay(pollIntervalMs)
                        continue
                    }
                    else -> {
                        finish(op, BackendStatus.ERROR(error.code), callback)
                        return
                    }
                }
            } catch (_: IOException) {
                transition(op, BackendStatus.OFFLINE, callback)
                delay(pollIntervalMs)
                continue
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
            refreshTried = false
            if (wrap == null) {
                transition(op, BackendStatus.SIGNED_IN(keyHeld = false), callback)
                delay(pollIntervalMs)
                continue
            }
            val contentKey = unwrap(wrap, privateKey)
            if (contentKey == null) {
                transition(op, BackendStatus.SIGNED_IN(keyHeld = false), callback)
                delay(pollIntervalMs)
                continue
            }
            var stored = false
            persistGate.withLock {
                if (generation.get() == op) {
                    settings.setBackendContentKey(Base64.getEncoder().encodeToString(contentKey))
                    settings.bumpBackendCredentialEpoch()
                    stored = true
                }
            }
            if (!stored) {
                return
            }
            transition(op, BackendStatus.SIGNED_IN(keyHeld = true), callback)
            return
        }
    }

    private suspend fun persist(
        op: Long,
        account: ExchangedAccount,
        privateKey: ByteArray,
        gatewayUrl: String,
        contentKey: ByteArray?,
    ) {
        persistGate.withLock {
            discardIfStale(op)
            // Tokens first: the identity write wakes the session, so it must land
            // with a complete credential (same order as BackendIdentity.persist).
            settings.setBackendAccessToken(account.accessToken)
            settings.setBackendRefreshToken(account.refreshToken)
            settings.setBackendPrivateKey(Base64.getEncoder().encodeToString(privateKey))
            settings.update { current ->
                val rePaired = current.backendDeviceId != account.deviceId ||
                    current.backendGroupId != account.groupId
                val next = current.copy(
                    backendUrl = gatewayUrl,
                    backendDeviceId = account.deviceId,
                    backendGroupId = account.groupId,
                    backendPhone = "",
                )
                if (!rePaired) {
                    next
                } else {
                    next.copy(
                        backendSyncSeq = 0,
                        backendSyncGroupId = "",
                        backendSyncDeviceId = "",
                        backendSyncedTitles = "",
                        backendSyncedTitlesGroupId = "",
                    )
                }
            }
            // A first device stores the content key after the identity and
            // marks the tuple whole after; a later device clears any stale key.
            val encodedKey = if (contentKey != null) {
                Base64.getEncoder().encodeToString(contentKey)
            } else {
                ""
            }
            settings.setBackendContentKey(encodedKey)
            settings.bumpBackendCredentialEpoch()
        }
        discardIfStale(op)
        try {
            onSignedIn()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The identity is stored; the session's observer can still connect.
        }
    }

    private suspend fun clearStored() {
        settings.clearBackend()
        settings.setBackendAccessToken("")
        settings.setBackendRefreshToken("")
        settings.setBackendPrivateKey("")
        settings.setBackendContentKey("")
    }

    private fun unwrap(wrap: PersonalKeyWrap, privateKey: ByteArray): ByteArray? {
        val peer = wrap.wrapperPublicKey ?: return null
        if (peer.size != X25519_BYTES) {
            return null
        }
        return try {
            KeyWrap.unwrapByDevice(wrap.wrappedKey, peer, privateKey)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun assertionOf(provider: AssertionProvider): String? = try {
        provider.assertion().takeIf { it.isNotBlank() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun finishExchangeError(
        op: Long,
        error: ExchangeException,
        callback: (BackendStatus) -> Unit,
    ) {
        val next = if (error.code == UNAVAILABLE || error.status == 0) {
            BackendStatus.OFFLINE
        } else {
            BackendStatus.ERROR(error.code)
        }
        finish(op, next, callback)
    }

    private fun finishKeyWrapError(
        op: Long,
        error: KeyWrapException,
        callback: (BackendStatus) -> Unit,
    ) {
        val next = if (error.code == UNAVAILABLE || error.status == 0) {
            BackendStatus.OFFLINE
        } else {
            BackendStatus.ERROR(error.code)
        }
        finish(op, next, callback)
    }

    private fun finish(op: Long, next: BackendStatus, callback: (BackendStatus) -> Unit) {
        transition(op, next, callback)
    }

    private fun transition(
        op: Long,
        next: BackendStatus,
        callback: (BackendStatus) -> Unit,
    ): Boolean {
        var changed = false
        synchronized(lock) {
            if (generation.get() != op) {
                return false
            }
            if (status.get() != next) {
                status.set(next)
                changed = true
            }
        }
        if (changed) {
            runCatching { callback(next) }
        }
        return true
    }

    private fun discardIfStale(op: Long) {
        if (generation.get() != op) {
            throw CancellationException("stale sign-in")
        }
    }

    private fun urlEncode(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private companion object {
        const val PLATFORM = "android"
        const val ALG = "x25519"
        const val DEFAULT_DEVICE_NAME = "Android"
        const val FIRST_DEVICE = "E_FIRST_DEVICE"
        const val UNAVAILABLE = "E_UNAVAILABLE"
        const val AUTH = "E_AUTH"
        const val NO_ISSUER = "NO_ISSUER"
        const val SCHEMA = "E_SCHEMA"
        const val X25519_BYTES = 32
    }
}
