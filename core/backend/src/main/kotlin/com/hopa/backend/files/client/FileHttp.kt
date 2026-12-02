package com.hopa.backend.files.client

import com.hopa.backend.board.client.HttpAnswer

/**
 * The file routes' HTTP calls, behind a port so the apps run against OkHttp and
 * a client test can run against an in-process server. Paths are absolute
 * (`/v1/files/...`); the bearer is added here. A network failure throws; a
 * refused call is an answer with its status.
 */
interface FileHttp {
    /** Upload ciphertext; a 401/413/other refusal is a status answer. */
    suspend fun postBytes(path: String, bytes: ByteArray): HttpAnswer

    /** Download ciphertext; a 404 is [HttpBytes](404, empty), never a throw. */
    suspend fun getBytes(path: String): HttpBytes
}
