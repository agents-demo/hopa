package com.hopa.contracts.privacy

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SensitiveScreensTest {
    @Test
    fun `banking password and one-time-code packages are sensitive`() {
        assertTrue(SensitiveScreens.isSensitivePackage("com.chase"))
        assertTrue(SensitiveScreens.isSensitivePackage("com.bitwarden"))
        assertTrue(SensitiveScreens.isSensitivePackage("com.google.android.apps.authenticator2"))
        assertTrue(SensitiveScreens.isSensitivePackage("com.chase.some.flavor"))
    }

    @Test
    fun `an ordinary package is not sensitive by name`() {
        assertFalse(SensitiveScreens.isSensitivePackage("com.google.android.apps.photos"))
        assertFalse(SensitiveScreens.isSensitivePackage(""))
    }

    @Test
    fun `password and 2fa wording marks a screen`() {
        assertTrue(SensitiveScreens.isSensitiveText("Enter your password"))
        assertTrue(SensitiveScreens.isSensitiveText("6-digit verification code"))
        assertTrue(SensitiveScreens.isSensitiveText("Card number"))
    }

    @Test
    fun `ordinary text stays clear`() {
        assertFalse(SensitiveScreens.isSensitiveText("3 hotels in Rome"))
        assertFalse(
            SensitiveScreens.isBlocked(
                "com.android.chrome",
                "Welcome to Chrome\nSync your passwords, history & more on all devices",
            ),
        )
        assertTrue(SensitiveScreens.blockedText().isNotBlank())
    }

    @Test
    fun `joplin note list with a Password Ideas title stays readable`() {
        val list = "All notes\nSort notes by\nto-do: Password Ideas"
        assertFalse(SensitiveScreens.isBlocked("net.cozic.joplin", list))
        assertTrue(SensitiveScreens.isBlocked("net.cozic.joplin", "All notes Sort notes by Enter your password"))
    }

    @Test
    fun `either signal blocks the observation`() {
        assertTrue(SensitiveScreens.isBlocked("com.chase", "Balance"))
        assertTrue(SensitiveScreens.isBlocked("com.example.app", "Enter your PIN"))
        assertFalse(SensitiveScreens.isBlocked("com.example.app", "Open the camera"))
    }

    @Test
    fun `a settings menu row that names passwords does not block the screen`() {
        val menu = "Settings\nNetwork & internet\nConnected devices\nNotifications\n" +
            "Passwords & accounts\nSecurity & privacy"
        assertFalse(SensitiveScreens.isBlocked("com.android.settings", menu))
        // A real prompt inside Settings still blocks.
        assertTrue(SensitiveScreens.isBlocked("com.android.settings", "Enter your password"))
        assertTrue(SensitiveScreens.isBlocked("com.android.settings", "Confirm new PIN"))
    }
}
