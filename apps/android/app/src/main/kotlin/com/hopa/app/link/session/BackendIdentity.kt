package com.hopa.app.link.session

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
import kotlinx.coroutines.withContext

/**
 * The stored gateway identity: claim a pairing, read what is saved and rotate
 * the tokens. Pairing writes only after the claim succeeds, so a refused or
 * unreachable gateway leaves the previous device exactly as it was.
 */
internal class BackendIdentity(
    private val settings: SettingsRepository,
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

    suspend fun stored(): BackendCredentials? {
        val current = settings.settings.first()
        if (current.backendDeviceId.isBlank() || current.backendUrl.isBlank()) {
            return null
        }
        val access = settings.backendAccessToken()
        val refresh = settings.backendRefreshToken()
        if (access.isBlank() || refresh.isBlank()) {
            return null
        }
        return BackendCredentials(
            deviceId = current.backendDeviceId,
            householdId = current.backendHouseholdId,
            accessToken = access,
            refreshToken = refresh,
            expiresAt = "",
            // Sign-up stores an HTTP origin; the socket needs `/v1/gateway`.
            gatewayUrl = BackendUrls.gatewayUrl(current.backendUrl),
        )
    }

    /** A refresh carries new tokens only; the stored identity fills the blanks. */
    suspend fun refresh(): BackendCredentials? {
        val saved = settings.backendRefreshToken()
        if (saved.isBlank()) {
            return null
        }
        val current = settings.settings.first()
        if (current.backendUrl.isBlank()) {
            return null
        }
        // The gateway rotates the pair when it answers. A stop or reconnect in
        // this window must not cancel the persist: the rotated refresh token is
        // the only copy, and presenting the old one again revokes the family.
        return try {
            withContext(NonCancellable) {
                val refreshed = pairingFactory(current.backendUrl).refresh(saved)
                val merged = refreshed.copy(
                    deviceId = refreshed.deviceId.ifBlank { current.backendDeviceId },
                    householdId = refreshed.householdId.ifBlank { current.backendHouseholdId },
                    // Keep the socket URL: the stored URL may still be an HTTP origin.
                    gatewayUrl = BackendUrls.gatewayUrl(current.backendUrl),
                )
                settings.setBackendAccessToken(merged.accessToken)
                settings.setBackendRefreshToken(merged.refreshToken)
                merged
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refused: BackendPairingFailure.Refused) {
            // The token itself was refused: only pairing again can help.
            null
        }
    }

    private suspend fun persist(credentials: BackendCredentials, privateKey: String) {
        // Tokens first: the identity write wakes the session, so it must land
        // with a complete credential.
        settings.setBackendAccessToken(credentials.accessToken)
        settings.setBackendRefreshToken(credentials.refreshToken)
        settings.setBackendPrivateKey(privateKey)
        settings.update { current ->
            val rePaired = current.backendDeviceId != credentials.deviceId ||
                current.backendHouseholdId != credentials.householdId
            val next = current.copy(
                backendUrl = credentials.gatewayUrl,
                backendDeviceId = credentials.deviceId,
                backendHouseholdId = credentials.householdId,
            )
            if (!rePaired) {
                next
            } else {
                // Another household's cursor would sit above this one's earliest
                // ops, and its title record is not this household's history.
                next.copy(
                    backendSyncSeq = 0,
                    backendSyncHouseholdId = "",
                    backendSyncDeviceId = "",
                    backendSyncedTitles = "",
                    backendSyncedTitlesHouseholdId = "",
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
        // household key, which peers cannot open and which wedges that log.
        settings.bumpBackendCredentialEpoch()
    }
}
