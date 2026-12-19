package com.hopa.embed.overlay

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EntryTargetTest {

    @Test
    fun `an app different from the launcher is pinned`() {
        assertTrue(
            EntryTarget.isPinned(
                foreground = "com.android.chrome",
                ownPackage = "com.hopa.android",
                homePackage = "com.android.launcher3",
            ),
        )
    }

    @Test
    fun `the launcher is not pinned`() {
        assertFalse(
            EntryTarget.isPinned(
                foreground = "com.android.launcher3",
                ownPackage = "com.hopa.android",
                homePackage = "com.android.launcher3",
            ),
        )
    }

    @Test
    fun `HOPA itself is not pinned`() {
        assertFalse(
            EntryTarget.isPinned(
                foreground = "com.hopa.android",
                ownPackage = "com.hopa.android",
                homePackage = "com.android.launcher3",
            ),
        )
    }

    @Test
    fun `a blank foreground is not pinned`() {
        assertFalse(
            EntryTarget.isPinned(
                foreground = "",
                ownPackage = "com.hopa.android",
                homePackage = "com.android.launcher3",
            ),
        )
    }

    @Test
    fun `a whitespace foreground is not pinned`() {
        assertFalse(
            EntryTarget.isPinned(
                foreground = "   ",
                ownPackage = "com.hopa.android",
                homePackage = "com.android.launcher3",
            ),
        )
    }
}
