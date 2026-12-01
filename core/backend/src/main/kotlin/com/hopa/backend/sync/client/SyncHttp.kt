package com.hopa.backend.sync.client

/**
 * The sync routes behind a port: OkHttp in the apps, an in-process fake in
 * tests. A refused call is a [SyncHttpException] with the server's code; a
 * network failure throws whatever the transport throws.
 */
interface SyncHttp {
    suspend fun push(token: String, baseUrl: String, ops: List<SealedOp>): PushAnswer

    suspend fun pull(token: String, baseUrl: String, after: Long, limit: Int): PullAnswer
}
