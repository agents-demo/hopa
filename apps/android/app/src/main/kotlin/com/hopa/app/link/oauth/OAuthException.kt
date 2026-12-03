package com.hopa.app.link.oauth

/**
 * A provider refusal or a malformed response.
 *
 * The message carries the HTTP status and the provider's error code only; it
 * never includes a token or a response body, so it is safe to show or log.
 */
class OAuthException(
    message: String,
    val status: Int = 0,
) : Exception(message)
