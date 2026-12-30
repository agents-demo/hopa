package com.hopa.backend.identity

/** The backend auth mode, selected by HOPA_AUTH_MODE. */
enum class AuthMode {
    STANDALONE,
    DIGITALMATE;

    companion object {
        const val ENV_VAR = "HOPA_AUTH_MODE"

        fun fromEnvironment(env: Map<String, String> = System.getenv()): AuthMode =
            parse(env[ENV_VAR])

        fun parse(raw: String?): AuthMode = when (raw) {
            null, "standalone" -> STANDALONE
            "digitalmate" -> DIGITALMATE
            else -> throw IllegalArgumentException(
                "HOPA_AUTH_MODE must be standalone or digitalmate, got: $raw",
            )
        }
    }
}

/** The uniform 404 body for routes switched off by the current auth mode. */
internal const val AUTH_MODE_MESSAGE = "this route is not available in the current auth mode"
