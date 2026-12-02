package com.hopa.backend.files.client

/** One binary HTTP answer: the status and the body bytes (empty when there are none). */
data class HttpBytes(
    val status: Int,
    val bytes: ByteArray,
)
