package com.hopa.stores

/** What the provider sent back to `hopa://oauth`: a code or an error, plus state. */
data class OAuthRedirect(
    val code: String,
    val state: String,
    val error: String = "",
)
