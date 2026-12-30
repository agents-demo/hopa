package com.hopa.embed.link.session

import com.hopa.backend.pairing.BackendCredentials
import com.hopa.backend.pairing.BackendPairing
import com.hopa.backend.pairing.BackendPairingFailure
import com.hopa.backend.pairing.BackendUrls
import com.hopa.backend.pairing.PairingLink
import com.hopa.backend.pairing.X25519Keys
import com.hopa.stores.SettingsRepository
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The stored gateway identity: claim a pairing, read what is saved and rotate
 * the tokens. Pairing writes only after the claim succeeds, so a refused or
 * unreachable gateway leaves the previous device exactly as it was.
 *
 * [refreshGate] serializes refreshes so two callers cannot present the same
 * single-use refresh token; [credentialGate] is the shared credential write
 * lock (also used by sign-in and sign-out) so a refresh cannot resurrect tokens
 * after sign-out and no writer leaves a torn tuple.
 */
internal class BackendIdentity(
    private val settings: SettingsRepository,
    private val refreshGate: Mutex = Mutex(),
    private val credentialGate: Mutex = Mutex(),
    private val pairingFactory: (String) -> BackendPairing,
) {
    suspend fun claim(
        link: PairingLink,
        deviceName: String,
        pushToken: String?,
    ): BackendCredentials {
        val keys = X25519Keys.generate()
        val publicKey = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(X25519Keys.publicKeyBytes(keys.public))
        val credentials = pairingFactory(link.gatewayUrl).claim(
            link = link,
            name = deviceName,
            publicKey = publicKey,
            pushToken = pushToken,
        )
        persist(credentials, X25519Keys.privateKeyBase64(keys.private))
        return credentials
    }

    suspend fun stored(): BackendCredentials? = snapshot()?.toCredentials()

    /** A refresh carries new tokens only; the stored identity fills the blanks. */
    suspend fun refresh(): BackendCredentials? {
        val before = snapshot() ?: return null
        return refreshGate.withLock {
            val current = snapshot() ?: return@withLock null
            if (current.refreshToken != before.refreshToken || current.deviceId != before.deviceId) {
                // Another caller rotated the tokens while this one waited.
                return@withLock current.toCredentials()
            }
            try {
                // The gateway rotates the pair when it answers. A stop or reconnect in
                // this window must not cancel the persist: the rotated refresh token is
                // the only copy, and presenting the old one again revokes the family.
                withContext(NonCancellable) {
                    val refreshed = pairingFactory(current.backendUrl).refresh(current.refreshToken)
                    credentialGate.withLock {
                        val latest = snapshot()
                        if (latest == null ||
                            latest.refreshToken != current.refreshToken ||
                            latest.deviceId != current.deviceId
                        ) {
                            // Signed out or re-paired while the request was in flight.
                            null
                        } else {
                            val merged = refreshed.copy(
                                deviceId = refreshed.deviceId.ifBlank { latest.deviceId },
                                groupId = refreshed.groupId.ifBlank { latest.groupId },
                                // Keep the socket URL: the stored URL may still be an HTTP origin.
                                gatewayUrl = BackendUrls.gatewayUrl(latest.backendUrl),
                            )
                            settings.setBackendAccessToken(merged.accessToken)
                            settings.setBackendRefreshToken(merged.refreshToken)
                            merged
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refused: BackendPairingFailure.Refused) {
                // The token itself was refused: only pairing again can help.
                null
            }
        }
    }

    private suspend fun snapshot(): StoredSnapshot? {
        val current = settings.settings.first()
        val refresh = settings.backendRefreshToken()
        if (current.backendDeviceId.isBlank() || current.backendUrl.isBlank() || refresh.isBlank()) {
            return null
        }
        return StoredSnapshot(
            deviceId = current.backendDeviceId,
            groupId = current.backendGroupId,
            backendUrl = current.backendUrl,
            accessToken = settings.backendAccessToken(),
            refreshToken = refresh,
        )
    }

    private suspend fun persist(credentials: BackendCredentials, privateKey: String) {
        credentialGate.withLock {
            withContext(NonCancellable) {
                // Tokens first: the identity write wakes the session, so it must land
                // with a complete credential.
                settings.setBackendAccessToken(credentials.accessToken)
                settings.setBackendRefreshToken(credentials.refreshToken)
                settings.setBackendPrivateKey(privateKey)
                settings.update { current ->
                    val rePaired = current.backendDeviceId != credentials.deviceId ||
                        current.backendGroupId != credentials.groupId
                    val next = current.copy(
                        backendUrl = credentials.gatewayUrl,
                        backendDeviceId = credentials.deviceId,
                        backendGroupId = credentials.groupId,
                    )
                    if (!rePaired) {
                        next
                    } else {
                        // Another group's cursor would sit above this one's earliest
                        // ops, and its title record is not this group's history.
                        next.copy(
                            backendSyncSeq = 0,
                            backendSyncGroupId = "",
                            backendSyncDeviceId = "",
                            backendSyncedTitles = "",
                            backendSyncedTitlesGroupId = "",
                        )
                    }
                }
                // The tokens landed before the identity, so the tuple is only whole now.
                // The bump closes the common tear: a pass that read the old tokens and
                // checks after this line aborts. It does not close two windows — a pass
                // whose whole read falls between the identity write and this line, and a
                // process kill in that same gap, which leaves the tear on disk with an
                // unchanged epoch. Both are a few store writes wide and need a
                // coincident trigger; the cost if hit is a pass sealed under the old
                // group key, which peers cannot open and which wedges that log.
                settings.bumpBackendCredentialEpoch()
            }
        }
    }

    private data class StoredSnapshot(
        val deviceId: String,
        val groupId: String,
        val backendUrl: String,
        val accessToken: String,
        val refreshToken: String,
    ) {
        fun toCredentials(): BackendCredentials = BackendCredentials(
            deviceId = deviceId,
            groupId = groupId,
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAt = "",
            gatewayUrl = BackendUrls.gatewayUrl(backendUrl),
        )
    }
}
