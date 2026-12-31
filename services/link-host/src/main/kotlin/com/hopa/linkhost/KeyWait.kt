package com.hopa.linkhost

import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.crypto.KeyWrapClient
import com.hopa.backend.crypto.KeyWrapException
import com.hopa.backend.crypto.PersonalKeyWrap
import kotlinx.coroutines.CancellationException

/**
 * Polls `GET /v1/personal-key-wraps` until the phone wraps the personal key to
 * this device, unwraps it with the device key and keeps it in `personal.key`.
 * Never creates a key of its own: the phone is the key root.
 */
class KeyWait(
    private val state: RuntimeState,
    private val sessionManager: SessionManager,
    private val dataDir: DataDir,
    private val devicePrivateKey: ByteArray,
    private val events: EventWriter,
    private val diag: (String) -> Unit,
    keyWrapFactory: (String) -> KeyWrapClient = { KeyWrapClient(it) },
) {
    private val client: KeyWrapClient = keyWrapFactory(sessionManager.gatewayUrl())

    /** One poll; a successful unwrap persists the key and emits `key.ready` then `session`. */
    suspend fun pollOnce() {
        var refreshedOnce = false
        while (true) {
            val snap = state.snapshot()
            if (!snap.signedIn || snap.keyHeld) return
            val session = snap.session ?: return
            val token = session.accessToken ?: return
            val wrap = try {
                client.read(token)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: KeyWrapException) {
                if ((failure.code == AUTH || failure.status == 401) && !refreshedOnce) {
                    refreshedOnce = true
                    val outcome = sessionManager.refreshTokens()
                    if (outcome is RefreshOutcome.Refreshed) continue
                    if (outcome is RefreshOutcome.Unavailable) diag("key wait unavailable")
                    return
                }
                when {
                    failure.code == UNAVAILABLE || failure.status == 0 -> return
                    failure.code == AUTH || failure.status == 401 -> return
                    else -> {
                        diag("key wait failed: ${failure.code}")
                        return
                    }
                }
            } catch (_: Exception) {
                diag("key wait failed")
                return
            }
            if (wrap == null) return
            val contentKey = unwrap(wrap)
            if (contentKey == null) {
                diag("key wrap could not be opened")
                return
            }
            try {
                dataDir.savePersonalKey(contentKey)
            } catch (_: Exception) {
                diag("personal key could not be saved")
                return
            }
            events.keyReady()
            state.holdKey(contentKey)
            diag("key received")
            return
        }
    }

    private fun unwrap(wrap: PersonalKeyWrap): ByteArray? {
        val peer = wrap.wrapperPublicKey ?: return null
        if (peer.size != X25519_BYTES) return null
        return try {
            KeyWrap.unwrapByDevice(wrap.wrappedKey, peer, devicePrivateKey).takeIf { it.size == X25519_BYTES }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val AUTH = "E_AUTH"
        const val UNAVAILABLE = "E_UNAVAILABLE"
        const val X25519_BYTES = 32
    }
}
