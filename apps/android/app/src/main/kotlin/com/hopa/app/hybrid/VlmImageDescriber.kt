package com.hopa.app.hybrid

import android.util.Base64
import com.hopa.engine.llama.LlamaVlmEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Asks a vision-language model to read one screen image. Uses the eval host
 * `llama-server` when configured over `hybridVlmUrl`, otherwise the on-device
 * JNI [LlamaVlmEngine]. Returns raw text; callers interpret it.
 */
class VlmImageDescriber(
    private val remoteUrl: () -> String,
    private val localEngine: LlamaVlmEngine,
    private val localAvailable: () -> Boolean,
    private val model: String = "Holo-3.1-4B",
    private val maxTokens: Int = 160,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 120_000,
    private val onEvent: (String) -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun read(image: ByteArray, question: String): String {
        val prompt = buildPrompt(question)
        val url = remoteUrl().trim()
        return if (url.isNotEmpty()) readRemote(url, image, prompt) else readLocal(image, prompt)
    }

    private suspend fun readLocal(image: ByteArray, prompt: String): String {
        check(localAvailable()) {
            "no local VLM model is installed and hybridVlmUrl is not configured"
        }
        val bytes = HybridImagePreprocessor.preprocess(image).bytes
        val started = System.currentTimeMillis()
        val raw = localEngine.complete(
            prompt = "<__media__>\n$prompt",
            images = listOf(bytes),
            maxTokens = maxTokens,
            temperature = 0.0f,
        )
        val text = cleanReply(raw)
        onEvent("local screen read ms=${System.currentTimeMillis() - started} text=${text.take(80)}")
        return text
    }

    private suspend fun readRemote(baseUrl: String, image: ByteArray, prompt: String): String =
        withContext(Dispatchers.IO) {
            val endpoint = baseUrl.trimEnd('/').let { trimmed ->
                if (trimmed.endsWith("/v1")) "$trimmed/chat/completions" else "$trimmed/v1/chat/completions"
            }
            val bytes = HybridImagePreprocessor.preprocess(image).bytes
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val body = buildJsonObject {
                put("model", model)
                put("temperature", 0.0)
                put("max_tokens", maxTokens)
                put("reasoning_format", "none")
                putJsonObject("chat_template_kwargs") { put("enable_thinking", false) }
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("content") {
                            addJsonObject {
                                put("type", "image_url")
                                putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$b64") }
                            }
                            addJsonObject {
                                put("type", "text")
                                put("text", prompt)
                            }
                        }
                    }
                }
            }.toString()
            val started = System.currentTimeMillis()
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val response = stream?.use {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
                }.orEmpty()
                check(code in 200..299) { "VLM screen read HTTP $code: ${response.take(180)}" }
                val parsed = json.parseToJsonElement(response).jsonObject
                val raw = parsed["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("message")?.jsonObject
                    ?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
                val text = cleanReply(raw)
                onEvent("vlm screen read ms=${System.currentTimeMillis() - started} text=${text.take(80)}")
                text
            } finally {
                conn.disconnect()
            }
        }

    private fun buildPrompt(question: String): String = buildString {
        append(
            "Read the main visible text on this phone screen, such as a caption, " +
                "message, label or phrase shown in a video, photo, canvas or other content. " +
                "Ignore the status bar, app bars, buttons, menus, player controls, timestamps " +
                "and debug overlays. The main text is usually a person's name or another real " +
                "word; when two characters look alike (such as I and l), choose the reading " +
                "that forms a real word or name. Reply with only the visible text, or NONE if " +
                "there is no readable text.",
        )
        if (question.isNotBlank()) append(' ').append(question.trim())
    }

    private fun cleanReply(raw: String): String {
        var text = raw
        while (true) {
            val start = text.indexOf("<think>")
            val end = text.indexOf("</think>")
            if (start < 0 || end <= start) break
            text = text.substring(0, start) + text.substring(end + "</think>".length)
        }
        return text.trim()
    }
}
