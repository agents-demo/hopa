package com.hopa.app.link

import com.hopa.app.service.AppVisibility
import com.hopa.capabilities.device.UnavailableDevicePort
import com.hopa.embed.link.remote.RemoteScreenState
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.stores.AppSettings
import com.hopa.stores.TokenBudget
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppLinkPortsTest {
    @Test
    fun `the app ports wire its push token foreground flag and surface hooks into embed`() = runBlocking {
        var released = 0
        var synced: Long? = null
        var resolvedPath = ""
        var screenedPath = ""
        var status: Pair<Boolean, String>? = null
        val budget = TokenBudget(perTurn = 10, perDay = 20)
        val app = AppLinkPorts(
            context = { error("the notification hooks are not called here") },
            surfaces = { settings ->
                resolvedPath = settings.screenPath
                ScreenSourceDevice(emptyList(), UnavailableDevicePort())
            },
            screen = { settings ->
                screenedPath = settings.screenPath
                RemoteScreenState(true, false, false, false)
            },
            releaseSurface = { released += 1 },
            onSyncChanged = { seq -> synced = seq },
            tokenBudget = budget,
            remoteRunStatus = { running, line -> status = running to line },
        )
        val ports = app.build()
        val settings = AppSettings(screenPath = "onscreen")

        assertSame(FirebasePushTokenSource, ports.pushToken)
        assertEquals(AppVisibility.foreground, ports.foreground())
        assertEquals(android.os.Build.MODEL.orEmpty(), ports.deviceName)
        assertSame(budget, ports.tokenBudget)
        ports.surfaces(settings)
        ports.screen(settings)
        ports.releaseSurface()
        ports.onSyncChanged(7L)
        ports.remoteRunStatus(true, "Starting…")

        assertEquals("onscreen", resolvedPath)
        assertEquals("onscreen", screenedPath)
        assertEquals(1, released)
        assertEquals(7L, synced)
        assertEquals(true to "Starting…", status)
    }

    @Test
    fun `the foreground flag follows the app visibility state`() {
        val ports = AppLinkPorts(
            context = { error("not called") },
            surfaces = { ScreenSourceDevice(emptyList(), UnavailableDevicePort()) },
            screen = { RemoteScreenState(true, false, false, false) },
            releaseSurface = {},
            onSyncChanged = {},
        ).build()

        AppVisibility.foreground = false
        try {
            assertFalse(ports.foreground())
            AppVisibility.foreground = true
            assertTrue(ports.foreground())
        } finally {
            AppVisibility.foreground = false
        }
    }
}
