package com.hopa.embed

import com.hopa.contracts.ports.DevicePort
import com.hopa.stores.AppSettings

/** The phone-side inputs one embedded turn needs before it can run. */
internal data class EmbeddedTurnContext(
    val device: DevicePort,
    val surfaceName: String,
    val screenAccess: Boolean,
    val settings: AppSettings,
)
