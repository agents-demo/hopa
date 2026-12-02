package com.hopa.stores

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The providers this build knows.
 *
 * Release providers ship in the APK ([bundled]); a provider in a writable file
 * is honoured only by a debug build, so a release cannot be pointed at a new
 * host and a model cannot send a token somewhere else. The file is data
 * (`{"providers":[...]}`), never code. A missing or broken source is empty, so
 * the UI can say "no provider configured" instead of crashing.
 */
class OAuthProviderStore(
    private val file: File? = null,
    private val bundled: String = "",
    private val allowFile: Boolean = true,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun all(): List<OAuthProvider> {
        val merged = LinkedHashMap<String, OAuthProvider>()
        parse(bundled).forEach { merged[it.id.lowercase()] = it }
        if (allowFile) {
            // A debug provider may override a bundled one (a local sandbox) or
            // add a new one. A release passes no file at all.
            val fromFile = file?.let { path ->
                parse(runCatching { path.readText() }.getOrDefault(""))
            }.orEmpty()
            fromFile.forEach { merged[it.id.lowercase()] = it }
        }
        return merged.values.filter { it.id.isNotBlank() }
    }

    fun byId(id: String): OAuthProvider? = all().firstOrNull { it.id.equals(id, ignoreCase = true) }

    private fun parse(text: String): List<OAuthProvider> {
        if (text.isBlank()) {
            return emptyList()
        }
        return runCatching {
            json.decodeFromString<ProvidersFile>(text).providers
        }.getOrDefault(emptyList())
    }

    @Serializable
    private data class ProvidersFile(
        val version: Int = 1,
        val providers: List<OAuthProvider> = emptyList(),
    )
}
