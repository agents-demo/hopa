package com.hopa.backend.files.client

import com.hopa.backend.board.client.HttpAnswer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** [FileHttp] over OkHttp, with the device's access token. */
class OkHttpFileHttp(
    private val baseUrl: String,
    private val token: suspend () -> String,
    private val client: OkHttpClient = OkHttpClient(),
) : FileHttp {
    private val octetStream = "application/octet-stream".toMediaType()

    override suspend fun postBytes(path: String, bytes: ByteArray): HttpAnswer =
        call(request(path).post(bytes.toRequestBody(octetStream)))

    override suspend fun getBytes(path: String): HttpBytes = withContext(Dispatchers.IO) {
        client.newCall(request(path).get().build()).execute().use { response ->
            if (response.code == 404) {
                HttpBytes(404, ByteArray(0))
            } else {
                HttpBytes(response.code, response.body?.bytes() ?: ByteArray(0))
            }
        }
    }

    private suspend fun request(path: String): Request.Builder =
        Request.Builder().url(baseUrl.trimEnd('/') + path).header("Authorization", "Bearer ${token()}")

    private suspend fun call(builder: Request.Builder): HttpAnswer = withContext(Dispatchers.IO) {
        client.newCall(builder.build()).execute().use { response ->
            HttpAnswer(response.code, response.body?.string().orEmpty())
        }
    }
}
