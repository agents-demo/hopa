package com.hopa.stores

import kotlinx.serialization.json.Json
import java.io.File

/**
 * Linked accounts on disk. The file holds provider, app, scopes and timestamps
 * only; the token stays in [SecretStore]. A revoked account stays visible with
 * no scopes so the UI can show it, and every check fails closed.
 */
class LinkedAccountStore(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun link(provider: String, app: String, scopes: List<String>, expiresAt: Long = 0): LinkedAccount {
        val cleaned = scopes.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val account = LinkedAccount(
            provider = provider,
            app = app,
            scopes = cleaned,
            linkedAt = now(),
            expiresAt = expiresAt,
        )
        write(all().filterNot { it.provider.equals(provider, ignoreCase = true) } + account)
        return account
    }

    fun revoke(provider: String) {
        write(
            all().map {
                if (it.provider.equals(provider, ignoreCase = true)) {
                    it.copy(scopes = emptyList(), revokedAt = now())
                } else {
                    it
                }
            },
        )
    }

    /**
     * A refresh extended the token: move the visible expiry with it, so `may`
     * does not start refusing while the keystore still holds a working token.
     */
    fun renew(provider: String, expiresAt: Long) {
        write(
            all().map {
                if (it.provider.equals(provider, ignoreCase = true)) {
                    it.copy(expiresAt = expiresAt)
                } else {
                    it
                }
            },
        )
    }

    fun list(): List<LinkedAccount> = all().sortedByDescending { it.linkedAt }

    /** Fails closed: no record, no scope, expired or revoked means no. */
    fun may(provider: String, scope: String): Boolean {
        val account = all().firstOrNull { it.provider.equals(provider, ignoreCase = true) }
            ?: return false
        return account.active(now()) && account.covers(scope)
    }

    private fun all(): List<LinkedAccount> {
        if (!file.exists()) {
            return emptyList()
        }
        return runCatching { json.decodeFromString<List<LinkedAccount>>(file.readText()) }
            .getOrDefault(emptyList())
    }

    private fun write(accounts: List<LinkedAccount>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(accounts))
        }
    }

    /** Forget every linked account; the keystore token is cleared by unlink. */
    fun clear() {
        write(emptyList())
    }
}
