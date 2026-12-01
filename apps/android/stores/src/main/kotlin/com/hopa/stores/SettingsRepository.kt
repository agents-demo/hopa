package com.hopa.stores

import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    val settings: Flow<AppSettings>

    suspend fun update(transform: (AppSettings) -> AppSettings)

    suspend fun modelKey(): String

    /** True when a model key is stored, even if it cannot be decrypted. */
    suspend fun hasModelKey(): Boolean

    suspend fun setModelKey(value: String)

    suspend fun bridgeToken(): String

    suspend fun setBridgeToken(value: String)

    suspend fun bridgeRefresh(): String

    suspend fun setBridgeRefresh(value: String)

    suspend fun backendAccessToken(): String

    suspend fun setBackendAccessToken(value: String)

    suspend fun backendRefreshToken(): String

    suspend fun setBackendRefreshToken(value: String)

    suspend fun backendPrivateKey(): String

    suspend fun setBackendPrivateKey(value: String)

    /**
     * The household content key this phone generated at sign-up. It lives in
     * the secret store next to the other backend secrets, never in [AppSettings]
     * or the backend credentials.
     */
    suspend fun backendContentKey(): String

    suspend fun setBackendContentKey(value: String)

    /**
     * The last sync seq the op log was applied up to, with the household and
     * device that wrote it. The owner belongs beside the seq: a cursor from
     * another pairing would sit above this one's earliest ops.
     */
    suspend fun setBackendSyncState(seq: Long, householdId: String, deviceId: String) = update {
        it.copy(
            backendSyncSeq = seq,
            backendSyncHouseholdId = householdId,
            backendSyncDeviceId = deviceId,
        )
    }

    /**
     * The titles the server is known to hold, as JSON `{"threadId":"title"}`,
     * with the household that record describes. A title missing here, or
     * different from the local one, is the only reason a `thread.upsert` is
     * pushed; it survives a restart.
     */
    suspend fun setBackendSyncedTitles(value: String, householdId: String) = update {
        it.copy(
            backendSyncedTitles = value,
            backendSyncedTitlesHouseholdId = householdId,
        )
    }

    /**
     * Marks the stored credential tuple (identity, tokens, key) as new. A pass
     * captures the epoch before its reads and checks it after: a bump means a
     * claim, a sign-up or a sign-out wrote part of the tuple in between, so the
     * pass would act on a torn identity/token/key and must not send.
     */
    suspend fun bumpBackendCredentialEpoch() = update {
        it.copy(backendCredentialEpoch = it.backendCredentialEpoch + 1)
    }

    /**
     * The Ed25519 seed that signs this phone's approval answers (ADR-0032),
     * base64. Blank until the first answer creates it. A store that cannot
     * keep it returns blank: each answer then signs with a new key, which the
     * asking PC refuses once it pinned one, so forgetting fails closed.
     */
    suspend fun approvalSigningKey(): String = ""

    suspend fun setApprovalSigningKey(value: String) = Unit

    /** Forget the gateway pairing: tokens and key, plus the identity fields. */
    suspend fun clearBackend()
}
