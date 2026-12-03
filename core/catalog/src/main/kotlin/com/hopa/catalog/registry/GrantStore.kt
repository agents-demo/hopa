package com.hopa.catalog.registry

import java.io.File
import kotlinx.serialization.json.Json

/**
 * Grants on disk. The file holds scopes and timestamps only; tokens never live
 * here. A revoked grant stays visible (with no scopes) so the consent screen can
 * show it, and every check fails closed.
 */
class GrantStore(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Appended next to grants.json; there is no API to clear it from a run. */
    private val auditFile = File(file.parentFile, "grant-audit.txt")

    fun grant(app: String, scopes: List<String>, expiresAt: Long = 0): AuthGrant {
        val cleaned = scopes.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val grant = AuthGrant(
            app = app,
            scopes = cleaned,
            grantedAt = now(),
            expiresAt = expiresAt,
        )
        write(all().filterNot { it.app.equals(app, ignoreCase = true) } + grant)
        return grant
    }

    fun revoke(app: String) {
        write(
            all().map {
                if (it.app.equals(app, ignoreCase = true)) {
                    it.copy(scopes = emptyList(), revokedAt = now())
                } else {
                    it
                }
            },
        )
    }

    fun list(): List<AuthGrant> = all().sortedByDescending { it.grantedAt }

    /**
     * One line per action that a grant allowed. The line carries the app, the
     * scope, the action id, the run and the step; never a prompt, a token or a
     * screen body.
     */
    fun audit(
        app: String,
        scope: String,
        action: String,
        runId: String,
        step: Int,
        at: Long = now(),
        provider: String = "",
        status: Int = 0,
    ) {
        if (!may(app, scope)) {
            return
        }
        runCatching {
            auditFile.parentFile?.mkdirs()
            auditFile.appendText("$at\t$app\t$scope\t$action\t$runId\t$step\t$provider\t$status\n")
        }
    }

    /** Fails closed: no record, no scope, expired or revoked means no. */
    fun may(app: String, scope: String): Boolean {
        val record = all().firstOrNull { it.app.equals(app, ignoreCase = true) }
            ?: return false
        return record.active(now()) && record.covers(scope)
    }

    private fun all(): List<AuthGrant> {
        if (!file.exists()) {
            return emptyList()
        }
        return runCatching {
            json.decodeFromString<List<AuthGrant>>(file.readText())
        }.getOrDefault(emptyList())
    }

    private fun write(grants: List<AuthGrant>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(grants))
        }
    }

    /** Forget every consent record; the audit file stays as the history. */
    fun clear() {
        write(emptyList())
    }
}
