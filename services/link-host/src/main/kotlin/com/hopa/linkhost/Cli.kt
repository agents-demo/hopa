package com.hopa.linkhost

import java.net.URI
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths

/** Parsed command line of the link host. */
data class CliConfig(
    val dataDir: Path,
    val backend: String,
    val assertionFile: Path?,
    val issuerUrl: String?,
    val name: String,
)

sealed interface CliParse {
    data class Ok(val config: CliConfig) : CliParse

    data class Error(val message: String) : CliParse
}

/** The command line contract: `--data-dir`, `--backend`, one assertion source and an optional name. */
object Cli {
    const val DEFAULT_NAME = "DigitalMate server"
    private const val MAX_NAME_CHARS = 100

    fun parse(args: Array<String>): CliParse {
        var dataDirRaw: String? = null
        var backendRaw: String? = null
        var assertionFileRaw: String? = null
        var issuerUrlRaw: String? = null
        var nameRaw: String? = null
        val seen = mutableSetOf<String>()
        var index = 0
        while (index < args.size) {
            val arg = args[index]
            val (option, inlineValue) = if (arg.startsWith("--") && arg.contains('=')) {
                arg.substringBefore('=') to arg.substringAfter('=')
            } else {
                arg to null
            }
            if (!option.startsWith("--")) {
                return CliParse.Error("unexpected argument: $arg")
            }
            if (!seen.add(option)) {
                return CliParse.Error("duplicate option: $option")
            }
            val value = if (inlineValue != null) {
                inlineValue
            } else {
                if (index + 1 >= args.size || args[index + 1].startsWith("--")) {
                    return CliParse.Error("$option needs a value")
                }
                index += 1
                args[index]
            }
            when (option) {
                "--data-dir" -> dataDirRaw = value
                "--backend" -> backendRaw = value
                "--assertion-file" -> assertionFileRaw = value
                "--issuer-url" -> issuerUrlRaw = value
                "--name" -> nameRaw = value
                else -> return CliParse.Error("unknown option: $option")
            }
            index += 1
        }

        val dataDirValue = dataDirRaw ?: return CliParse.Error("--data-dir is required")
        val backendValue = backendRaw ?: return CliParse.Error("--backend is required")
        if (dataDirValue.isBlank()) return CliParse.Error("--data-dir must not be blank")
        if (assertionFileRaw != null && issuerUrlRaw != null) {
            return CliParse.Error("use either --assertion-file or --issuer-url, not both")
        }
        if (assertionFileRaw == null && issuerUrlRaw == null) {
            return CliParse.Error("one of --assertion-file or --issuer-url is required")
        }
        validateBackend(backendValue)?.let { return CliParse.Error(it) }
        if (issuerUrlRaw != null) {
            validateIssuerUrl(issuerUrlRaw)?.let { return CliParse.Error(it) }
        }
        val name = (nameRaw ?: DEFAULT_NAME).trim()
        if (name.isEmpty() || name.length > MAX_NAME_CHARS) {
            return CliParse.Error("--name must be 1..$MAX_NAME_CHARS characters")
        }
        val dataDir = try {
            Paths.get(dataDirValue)
        } catch (_: InvalidPathException) {
            return CliParse.Error("--data-dir is not a valid path")
        }
        val assertionFile = assertionFileRaw?.let { raw ->
            if (raw.isBlank()) return CliParse.Error("--assertion-file must not be blank")
            try {
                Paths.get(raw)
            } catch (_: InvalidPathException) {
                return CliParse.Error("--assertion-file is not a valid path")
            }
        }
        return CliParse.Ok(
            CliConfig(
                dataDir = dataDir,
                backend = backendValue.trim(),
                assertionFile = assertionFile,
                issuerUrl = issuerUrlRaw?.trim(),
                name = name,
            ),
        )
    }

    private fun validateBackend(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return "--backend must not be blank"
        val uri = runCatching { URI(text) }.getOrNull() ?: return "--backend is not a valid URL"
        val host = uri.host?.removeSurrounding("[", "]")?.lowercase()
        if (host.isNullOrBlank()) return "--backend URL needs a host"
        return when (uri.scheme?.lowercase()) {
            "https" -> null
            "http" -> if (isLoopbackHost(host)) null else "--backend http is allowed only on loopback"
            else -> "--backend must use https, or http on loopback"
        }
    }

    private fun validateIssuerUrl(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return "--issuer-url must not be blank"
        val uri = runCatching { URI(text) }.getOrNull() ?: return "--issuer-url is not a valid URL"
        val host = uri.host?.removeSurrounding("[", "]")?.lowercase()
        if (host.isNullOrBlank()) return "--issuer-url URL needs a host"
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return "--issuer-url must use http or https"
        }
        if (!isLoopbackHost(host)) return "--issuer-url must be on loopback"
        return null
    }

    /** Same loopback rule as the backend JWKS and the dev issuer. */
    fun isLoopbackHost(host: String): Boolean {
        val normalized = host.lowercase().removeSurrounding("[", "]")
        if (normalized == "localhost" || normalized == "::1") return true
        val parts = normalized.split('.')
        if (parts.size != 4 || parts[0] != "127") return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) && part.toInt() in 0..255
        }
    }
}
