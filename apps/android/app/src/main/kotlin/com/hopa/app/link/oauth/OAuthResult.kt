package com.hopa.app.link.oauth

import com.hopa.stores.LinkedAccount

/** The outcome of one authorization response. */
sealed interface OAuthResult {
    data class Linked(val account: LinkedAccount) : OAuthResult

    data class Failed(val message: String) : OAuthResult
}
