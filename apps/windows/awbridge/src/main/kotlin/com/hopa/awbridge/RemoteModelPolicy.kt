package com.hopa.awbridge

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.inference.client.OpenAiClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Remote Tier 3 configuration loaded from process env or a local gitignored `.env`.
 * Never logs or exposes [apiKey].
 */
data class RemoteModelConfig(
    val provider: String,
    val baseUrl: String,
    val model: String,
    val apiKey: String,
) {
    fun buildClient(readTimeoutSeconds: Long = 60): ModelPort = OpenAiClient(
        endpoint = baseUrl,
        apiKey = apiKey,
        modelName = model,
        readTimeoutSeconds = readTimeoutSeconds,
    )

    companion object {
        fun load(envFileOverride: String? = null): RemoteModelConfig? {
            val fileVars = LinkedHashMap<String, String>()
            val candidates = buildList {
                envFileOverride?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
                add(File(".env"))
                add(File("../../../.env"))
            }
            candidates.firstOrNull { it.isFile }?.let { file ->
                file.readLines(Charsets.UTF_8).forEach { raw ->
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith('#')) return@forEach
                    val eq = line.indexOf('=')
                    if (eq <= 0) return@forEach
                    val k = line.substring(0, eq).trim()
                    val v = line.substring(eq + 1).trim().trim('"').trim('\'')
                    if (k.isNotEmpty()) fileVars.putIfAbsent(k, v)
                }
            }
            fun get(key: String): String =
                System.getenv(key)?.trim()?.takeIf { it.isNotEmpty() } ?: fileVars[key].orEmpty()

            val apiKey = get("HOPA_MODEL_API_KEY")
            if (apiKey.isBlank()) return null
            val provider = get("HOPA_MODEL_PROVIDER").ifBlank { "openai" }
            val baseUrl = get("HOPA_MODEL_BASE_URL").ifBlank {
                when (provider.lowercase(Locale.US)) {
                    "deepseek" -> "https://api.deepseek.com/v1"
                    else -> "https://api.openai.com/v1"
                }
            }
            val model = get("HOPA_MODEL_NAME").ifBlank {
                when (provider.lowercase(Locale.US)) {
                    "deepseek" -> "deepseek-chat"
                    else -> "gpt-4o-mini"
                }
            }
            return RemoteModelConfig(
                provider = provider,
                baseUrl = baseUrl,
                model = model,
                apiKey = apiKey,
            )
        }
    }
}

/**
 * Live Tier 3 remote DecisionPolicy backed by `hopa_dev`'s existing [OpenAiClient].
 *
 * Uses text-only requests (goal + escalation handoff summary + recent actions +
 * compact live accessibility element list with refs and normalized bboxes) so
 * text-only OpenAI-compatible models such as DeepSeek work without image errors.
 */
