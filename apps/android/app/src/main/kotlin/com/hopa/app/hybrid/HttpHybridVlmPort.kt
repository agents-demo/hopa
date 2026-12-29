package com.hopa.app.hybrid

import android.util.Base64
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.hybrid.HybridFailureReason
import com.hopa.agent.decision.hybrid.HybridVlmPort
import com.hopa.agent.decision.hybrid.VlmStepReply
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
 * Eval-only CUDA-offloaded [HybridVlmPort] calling a host `llama-server`
 * (`POST /v1/chat/completions`, typically forwarded over `adb reverse tcp:8080 tcp:8080`).
 *
 * Reuses the exact same prompt, GBNF grammar, coordinate mapping, and reply
 * parser as [AndroidLlamaHybridVlmPort] so accuracy behavior matches on-device
 * Hybrid while running vision encoding and decode on a Linux CUDA GPU.
 *
 * Disabled by default; only active when `DebugGoal` configures `hybridVlmUrl`.
 */
class HttpHybridVlmPort(
    baseUrl: String,
    private val screenshotProvider: suspend () -> ByteArray?,
    private val model: String = "Holo-3.1-4B",
    private val maxTokens: Int = 128,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 120_000,
    private val onEvent: (String) -> Unit = {},
) : HybridVlmPort {

    private val endpoint: String = baseUrl.trimEnd('/').let { trimmed ->
        if (trimmed.endsWith("/v1")) "$trimmed/chat/completions" else "$trimmed/v1/chat/completions"
    }
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val parser = AndroidLlamaHybridVlmPort(
        engine = throwIfUsedEngine(),
        isAvailable = { true },
        screenshotProvider = screenshotProvider,
        maxTokens = maxTokens,
        onEvent = onEvent,
    )

    override suspend fun decideStep(
        input: DecisionInput,
        topCandidates: List<String>,
        handoffNote: String,
    ): VlmStepReply = withContext(Dispatchers.IO) {
        val rawImgBytes = runCatching { screenshotProvider() }.getOrNull()
        val preprocessed = rawImgBytes?.takeIf { it.isNotEmpty() }?.let { HybridImagePreprocessor.preprocess(it) }
        val imgBytes = preprocessed?.bytes
        val hasImage = imgBytes != null && imgBytes.isNotEmpty()
        // Strip the mtmd raw-prompt placeholder; OpenAI chat uses an image_url content part.
        val textPrompt = parser.buildPrompt(input, topCandidates, handoffNote, hasImage = hasImage)
            .removePrefix("<__media__>\n")

        val body = buildJsonObject {
            put("model", model)
            put("temperature", 0.0)
            put("max_tokens", maxTokens)
            // Holo-3.1-4B / Qwen3 enables thinking mode by default in llama-server,
            // which puts tokens into reasoning_content and leaves content empty.
            put("reasoning_format", "none")
            putJsonObject("chat_template_kwargs") {
                put("enable_thinking", false)
            }
            put("grammar", AndroidLlamaHybridVlmPort.ACTION_GRAMMAR)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        if (hasImage) {
                            val b64 = Base64.encodeToString(imgBytes, Base64.NO_WRAP)
                            addJsonObject {
                                put("type", "image_url")
                                putJsonObject("image_url") {
                                    put("url", "data:image/jpeg;base64,$b64")
                                }
                            }
                        }
                        addJsonObject {
                            put("type", "text")
                            put("text", textPrompt)
                        }
                    }
                }
            }
        }.toString()

        val t0 = System.currentTimeMillis()
        val imgMeta = preprocessed?.logSummary() ?: "imgBytes=0"
        onEvent("http vlm start step=${input.step} $imgMeta url=$endpoint")
        val rawContent = try {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            conn.disconnect()
            if (code !in 200..299) {
                val msg = "http $code: ${respText.take(180)}"
                onEvent("http vlm error ms=${System.currentTimeMillis() - t0}: $msg")
                return@withContext VlmStepReply.Failed(HybridFailureReason.NATIVE_ERROR, msg)
            }
            val parsed = json.parseToJsonElement(respText).jsonObject
            parsed["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("message")?.jsonObject
                ?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
        } catch (err: Throwable) {
            val msg = err.message ?: err::class.simpleName ?: "http vlm error"
            onEvent("http vlm error ms=${System.currentTimeMillis() - t0}: ${msg.take(160)}")
            return@withContext VlmStepReply.Failed(HybridFailureReason.NATIVE_ERROR, msg)
        }

        onEvent("http vlm step=${input.step} ms=${System.currentTimeMillis() - t0} len=${rawContent.length} raw=${rawContent.take(120)}")
        parser.parseReply(rawContent, input)
    }

    override fun release() {
        // Host CUDA llama-server keeps weights resident across turns.
    }

    private companion object {
        fun throwIfUsedEngine(): com.hopa.engine.llama.LlamaVlmEngine =
            com.hopa.engine.llama.LlamaVlmEngine(
                modelPath = { null },
                mmprojPath = { null },
            )
    }
}
