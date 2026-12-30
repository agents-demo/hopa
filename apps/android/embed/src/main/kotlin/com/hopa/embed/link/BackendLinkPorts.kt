package com.hopa.embed.link

import com.hopa.capabilities.device.UnavailableDevicePort
import com.hopa.embed.link.remote.ReceivedFileNotifier
import com.hopa.embed.link.remote.RemoteScreenState
import com.hopa.embed.link.session.PushTokenSource
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.stores.AppSettings
import com.hopa.stores.TokenBudget

/**
 * The narrow host seam for the embedded backend link (003 FR-013).
 *
 * Everything app-only stays behind a port: the push registration token and its
 * fetch, notification hooks, the file-offer fallback, the foreground flag, the
 * surface stack the remote task resolves, the watch status card, the daily
 * token budget instance and the sync hint. HOPA's app implements these; :embed
 * supplies safe stubs (and a file-backed budget) when no host does.
 */
class BackendLinkPorts(
    val pushToken: PushTokenSource = PushTokenSource.NONE,
    val pushTokenFetch: suspend () -> Boolean = { false },
    val postApproval: () -> Unit = {},
    val receivedFileNotifier: ReceivedFileNotifier = ReceivedFileNotifier.NONE,
    val foreground: () -> Boolean = { true },
    val deviceName: String = "",
    val appVersion: String = "",
    /** Reports a remote run's start/end for the host's watch and widget card. */
    val remoteRunStatus: (running: Boolean, line: String) -> Unit = { _, _ -> },
    /** The host's token budget so remote runs share its daily/per-turn caps. */
    val tokenBudget: TokenBudget? = null,
    val surfaces: suspend (AppSettings) -> ScreenSourceDevice = { noSurface() },
    val screen: (AppSettings) -> RemoteScreenState = {
        RemoteScreenState(
            screenOn = true,
            keyguardLocked = false,
            accessibilityOn = false,
            accessibilityBound = false,
        )
    },
    val releaseSurface: () -> Unit = {},
    val onSyncChanged: suspend (Long) -> Unit = {},
) {
    private companion object {
        fun noSurface(): ScreenSourceDevice = ScreenSourceDevice(
            sources = emptyList(),
            fallback = UnavailableDevicePort(),
        )
    }
}
