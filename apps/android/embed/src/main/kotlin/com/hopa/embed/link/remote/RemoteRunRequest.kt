package com.hopa.embed.link.remote

import com.hopa.embed.DeviceView
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.stores.AppSettings

/**
 * One turn a delivered task asks for. The runner owns the surface and the
 * reply, so the Android wiring can build the context outside the runner and a
 * JVM test can supply a fake. [from] labels a remote run with its sender
 * (003 FR-013); local turns have none.
 */
data class RemoteRunRequest(
    val goal: String,
    val device: ScreenSourceDevice,
    val settings: AppSettings,
    val runId: String,
    val traceId: String,
    val isCancelled: () -> Boolean = { false },
    val from: DeviceView? = null,
)
