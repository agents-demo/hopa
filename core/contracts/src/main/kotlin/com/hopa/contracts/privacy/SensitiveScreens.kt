package com.hopa.contracts.privacy

/**
 * The screens HOPA never reads or captures, whatever the accessibility tree
 * exposes: banking, payment, password-manager and one-time-code apps. A second
 * pass catches password/2FA wording on a screen whose package is not listed.
 *
 * The check is deliberately conservative: a false positive blocks one turn with
 * a visible reason, while a false negative would put a secret in a prompt.
 */
object SensitiveScreens {
    private val packages = listOf(
        "com.chase",
        "com.wellsfargo",
        "com.bankofamerica",
        "com.citi",
        "com.paypal",
        "com.venmo",
        "com.squareup.cash",
        "com.google.android.apps.walletnfcrel",
        "com.samsung.android.spay",
        "com.onepassword",
        "com.lastpass",
        "com.bitwarden",
        "com.google.android.apps.authenticator2",
        "com.microsoft.authenticator",
        "com.azure.authenticator",
        "com.duosecurity",
        "com.authy",
    )

    private val words = listOf(
        "one-time code",
        "verification code",
        "2-step verification",
        "two-factor",
        "seed phrase",
        "recovery phrase",
        "security code",
        "card number",
        "enter your pin",
        "cvv",
    )

    // Whole-word matches so marketing copy such as "Sync your passwords,
    // history & more" does not hide an ordinary onboarding screen, while a
    // real "Enter your password" or "Password" prompt still blocks.
    private val wholeWords = listOf(
        Regex("""\bpassword\b"""),
        Regex("""\bpasscode\b"""),
    )

    fun isSensitivePackage(packageName: String): Boolean {
        val name = packageName.trim().lowercase()
        if (name.isEmpty()) {
            return false
        }
        return packages.any { name == it || name.startsWith("$it.") }
    }

    fun isSensitiveText(text: String): Boolean {
        val lower = text.lowercase()
        return words.any { lower.contains(it) } || wholeWords.any { it.containsMatchIn(lower) }
    }

    /**
     * The Settings app names a category "Passwords & accounts" on its root and
     * subpages; a menu row is not a secret prompt. For Settings, only a real
     * credential prompt blocks reading (entering/confirming a password, PIN,
     * card or code). Every other package keeps the broad wording check.
     */
    private val credentialPrompts = listOf(
        "enter your password",
        "enter password",
        "current password",
        "new password",
        "confirm password",
        "enter your pin",
        "enter pin",
        "new pin",
        "confirm your pin",
        "confirm pin",
        "confirm new pin",
        "one-time code",
        "verification code",
        "security code",
        "2-step verification",
        "two-factor",
        "seed phrase",
        "recovery phrase",
        "card number",
        "cvv",
    )

    /** Joplin's note list is an index of titles, not a credential prompt; a note
     * titled "Password Ideas" must not hide the whole screen. Real credential
     * wording still blocks. */
    private fun isJoplinNotesList(packageName: String, lowerText: String): Boolean =
        packageName.trim().lowercase() == "net.cozic.joplin" &&
            lowerText.contains("all notes") &&
            lowerText.contains("sort notes by")

    private fun isSettingsPackage(packageName: String): Boolean {
        val name = packageName.trim().lowercase()
        return name == "com.android.settings" || name.startsWith("com.android.settings.")
    }

    /** True when either the package or the visible wording marks the screen. */
    fun isBlocked(packageName: String, text: String): Boolean {
        if (isSensitivePackage(packageName)) {
            return true
        }
        val lower = text.lowercase()
        if (isSettingsPackage(packageName) || isJoplinNotesList(packageName, lower)) {
            return credentialPrompts.any { lower.contains(it) }
        }
        return isSensitiveText(text)
    }

    /** A bounded marker the model sees instead of the screen. */
    fun blockedText(): String = "SENSITIVE SCREEN: HOPA does not read or capture " +
        "banking, password or one-time-code screens."
}
