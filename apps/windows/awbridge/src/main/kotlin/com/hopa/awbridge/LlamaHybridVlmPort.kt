package com.hopa.awbridge

import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.hybrid.HybridFailureReason
import com.hopa.agent.decision.hybrid.HybridHelpers
import com.hopa.agent.decision.hybrid.HybridVlmPort
import com.hopa.agent.decision.hybrid.VlmStepReply
import com.hopa.contracts.wire.Action
import com.hopa.engine.llama.LlamaVlmEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToInt

/**
 * Mode B adapter implementing [HybridVlmPort] directly against the CPU-only
 * in-process JNI [LlamaVlmEngine] (`hopa_vlm.dll`, zero HTTP).
 */
class LlamaHybridVlmPort(
    private val engine: LlamaVlmEngine,
    private val screenshotProvider: suspend () -> ByteArray?,
    private val maxTokens: Int = 256,
    private val onEvent: (String, Map<String, String>) -> Unit = { _, _ -> },
    private val forceReply: ((DecisionInput, List<String>, String) -> VlmStepReply?)? = null,
) : HybridVlmPort {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    var calls: Int = 0
        private set
    var loadTransitions: Int = 0
        private set
    var releases: Int = 0
        private set
    var lastRawOutput: String = ""
        private set

    override suspend fun decideStep(
        input: DecisionInput,
        topCandidates: List<String>,
        handoffNote: String,
    ): VlmStepReply {
        val forced = forceReply?.invoke(input, topCandidates, handoffNote)
        if (forced != null) {
            calls++
            onEvent("vlm_forced", mapOf("step" to input.step.toString(), "reply" to forced::class.simpleName.orEmpty()))
            return forced
        }

        val wasLoaded = engine.isLoaded
        val imgBytes = screenshotProvider()
        val images = if (imgBytes != null && imgBytes.isNotEmpty()) listOf(imgBytes) else emptyList()
        val prompt = buildPrompt(input, topCandidates, handoffNote, hasImage = images.isNotEmpty())

        val t0 = System.currentTimeMillis()
        calls++
        val raw = try {
            engine.complete(
                prompt = prompt,
                images = images,
                maxTokens = maxTokens,
                grammar = ACTION_GRAMMAR,
                temperature = 0.0f,
            )
        } catch (err: Throwable) {
            val msg = err.message.orEmpty()
            val reason = if (msg.contains("thermal", ignoreCase = true) || msg.contains("oom", ignoreCase = true)) {
                HybridFailureReason.THERMAL_OR_OOM
            } else {
                HybridFailureReason.NATIVE_ERROR
            }
            return VlmStepReply.Failed(reason, msg.ifBlank { err::class.simpleName ?: "vlm error" })
        }
        val elapsedMs = System.currentTimeMillis() - t0
        if (!wasLoaded && engine.isLoaded) loadTransitions++
        lastRawOutput = raw

        onEvent(
            "vlm_call",
            mapOf(
                "step" to input.step.toString(),
                "elapsed_ms" to elapsedMs.toString(),
                "has_image" to images.isNotEmpty().toString(),
                "lazy_loaded_now" to (!wasLoaded && engine.isLoaded).toString(),
                "image_bytes" to (imgBytes?.size ?: 0).toString(),
                "raw" to raw.take(300),
            ),
        )
        return parseReply(raw, input)
    }

    override fun release() {
        val wasLoaded = engine.isLoaded
        engine.release()
        if (wasLoaded) {
            releases++
            onEvent("vlm_release", mapOf("releases" to releases.toString()))
        }
    }

    private fun buildPrompt(
        input: DecisionInput,
        topCandidates: List<String>,
        handoffNote: String,
        hasImage: Boolean,
    ): String = buildString {
        if (hasImage) append("<__media__>\n")
        append("You are an Android UI agent. Decide ONE next action to complete the goal.\n")
        append("Goal: ").append(input.context.goal).append('\n')
        input.observation?.app?.takeIf { it.isNotBlank() }?.let {
            append("App: ").append(it).append('\n')
        }
        if (topCandidates.isNotEmpty()) {
            append("Top ranked UI candidates:\n")
            topCandidates.forEachIndexed { idx, c ->
                append(idx + 1).append(". ").append(c).append('\n')
            }
        }
        input.observation?.let { obs ->
            val elements = formatVisibleElements(obs)
            if (elements.isNotEmpty()) {
                append("Visible UI elements (0..1000 bboxes):\n").append(elements).append('\n')
            }
        }
        if (handoffNote.isNotBlank()) {
            append("Context: ").append(handoffNote).append('\n')
        }
        append(
            "Respond with ONE JSON object (normalized coordinates 0..1000). Valid actions:\n" +
                "- click: {\"action\":\"click\",\"x\":500,\"y\":500,\"why\":\"short reason\"}\n" +
                "- type: {\"action\":\"type\",\"text\":\"value\",\"x\":500,\"y\":300,\"why\":\"short reason\"} (x,y optional: center of target input field)\n" +
                "- drag: {\"action\":\"drag\",\"x1\":200,\"y1\":500,\"x2\":950,\"y2\":500,\"why\":\"drag slider/element\"}\n" +
                "- scroll: {\"action\":\"scroll\",\"direction\":\"down\",\"why\":\"short reason\"}\n" +
                "- back: {\"action\":\"back\",\"why\":\"short reason\"}\n" +
                "- home: {\"action\":\"home\",\"why\":\"short reason\"}\n" +
                "- open: {\"action\":\"open\",\"app\":\"com.android.settings\",\"why\":\"short reason\"}\n" +
                "- done: {\"action\":\"done\",\"answer\":\"<summary>\",\"why\":\"short reason\"}\n" +
                "- fail: {\"action\":\"fail\",\"why\":\"short reason\"}\n" +
                "JSON:",
        )
    }

    /** Compact single-line visible element dump with normalized `[0..1000]` bboxes (1 screenshot kept). */
    internal fun formatVisibleElements(obs: com.hopa.contracts.wire.Observation, limit: Int = 28): String {
        val w = obs.screenSize.width.takeIf { it > 0 } ?: 1080
        val h = obs.screenSize.height.takeIf { it > 0 } ?: 2400
        val lines = ArrayList<String>(limit)
        fun walk(n: com.hopa.contracts.wire.ObservationNode, depth: Int) {
            if (lines.size >= limit || depth > 28 || !n.visible) return
            val label = n.text.ifBlank { n.description }.trim().replace(Regex("""\s+"""), " ").take(36)
            val idTail = n.id.substringAfterLast(":id/")
            val cls = n.type.substringAfterLast('.')
            val isInteractive = n.clickable || n.scrollable ||
                cls.contains("EditText", ignoreCase = true) ||
                cls.contains("SeekBar", ignoreCase = true)
            val b = n.bounds
            if ((isInteractive || label.isNotEmpty()) && b != null && b.size >= 4 && b[2] > b[0] && b[3] > b[1]) {
                val x1 = ((b[0] * 1000.0) / w).roundToInt().coerceIn(0, 1000)
                val y1 = ((b[1] * 1000.0) / h).roundToInt().coerceIn(0, 1000)
                val x2 = ((b[2] * 1000.0) / w).roundToInt().coerceIn(0, 1000)
                val y2 = ((b[3] * 1000.0) / h).roundToInt().coerceIn(0, 1000)
                val tag = if (label.isNotEmpty()) "\"$label\"" else idTail.take(24)
                if (tag.isNotEmpty()) {
                    val chk = if (n.checked) " [checked]" else ""
                    lines += "[${n.ref}] $cls $tag$chk @$x1,$y1,$x2,$y2"
                }
            }
            for (c in n.children) {
                if (lines.size >= limit) return
                walk(c, depth + 1)
            }
        }
        walk(obs.tree, 0)
        return lines.joinToString("\n")
    }

    internal fun parseReply(raw: String, input: DecisionInput): VlmStepReply {
        val obj = extractJsonObject(raw)
            ?: return VlmStepReply.Failed(HybridFailureReason.MALFORMED_OUTPUT, "no JSON object in VLM reply: ${raw.take(160)}")
        val kind = obj["action"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
        val why = obj["why"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val w = input.observation?.screenSize?.width?.takeIf { it > 0 } ?: 1080
        val h = input.observation?.screenSize?.height?.takeIf { it > 0 } ?: 2400

        return when (kind) {
            "click", "tap" -> {
                val nx = obj["x"]?.jsonPrimitive?.intOrNull
                val ny = obj["y"]?.jsonPrimitive?.intOrNull
                if (nx == null || ny == null) {
                    return VlmStepReply.Failed(HybridFailureReason.MALFORMED_OUTPUT, "click missing x/y: $obj")
                }
                val px = ((nx.coerceIn(0, 1000) / 1000.0) * (w - 1)).roundToInt()
                val py = ((ny.coerceIn(0, 1000) / 1000.0) * (h - 1)).roundToInt()
                VlmStepReply.Act(Action(kind = "ui.tap", x = px, y = py), why)
            }
            "type" -> {
                val text = obj["text"]?.jsonPrimitive?.contentOrNull
                    ?: return VlmStepReply.Failed(HybridFailureReason.MALFORMED_OUTPUT, "type missing text: $obj")
                val nx = obj["x"]?.jsonPrimitive?.intOrNull
                val ny = obj["y"]?.jsonPrimitive?.intOrNull
                if (nx != null && ny != null) {
                    val px = ((nx.coerceIn(0, 1000) / 1000.0) * (w - 1)).roundToInt()
                    val py = ((ny.coerceIn(0, 1000) / 1000.0) * (h - 1)).roundToInt()
                    val hit = HybridHelpers.findEditableAt(input.observation, px, py)
                    if (hit != null) {
                        return VlmStepReply.Act(Action(kind = "ui.type", ref = hit.ref, x = px, y = py, text = text), why)
                    }
                    // No matching EditText under (px, py): tap to focus first rather than typing blindly.
                    return VlmStepReply.Act(Action(kind = "ui.tap", x = px, y = py), why.ifBlank { "focus field before typing" })
                }
                VlmStepReply.Act(Action(kind = "ui.type", text = text), why)
            }
            "drag" -> {
                val x1 = obj["x1"]?.jsonPrimitive?.intOrNull
                val y1 = obj["y1"]?.jsonPrimitive?.intOrNull
                val x2 = obj["x2"]?.jsonPrimitive?.intOrNull
                val y2 = obj["y2"]?.jsonPrimitive?.intOrNull
                if (x1 == null || y1 == null || x2 == null || y2 == null) {
                    return VlmStepReply.Failed(HybridFailureReason.MALFORMED_OUTPUT, "drag missing x1/y1/x2/y2: $obj")
                }
                val px1 = ((x1.coerceIn(0, 1000) / 1000.0) * (w - 1)).roundToInt()
                val py1 = ((y1.coerceIn(0, 1000) / 1000.0) * (h - 1)).roundToInt()
                val px2 = ((x2.coerceIn(0, 1000) / 1000.0) * (w - 1)).roundToInt()
                val py2 = ((y2.coerceIn(0, 1000) / 1000.0) * (h - 1)).roundToInt()
                VlmStepReply.Act(Action(kind = "ui.swipe", x = px1, y = py1, toX = px2, toY = py2), why)
            }
            "scroll", "swipe" -> {
                val dir = obj["direction"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "down"
                VlmStepReply.Act(Action(kind = "ui.scroll", direction = dir), why)
            }
            "back" -> VlmStepReply.Act(Action(kind = "ui.back"), why)
            "home" -> VlmStepReply.Act(Action(kind = "ui.home"), why)
            "open", "launch" -> {
                val app = obj["app"]?.jsonPrimitive?.contentOrNull
                    ?: return VlmStepReply.Failed(HybridFailureReason.MALFORMED_OUTPUT, "open missing app: $obj")
                VlmStepReply.Act(Action(kind = "ui.launch", app = app), why)
            }
            "done", "finish", "answer" -> {
                val answer = obj["answer"]?.jsonPrimitive?.contentOrNull
                    ?: obj["text"]?.jsonPrimitive?.contentOrNull
                    ?: why
                VlmStepReply.Done(answer, why)
            }
            "fail", "error" -> VlmStepReply.Failed(HybridFailureReason.EXPLICIT_FAILURE, why.ifBlank { "vlm reported fail" })
            else -> VlmStepReply.Failed(HybridFailureReason.UNSUPPORTED_ACTION, "unsupported action '$kind': ${raw.take(120)}")
        }
    }

    private fun extractJsonObject(raw: String): JsonObject? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val slice = raw.substring(start, end + 1)
        return runCatching { json.parseToJsonElement(slice).jsonObject }.getOrNull()
    }

    companion object {
        /**
         * Strict GBNF grammar constraining CPU VLM decoding to exactly one valid
         * action JSON object with integer [0..1000] coordinates (eliminates malformed
         * prose/multi-object outputs observed on unconstrained home-screen decodes).
         */
        val ACTION_GRAMMAR: String = """
            root   ::= click | type | drag | scroll | nav | open | done | fail
            click  ::= "{\"action\":\"click\",\"x\":" int1k ",\"y\":" int1k ",\"why\":" str "}"
            type   ::= "{\"action\":\"type\",\"text\":" str ( ",\"x\":" int1k ",\"y\":" int1k )? ",\"why\":" str "}"
            drag   ::= "{\"action\":\"drag\",\"x1\":" int1k ",\"y1\":" int1k ",\"x2\":" int1k ",\"y2\":" int1k ",\"why\":" str "}"
            scroll ::= "{\"action\":\"scroll\",\"direction\":" dir ",\"why\":" str "}"
            nav    ::= "{\"action\":\"" ("back" | "home") "\",\"why\":" str "}"
            open   ::= "{\"action\":\"open\",\"app\":" str ",\"why\":" str "}"
            done   ::= "{\"action\":\"done\",\"answer\":" str ",\"why\":" str "}"
            fail   ::= "{\"action\":\"fail\",\"why\":" str "}"
            dir    ::= "\"up\"" | "\"down\"" | "\"left\"" | "\"right\""
            int1k  ::= "1000" | [1-9] [0-9] [0-9] | [1-9] [0-9] | [0-9]
            str    ::= "\"" char* "\""
            char   ::= [^"\\\n\r\t] | "\\" ["\\/bfnrt]
        """.trimIndent()
    }
}
