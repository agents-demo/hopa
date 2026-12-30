package com.hopa.embed.link

import com.hopa.stores.SettingsRepository
import java.util.Base64

/** The group content key decoded from the secret store; only a 32-byte key is usable. */
internal object BackendContentKey {
    suspend fun of(settings: SettingsRepository): ByteArray? =
        runCatching { Base64.getDecoder().decode(settings.backendContentKey()) }
            .getOrNull()
            ?.takeIf { it.size == 32 }
}
