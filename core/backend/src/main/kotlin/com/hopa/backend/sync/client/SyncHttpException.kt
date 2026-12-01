package com.hopa.backend.sync.client

/**
 * A sync call the server refused. [message] is the server's safe message and
 * never contains a payment or payload body.
 */
class SyncHttpException(
    val code: String?,
    override val message: String,
    val status: Int,
) : RuntimeException(message)
