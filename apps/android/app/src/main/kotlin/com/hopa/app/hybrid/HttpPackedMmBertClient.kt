package com.hopa.app.hybrid

import com.hopa.contracts.model.ActionScorer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Eval-only HTTP client for the host `scorer_server` wrapper (`tools/cuda_hybrid/mmbert_http_server.py`),
 * typically forwarded over `adb reverse tcp:8081 tcp:8081`.
 *
 * Applies the exact `c1_last_f32.gguf` training prefixes used by `PackedMmBertScorer`
 * so logits match bit-for-bit without running mmBERT on the emulator CPU.
 */
class HttpPackedMmBertClient(
    baseUrl: String,
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 60_000,
    private val onEvent: (String) -> Unit = {},
) : ActionScorer {

    private val endpoint: String = baseUrl.trimEnd('/').let { trimmed ->
        if (trimmed.endsWith("/score")) trimmed else "$trimmed/score"
    }
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override fun score(goal: String, screen: String, candidates: List<String>): FloatArray =
        scoreWithHistory(goal = goal, history = "", screen = screen, candidates = candidates)

    fun scoreWithHistory(
        goal: String,
        history: String,
        screen: String,
        candidates: List<String>,
    ): FloatArray {
        require(candidates.size >= 2) { "packed scoring requires at least 2 candidates" }
        val prefixedGoal = if (goal.startsWith(GOAL_PREFIX)) goal else "$GOAL_PREFIX$goal"
        val prefixedHist = when {
            history.isBlank() -> ""
            history.startsWith(HIST_PREFIX) -> history
            else -> "$HIST_PREFIX$history"
        }
        val prefixedScreen = if (screen.startsWith(SCREEN_PREFIX)) screen else "$SCREEN_PREFIX$screen"
        val prefixedCands = candidates.map { cand ->
            if (cand.startsWith(CAND_PREFIX)) cand else "$CAND_PREFIX$cand"
        }

        val body = buildJsonObject {
            put("goal", prefixedGoal)
            put("history", prefixedHist)
            put("screen", prefixedScreen)
            putJsonArray("candidates") {
                prefixedCands.forEach { add(it) }
            }
        }.toString()

        val t0 = System.currentTimeMillis()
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
            error("http mmbert $code: ${respText.take(180)}")
        }
        val parsed = json.parseToJsonElement(respText).jsonObject
        val arr = parsed["scores"]?.jsonArray ?: error("http mmbert response missing 'scores': ${respText.take(160)}")
        val scores = FloatArray(arr.size) { i -> arr[i].jsonPrimitive.double.toFloat() }
        val ms = parsed["ms"]?.jsonPrimitive?.content ?: "?"
        onEvent("http mmbert cands=${candidates.size} serverMs=$ms rttMs=${System.currentTimeMillis() - t0}")
        return scores
    }

    private companion object {
        const val GOAL_PREFIX = "task: "
        const val HIST_PREFIX = " | prior_actions: "
        const val SCREEN_PREFIX = " | screen: "
        const val CAND_PREFIX = "candidate: "
    }
}
