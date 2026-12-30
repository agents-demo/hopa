package com.hopa.app.link

import android.content.Context
import com.google.firebase.FirebaseApp
import com.hopa.app.BuildConfig
import com.hopa.app.link.push.PushTokenFetch
import com.hopa.app.service.AppVisibility
import com.hopa.app.service.Notifier
import com.hopa.app.service.WatchStatus
import com.hopa.embed.link.BackendLinkPorts
import com.hopa.embed.link.remote.ReceivedFileNotifier
import com.hopa.embed.link.remote.RemoteScreenState
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.stores.AppSettings
import com.hopa.stores.TokenBudget

/**
 * HOPA's implementation of the embed backend-link ports: FCM token and fetch,
 * approval/file notifications, foreground flag, and the app's own surface stack
 * so a delivered task is planned and driven exactly like a local chat turn.
 */
class AppLinkPorts(
    private val context: () -> Context,
    private val surfaces: suspend (AppSettings) -> ScreenSourceDevice,
    private val screen: (AppSettings) -> RemoteScreenState,
    private val releaseSurface: () -> Unit,
    private val onSyncChanged: suspend (Long) -> Unit,
    private val tokenBudget: TokenBudget? = null,
    private val remoteRunStatus: (Boolean, String) -> Unit = { running, line ->
        WatchStatus.publish(
            context(),
            WatchStatus.payload(
                state = if (running) WatchStatus.WORKING else WatchStatus.IDLE,
                line = line,
                startedAt = if (running) System.currentTimeMillis() else 0L,
            ),
        )
    },
) {
    fun build(): BackendLinkPorts = BackendLinkPorts(
        pushToken = FirebasePushTokenSource,
        pushTokenFetch = {
            FirebaseApp.getApps(context()).isNotEmpty() && PushTokenFetch.load()
        },
        postApproval = { Notifier.postApproval(context()) },
        receivedFileNotifier = ReceivedFileNotifier { Notifier.postReceivedFile(context()) },
        foreground = { AppVisibility.foreground },
        deviceName = android.os.Build.MODEL.orEmpty(),
        appVersion = BuildConfig.VERSION_NAME,
        remoteRunStatus = remoteRunStatus,
        tokenBudget = tokenBudget,
        surfaces = surfaces,
        screen = screen,
        releaseSurface = releaseSurface,
        onSyncChanged = onSyncChanged,
    )
}
