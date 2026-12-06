package com.hopa.capabilities.accessibility.state

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ForegroundPickTest {

    @Test
    fun `the app behind an overlay is the foreground app`() {
        val chosen = ForegroundPick.choose(
            listOf(
                window("com.hopa.android", application = false, active = true, own = true),
                window("com.android.chrome", application = true, active = false, own = false),
            ),
        )

        assertEquals("com.android.chrome", chosen)
    }

    @Test
    fun `an active app wins over another visible app`() {
        val chosen = ForegroundPick.choose(
            listOf(
                window("com.android.chrome", application = true, active = false, own = false),
                window("com.android.settings", application = true, active = true, own = false),
            ),
        )

        assertEquals("com.android.settings", chosen)
    }

    @Test
    fun `the launcher is an application window`() {
        val chosen = ForegroundPick.choose(
            listOf(window("com.miui.home", application = true, active = true, own = false)),
        )

        assertEquals("com.miui.home", chosen)
    }

    @Test
    fun `HOPA's own windows are never the app in front`() {
        val chosen = ForegroundPick.choose(
            listOf(
                window("com.hopa.android", application = true, active = true, own = true),
                window("com.hopa.android", application = false, active = false, own = true),
            ),
        )

        assertEquals("", chosen)
    }

    @Test
    fun `an input method alone is not an app`() {
        val chosen = ForegroundPick.choose(
            listOf(
                window("com.google.android.inputmethod.latin", application = false, active = true, own = false),
            ),
        )

        assertEquals("", chosen)
    }

    @Test
    fun `HOPA's own activity in front counts as own app`() {
        val inFront = ForegroundPick.ownAppActive(
            listOf(
                window("com.hopa.android", application = true, active = true, own = true),
                window("com.hopa.android", application = false, active = false, own = true),
            ),
        )

        assertEquals(true, inFront)
    }

    @Test
    fun `HOPA's overlay over another app is not HOPA in front`() {
        val inFront = ForegroundPick.ownAppActive(
            listOf(
                window("com.hopa.android", application = false, active = true, own = true),
                window("com.android.chrome", application = true, active = false, own = false),
            ),
        )

        assertEquals(false, inFront)
    }

    @Test
    fun `another app in front is not HOPA in front`() {
        val inFront = ForegroundPick.ownAppActive(
            listOf(window("com.android.settings", application = true, active = true, own = false)),
        )

        assertEquals(false, inFront)
    }

    private fun window(
        packageName: String,
        application: Boolean,
        active: Boolean,
        own: Boolean,
    ): ForegroundPick.Window = ForegroundPick.Window(
        packageName = packageName,
        application = application,
        active = active,
        own = own,
    )
}
