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
        "password",
        "passcode",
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

    fun isSensitivePackage(packageName: String): Boolean {
        val name = packageName.trim().lowercase()
        if (name.isEmpty()) {
            return false
        }
        return packages.any { name == it || name.startsWith("$it.") }
    }

    fun isSensitiveText(text: String): Boolean {
        val lower = text.lowercase()
        return words.any { lower.contains(it) }
    }

    /** True when either the package or the visible wording marks the screen. */
    fun isBlocked(packageName: String, text: String): Boolean = isSensitivePackage(packageName) ||
        isSensitiveText(text)

    /** A bounded marker the model sees instead of the screen. */
    fun blockedText(): String = "SENSITIVE SCREEN: HOPA does not read or capture " +
        "banking, password or one-time-code screens."
}
