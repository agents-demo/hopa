package com.hopa.backend.files.client

import com.hopa.backend.board.client.HttpAnswer

/**
 * [FileHttp] over canned answers, for client tests that need a deterministic
 * transport without a socket. Mirrors the board fakes: a refusal is an answer
 * with its status, never a throw, and every call is recorded for assertions.
 */
class FakeFileHttp(
    private val uploads: MutableMap<String, HttpAnswer> = mutableMapOf(),
    private val downloads: MutableMap<String, HttpBytes> = mutableMapOf(),
) : FileHttp {
    val posted = mutableListOf<Pair<String, ByteArray>>()
    val fetched = mutableListOf<String>()

    override suspend fun postBytes(path: String, bytes: ByteArray): HttpAnswer {
        posted += path to bytes
        return uploads[path] ?: HttpAnswer(500, "")
    }

    override suspend fun getBytes(path: String): HttpBytes {
        fetched += path
        return downloads[path] ?: HttpBytes(404, ByteArray(0))
    }
}
