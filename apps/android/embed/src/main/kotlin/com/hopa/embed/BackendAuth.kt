package com.hopa.embed

import java.util.concurrent.atomic.AtomicReference

/**
 * A fresh DigitalMate identity assertion for audience "hopa" (contract
 * `embed-backend-link.md`). It throws a safe message on failure; a provider
 * never puts a token, key or assertion in an exception message.
 */
fun interface AssertionProvider {
    fun assertion(): String
}

/** The backend origin (for example `http://10.0.2.2:8081`) and its assertion issuer. */
data class BackendConfig(
    val baseUrl: String,
    val assertions: AssertionProvider,
)

/**
 * The public sign-in state. It carries only the state, `keyHeld` or a server
 * error code, never a token, key, assertion or wrapped key.
 */
sealed class BackendStatus {
    data object SIGNED_OUT : BackendStatus()
    data object SIGNING_IN : BackendStatus()
    data class SIGNED_IN(val keyHeld: Boolean) : BackendStatus()
    data object OFFLINE : BackendStatus()
    data class ERROR(val code: String) : BackendStatus()
}

/** The engine's backend sign-in seam; the Android runtime backs it with [com.hopa.embed.link.BackendSignIn]. */
internal interface BackendAuth {
    fun configure(config: BackendConfig)
    fun status(): BackendStatus
    fun signIn(callback: (BackendStatus) -> Unit)
    fun signOut()
}

/** No host auth is wired: release builds have no issuer until D1 is built (FR-010). */
internal class UnavailableBackendAuth : BackendAuth {
    private val status = AtomicReference<BackendStatus>(BackendStatus.SIGNED_OUT)

    override fun configure(config: BackendConfig) = Unit

    override fun status(): BackendStatus = status.get()

    override fun signIn(callback: (BackendStatus) -> Unit) {
        val failed = BackendStatus.ERROR(NO_ISSUER)
        status.set(failed)
        runCatching { callback(failed) }
    }

    override fun signOut() {
        status.set(BackendStatus.SIGNED_OUT)
    }

    private companion object {
        const val NO_ISSUER = "NO_ISSUER"
    }
}