class RemoteModelPolicy(
    private val model: ModelPort,
    val modelName: String,
    private val rpc: RpcChannel,
    private val handoffSummary: () -> JsonObject,
    private val maxCalls: Int = 8,
) : DecisionPolicy {
    override val name: String = "remote"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val recentRemoteActions = ArrayDeque<String>()

    var calls: Int = 0
        private set
    var promptTokens: Int = 0
        private set
    var completionTokens: Int = 0
        private set
    var totalTokens: Int = 0
        private set
    var lastError: String? = null
        private set

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        calls++
        val summary = handoffSummary()
        if (calls == 1) {
            rpc.notify(
                "remote_escalation",
                buildJsonObject {
                    put("step", input.step)
                    put("goal", input.context.goal)
                    put("app", input.observation?.app.orEmpty())
                    put("model", modelName)
                    put("handoff_summary", summary)
                },
            )
        }
        if (calls > maxCalls) {
            return DecisionOutcome(
                decision = Decision.Failed(HopaError(ErrorCodes.BLOCKED, "remote step limit ($maxCalls) reached")),
                policy = name,
                why = "Tier 3 remote exceeded maxCalls=$maxCalls.",
            )
        }

        val prompt = buildPrompt(input, summary)
        val t0 = System.currentTimeMillis()
        val reply = try {
            model.complete(
                ModelRequest(
                    messages = listOf(
                        ModelMessage(role = "system", content = SYSTEM_PROMPT),
                        ModelMessage(role = "user", content = prompt),
                    ),
                    images = emptyList(), // Text-only for DeepSeek/OpenAI-compatible reliability.
                    maxTokens = 1024,
                    reasoningEffort = if (modelName.contains("deepseek", ignoreCase = true)) "none" else "",
                ),
            )
        } catch (err: Throwable) {
            val msg = err.message ?: err::class.simpleName ?: "remote error"
            lastError = msg
            rpc.notify(
                "remote_error",
                buildJsonObject {
                    put("step", input.step)
                    put("model", modelName)
                    put("error", msg.take(300))
                },
            )
            return DecisionOutcome(
                decision = Decision.Failed(HopaError(ErrorCodes.BLOCKED, "remote model error: ${msg.take(200)}")),
                policy = name,
                why = msg,
            )
        }
        val dt = System.currentTimeMillis() - t0
        promptTokens += reply.usage.promptTokens
        completionTokens += reply.usage.completionTokens
        totalTokens += reply.usage.totalTokens

        val outcome = parseOutcome(reply.text, input)
        val actionDesc = when (val d = outcome.decision) {
            is Decision.Act -> "${d.action.kind}(ref=${d.action.ref},app=${d.action.app},text=${d.action.text?.take(24)})"
            is Decision.Say -> "done(${d.answer.take(32)})"
            is Decision.Failed -> "failed(${d.error.message.take(32)})"
            else -> d::class.simpleName.orEmpty()
        }
        recentRemoteActions.addLast("step=${input.step}: $actionDesc")
        while (recentRemoteActions.size > 6) recentRemoteActions.removeFirst()

        rpc.notify(
            "remote_step",
            buildJsonObject {
                put("step", input.step)
                put("call", calls)
                put("model", modelName)
                put("elapsed_ms", dt)
                put("tokens", reply.usage.totalTokens)
                put("action", actionDesc)
            },
        )
        return outcome
    }

    private fun buildPrompt(input: DecisionInput, summary: JsonObject): String = buildString {
        append("Goal: ").append(input.context.goal).append('\n')
        append("Current app: ").append(input.observation?.app.orEmpty()).append('\n')
        append("Escalation summary: ").append(summary.toString().take(1_200)).append('\n')
        if (recentRemoteActions.isNotEmpty()) {
            append("Recent remote actions:\n")
            recentRemoteActions.forEach { append("- ").append(it).append('\n') }
        }
        input.observation?.let { obs ->
            append("Visible UI elements (ref, class, text/desc/id, normalized 0..1000 bbox):\n")
            append(formatTree(obs)).append('\n')
        }
        append(
            "Return ONLY one JSON object for the next action:\n" +
                "- click: {\"action\":\"click\",\"ref\":\"n12\",\"why\":\"...\"}\n" +
                "- click_xy: {\"action\":\"click\",\"x\":500,\"y\":500,\"why\":\"...\"}\n" +
                "- type: {\"action\":\"type\",\"ref\":\"n12\",\"text\":\"value\",\"why\":\"...\"}\n" +
                "- drag: {\"action\":\"drag\",\"x1\":200,\"y1\":500,\"x2\":950,\"y2\":500,\"why\":\"...\"}\n" +
                "- scroll: {\"action\":\"scroll\",\"direction\":\"down\",\"why\":\"...\"}\n" +
                "- back: {\"action\":\"back\",\"why\":\"...\"}\n" +
                "- home: {\"action\":\"home\",\"why\":\"...\"}\n" +
                "- open: {\"action\":\"open\",\"app\":\"com.example.app\",\"why\":\"...\"}\n" +
                "- done: {\"action\":\"done\",\"answer\":\"summary\",\"why\":\"...\"}\n" +
                "- fail: {\"action\":\"fail\",\"why\":\"...\"}",
        )
    }

    private fun formatTree(obs: Observation, limit: Int = 48): String {
        val w = obs.screenSize.width.takeIf { it > 0 } ?: 1080
        val h = obs.screenSize.height.takeIf { it > 0 } ?: 2400
        val lines = ArrayList<String>(limit)
        fun walk(n: ObservationNode, depth: Int) {
            if (lines.size >= limit || depth > 28 || !n.visible) return
            val label = listOf(n.text, n.description, n.id.substringAfterLast(":id/"))
                .filter { it.isNotBlank() }
                .joinToString(" | ")
                .replace(Regex("""\s+"""), " ")
                .take(80)
            val cls = n.type.substringAfterLast('.')
            val interactive = n.clickable || n.scrollable ||
                cls.contains("EditText", ignoreCase = true) ||
                cls.contains("SeekBar", ignoreCase = true)
            if (interactive || label.isNotEmpty()) {
                val b = n.bounds
                val box = if (b != null && b.size >= 4 && b[2] > b[0] && b[3] > b[1]) {
                    val x1 = ((b[0] * 1000.0) / w).roundToInt().coerceIn(0, 1000)
                    val y1 = ((b[1] * 1000.0) / h).roundToInt().coerceIn(0, 1000)
                    val x2 = ((b[2] * 1000.0) / w).roundToInt().coerceIn(0, 1000)
                    val y2 = ((b[3] * 1000.0) / h).roundToInt().coerceIn(0, 1000)
                    " @$x1,$y1,$x2,$y2"
                } else {
                    ""
                }
                val flags = buildString {
                    if (n.clickable) append('c')
                    if (cls.contains("EditText", ignoreCase = true)) append('e')
                    if (n.checked) append('✓')
                }.let { if (it.isNotEmpty()) " [$it]" else "" }
                lines += "${n.ref} $cls$flags $label$box"
            }
            for (c in n.children) {
                if (lines.size >= limit) return
                walk(c, depth + 1)
            }
        }
        walk(obs.tree, 0)
        return lines.joinToString("\n")
    }

    private fun parseOutcome(raw: String, input: DecisionInput): DecisionOutcome {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        val obj = if (start >= 0 && end > start) {
            runCatching { json.parseToJsonElement(raw.substring(start, end + 1)).jsonObject }.getOrNull()
        } else {
            null
        } ?: return DecisionOutcome(
            decision = Decision.Failed(HopaError(ErrorCodes.BLOCKED, "remote returned non-JSON: ${raw.take(120)}")),
            policy = name,
            why = "unparseable remote output",
        )
        val kind = obj["action"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.US).orEmpty()
        val why = obj["why"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val ref = obj["ref"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val w = input.observation?.screenSize?.width?.takeIf { it > 0 } ?: 1080
        val h = input.observation?.screenSize?.height?.takeIf { it > 0 } ?: 2400

        val decision: Decision = when (kind) {
            "click", "tap" -> {
                val nx = obj["x"]?.jsonPrimitive?.intOrNull
                val ny = obj["y"]?.jsonPrimitive?.intOrNull
                val px = nx?.let { ((it.coerceIn(0, 1000) / 1000.0) * (w - 1)).roundToInt() }
                val py = ny?.let { ((it.coerceIn(0, 1000) / 1000.0) * (h - 1)).roundToInt() }
                if (ref == null && (px == null || py == null)) {
                    Decision.Failed(HopaError(ErrorCodes.BLOCKED, "remote click missing ref/xy"))
                } else {
                    Decision.Act(Action(kind = "ui.tap", ref = ref, x = px, y = py))
                }
            }
            "type" -> {
                val text = obj["text"]?.jsonPrimitive?.contentOrNull ?: ""
                Decision.Act(Action(kind = "ui.type", ref = ref, text = text))
            }
            "drag" -> {
                val x1 = obj["x1"]?.jsonPrimitive?.intOrNull
                val y1 = obj["y1"]?.jsonPrimitive?.intOrNull
                val x2 = obj["x2"]?.jsonPrimitive?.intOrNull
                val y2 = obj["y2"]?.jsonPrimitive?.intOrNull
                if (x1 == null || y1 == null || x2 == null || y2 == null) {
                    Decision.Failed(HopaError(ErrorCodes.BLOCKED, "remote drag missing coords"))
                } else {
                    Decision.Act(
                        Action(
                            kind = "ui.swipe",
                            x = ((x1.coerceIn(0, 1000) / 1000.0) * (w - 1)).roundToInt(),
                            y = ((y1.coerceIn(0, 1000) / 1000.0) * (h - 1)).roundToInt(),
                            toX = ((x2.coerceIn(0, 1000) / 1000.0) * (w - 1)).roundToInt(),
                            toY = ((y2.coerceIn(0, 1000) / 1000.0) * (h - 1)).roundToInt(),
                        ),
                    )
                }
            }
            "scroll", "swipe" -> Decision.Act(Action(kind = "ui.scroll", direction = obj["direction"]?.jsonPrimitive?.contentOrNull ?: "down"))
            "back" -> Decision.Act(Action(kind = "ui.back"))
            "home" -> Decision.Act(Action(kind = "ui.home"))
            "open", "launch" -> {
                val app = obj["app"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (app.isBlank()) Decision.Failed(HopaError(ErrorCodes.BLOCKED, "remote open missing app"))
                else Decision.Act(Action(kind = "ui.launch", app = app))
            }
            "done", "finish", "answer" -> Decision.Say(obj["answer"]?.jsonPrimitive?.contentOrNull ?: why.ifBlank { "Completed." })
            "fail", "error" -> Decision.Failed(HopaError(ErrorCodes.BLOCKED, why.ifBlank { "remote model reported fail" }))
            else -> Decision.Failed(HopaError(ErrorCodes.BLOCKED, "unsupported remote action '$kind'"))
        }
        return DecisionOutcome(decision = decision, policy = name, why = why.ifBlank { "remote $kind" })
    }

    companion object {
        private const val SYSTEM_PROMPT =
            "You are a careful Android UI automation fallback agent. " +
                "Always reply with a single valid JSON object matching the requested schema, with no markdown fences."
    }
}
