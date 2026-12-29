package com.hopa.app.hybrid

import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.hybrid.HybridAppSkills
import com.hopa.agent.decision.hybrid.HybridFailureReason
import com.hopa.agent.decision.hybrid.HybridHelpers
import com.hopa.agent.decision.hybrid.HybridPickerHelpers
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
 * On-device Android adapter implementing [HybridVlmPort] directly against the
 * lazy-loaded, CPU-only, in-process JNI [LlamaVlmEngine] (`libhopa_vlm.so` +
 * `tools/mtmd`, zero HTTP, zero base64).
 *
 * Weights are read from `filesDir/models/` on demand; if absent or the native
 * library is unavailable, [decideStep] fails closed with
 * [HybridFailureReason.LOW_CONFIDENCE_NO_VLM] so the ladder escalates cleanly
 * to Tier 3 remote fallback without crashing or blocking startup.
 */
class AndroidLlamaHybridVlmPort(
    private val engine: LlamaVlmEngine,
    private val isAvailable: () -> Boolean,
    private val screenshotProvider: suspend () -> ByteArray?,
    private val maxTokens: Int = 128,
    private val onEvent: (String) -> Unit = {},
) : HybridVlmPort {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun decideStep(
        input: DecisionInput,
        topCandidates: List<String>,
        handoffNote: String,
    ): VlmStepReply {
        if (!isAvailable()) {
            return VlmStepReply.Failed(
                HybridFailureReason.LOW_CONFIDENCE_NO_VLM,
                "local VLM weights ($VLM_MODEL_FILE / $VLM_MMPROJ_FILE) are not installed",
            )
        }
        val rawImgBytes = runCatching { screenshotProvider() }.getOrNull()
        val preprocessed = rawImgBytes?.takeIf { it.isNotEmpty() }?.let { HybridImagePreprocessor.preprocess(it) }
        val images = if (preprocessed != null && preprocessed.bytes.isNotEmpty()) listOf(preprocessed.bytes) else emptyList()
        val prompt = buildPrompt(input, topCandidates, handoffNote, hasImage = images.isNotEmpty())
        val imgMeta = preprocessed?.logSummary() ?: "imgBytes=0"
        onEvent("local vlm start step=${input.step} $imgMeta promptLen=${prompt.length}")
        val t0 = System.currentTimeMillis()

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
            onEvent("local vlm error (${reason.wire}) ms=${System.currentTimeMillis() - t0}: ${msg.take(120)}")
            return VlmStepReply.Failed(reason, msg.ifBlank { err::class.simpleName ?: "local vlm error" })
        }
        onEvent("local vlm step=${input.step} img=${images.isNotEmpty()} ms=${System.currentTimeMillis() - t0} len=${raw.length} raw=${raw.take(120)}")
        return parseReply(raw, input)
    }

    override fun release() {
        runCatching { engine.release() }
    }

    internal fun buildPrompt(
        input: DecisionInput,
        topCandidates: List<String>,
        handoffNote: String,
        hasImage: Boolean,
    ): String = buildString {
        if (hasImage) append("<__media__>\n")
        append("You are an Android UI agent. Decide ONE next action to complete the goal.\n")
        append("Goal: ").append(input.context.goal).append('\n')
        val targetPkg = HybridHelpers.resolveTargetAppPackage(input.context.goal)
        input.observation?.app?.takeIf { it.isNotBlank() }?.let { app ->
            if (HybridHelpers.isLauncherApp(app) && targetPkg != null) {
                // Avoid printing the launcher package name so small VLMs don't echo it into "open".
                append("App: Home screen (call {\"action\":\"open\",\"app\":\"")
                    .append(targetPkg)
                    .append("\",\"why\":\"open target app\"})\n")
            } else {
                append("App: ").append(app).append('\n')
                targetPkg?.let { pkg ->
                    append("Target app package: ").append(pkg)
                        .append(" (use this exact package if calling \"open\")\n")
                }
            }
        } ?: targetPkg?.let { pkg ->
            append("Target app package: ").append(pkg)
                .append(" (use this exact package if calling \"open\")\n")
        }
        val skillCard = HybridAppSkills.formatCard(
            HybridAppSkills.resolve(input.context.goal, input.observation?.app.orEmpty()),
        )
        if (skillCard.isNotEmpty()) {
            append(skillCard).append('\n')
        }
        val elementHints = HybridHelpers.compactElementHints(input.observation, maxItems = 12)
        if (elementHints.isNotEmpty()) {
            append("Interactive elements [x,y in 0..1000]:\n")
            elementHints.forEach { append("- ").append(it).append('\n') }
        }
        if (topCandidates.isNotEmpty()) {
            append("Top ranked UI candidates:\n")
            topCandidates.forEachIndexed { idx, c ->
                append(idx + 1).append(". ").append(c).append('\n')
            }
        }
        if (handoffNote.isNotBlank()) {
            append("Context: ").append(handoffNote).append('\n')
            if (handoffNote.contains("query_mode=true")) {
                append(
                    "QUERY TASK: This is a read-only question. Scroll to gather all needed facts, " +
                        "then reply with {\"action\":\"done\",\"answer\":\"<exact factual answer>\",\"why\":\"grounded evidence\"}.\n",
                )
            }
        }
        append(
            "Respond with ONE JSON object (normalized coordinates 0..1000). Valid actions:\n" +
                "- click: {\"action\":\"click\",\"x\":500,\"y\":500,\"why\":\"short reason\"}\n" +
                "- long_press: {\"action\":\"long_press\",\"x\":500,\"y\":500,\"why\":\"open context menu/selection\"}\n" +
                "- type: {\"action\":\"type\",\"text\":\"value\",\"x\":500,\"y\":300,\"why\":\"short reason\"} (x,y optional: center of target input field)\n" +
                "- drag: {\"action\":\"drag\",\"x1\":200,\"y1\":500,\"x2\":950,\"y2\":500,\"why\":\"drag slider/element\"}\n" +
                "- scroll: {\"action\":\"scroll\",\"direction\":\"down\",\"why\":\"short reason\"}\n" +
                "- wait: {\"action\":\"wait\",\"why\":\"wait for UI to finish loading\"}\n" +
                "- back: {\"action\":\"back\",\"why\":\"short reason\"}\n" +
                "- home: {\"action\":\"home\",\"why\":\"short reason\"}\n" +
                "- open: {\"action\":\"open\",\"app\":\"<package>\",\"why\":\"short reason\"}\n" +
                "- done: {\"action\":\"done\",\"answer\":\"<summary>\",\"why\":\"short reason\"}\n" +
                "- fail: {\"action\":\"fail\",\"why\":\"short reason\"}\n" +
                "JSON:",
        )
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
                val snapped = HybridHelpers.snapTapToNode(input.observation, px, py)
                VlmStepReply.Act(Action(kind = "ui.tap", ref = snapped.ref, x = snapped.x, y = snapped.y), why)
            }
            "long_press", "longpress" -> {
                val nx = obj["x"]?.jsonPrimitive?.intOrNull
                val ny = obj["y"]?.jsonPrimitive?.intOrNull
                if (nx == null || ny == null) {
                    return VlmStepReply.Failed(HybridFailureReason.MALFORMED_OUTPUT, "long_press missing x/y: $obj")
                }
                val px = ((nx.coerceIn(0, 1000) / 1000.0) * (w - 1)).roundToInt()
                val py = ((ny.coerceIn(0, 1000) / 1000.0) * (h - 1)).roundToInt()
                val snapped = HybridHelpers.snapTapToNode(input.observation, px, py)
                VlmStepReply.Act(Action(kind = "ui.longPress", ref = snapped.ref, x = snapped.x, y = snapped.y), why)
            }
            "wait" -> VlmStepReply.Act(Action(kind = "ui.wait", timeoutMs = 1_500), why)
            "type" -> {
                val text = obj["text"]?.jsonPrimitive?.contentOrNull
                    ?: return VlmStepReply.Failed(HybridFailureReason.MALFORMED_OUTPUT, "type missing text: $obj")
                val nx = obj["x"]?.jsonPrimitive?.intOrNull
                val ny = obj["y"]?.jsonPrimitive?.intOrNull
                if (nx != null && ny != null) {
                    val px = ((nx.coerceIn(0, 1000) / 1000.0) * (w - 1)).roundToInt()
                    val py = ((ny.coerceIn(0, 1000) / 1000.0) * (h - 1)).roundToInt()
                    val hit = HybridHelpers.findEditableAt(input.observation, px, py)
                        ?: HybridHelpers.singleFocusedEditable(input.observation)
                    if (hit != null) {
                        return VlmStepReply.Act(Action(kind = "ui.type", ref = hit.ref, x = px, y = py, text = text), why)
                    }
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
                val rawApp = obj["app"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?: return VlmStepReply.Failed(HybridFailureReason.MALFORMED_OUTPUT, "open missing app: $obj")
                // Small VLMs sometimes echo a skill/display name ("pro_expense", "Files")
                // instead of the Android package name; resolve it before ui.launch.
                val resolvedApp = if ('.' in rawApp) {
                    rawApp
                } else {
                    val normalized = rawApp.replace('_', ' ')
                    HybridAppSkills.ALL.firstOrNull { s ->
                        s.name.equals(rawApp, ignoreCase = true) ||
                            s.appNames.any { it.equals(normalized, ignoreCase = true) }
                    }?.packages?.firstOrNull()
                        ?: HybridAppSkills.resolve(goal = normalized)?.packages?.firstOrNull()
                        ?: HybridHelpers.resolveTargetAppPackage(normalized)
                        ?: HybridHelpers.resolveTargetAppPackage(input.context.goal)
                        ?: rawApp
                }
                VlmStepReply.Act(Action(kind = "ui.launch", app = resolvedApp), why)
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
        const val VLM_MODEL_FILE = "Holo-3.1-4B-q4_k_m.gguf"
        const val VLM_MMPROJ_FILE = "Holo-3.1-4B-q8_0.mmproj"

        val ACTION_GRAMMAR: String = """
            root   ::= click | lpress | type | drag | scroll | wait | nav | open | done | fail
            click  ::= "{\"action\":\"click\",\"x\":" int1k ",\"y\":" int1k ",\"why\":" str "}"
            lpress ::= "{\"action\":\"long_press\",\"x\":" int1k ",\"y\":" int1k ",\"why\":" str "}"
            type   ::= "{\"action\":\"type\",\"text\":" str ( ",\"x\":" int1k ",\"y\":" int1k )? ",\"why\":" str "}"
            drag   ::= "{\"action\":\"drag\",\"x1\":" int1k ",\"y1\":" int1k ",\"x2\":" int1k ",\"y2\":" int1k ",\"why\":" str "}"
            scroll ::= "{\"action\":\"scroll\",\"direction\":" dir ",\"why\":" str "}"
            wait   ::= "{\"action\":\"wait\",\"why\":" str "}"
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
