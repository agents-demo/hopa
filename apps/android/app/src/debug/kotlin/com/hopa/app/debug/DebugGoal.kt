package com.hopa.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.hopa.agent.plan.AppPlan
import com.hopa.app.HopaApplication
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Debug-only evaluation driver: run one goal through the same request/runner
 * path the chat uses, without any UI taps. The shell sends
 * `com.hopa.debug.START_GOAL` with the `goal` extra and receives
 * `files/eval/result-<id>.json`; `com.hopa.debug.CONFIGURE` sets the model and
 * surface settings and writes `files/eval/configure-ack.json`.
 *
 * The approval gate stays the product gate: this driver never turns autonomy on
 * and never auto-approves a payment or an outward send unless the evaluation
 * host explicitly opts into benchmark approval with the START_GOAL boolean
 * extra `benchmarkApproval=true`. Normal debug and release runs keep the
 * person's gate; only the debug-only evaluation path can simulate the person
 * answering Allow for a benchmark task.
 */
class DebugGoal : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        if (intent.action == ACTION_START_GOAL || intent.action == ACTION_CONFIGURE) {
            // A broadcast receiver is killed as an ANR after about 10-60 s, and
            // a cold app start can already use most of that window. Both
            // configure and goal execution live in a foreground service; the
            // receiver only hands the request over.
            DebugGoalService.start(appContext, intent)
        }
    }

    /** Configures the evaluation surface; handled by [DebugGoalService]. */
    internal suspend fun configureFromService(app: HopaApplication, intent: Intent) {
        try {
            configure(app, intent, app.container)
        } catch (error: Exception) {
            Log.i(TAG, "configure failed: ${error.message}")
        }
    }

    /** Runs a goal handed over by [DebugGoalService]; failures still write a result. */
    internal suspend fun runFromService(app: HopaApplication, intent: Intent) {
        try {
            runGoal(app, intent, app.container)
        } catch (error: Exception) {
            Log.i(TAG, "failed: ${error.message}")
            writeResult(app, intent.getStringExtra("id").orEmpty(), failureJson(error))
        }
    }

    private suspend fun configure(
        context: Context,
        intent: Intent,
        container: com.hopa.app.di.AppContainer,
    ) {
        val current = container.settings.settings.first()
        fun text(name: String, value: String) = if (intent.hasExtra(name)) value else null
        fun flag(name: String, value: Boolean) =
            if (intent.hasExtra(name)) intent.getBooleanExtra(name, value) else null
        val next = current.copy(
            provider = text("provider", intent.getStringExtra("provider").orEmpty()) ?: current.provider,
            endpoint = text("endpoint", intent.getStringExtra("endpoint").orEmpty()) ?: current.endpoint,
            model = text("model", intent.getStringExtra("model").orEmpty()) ?: current.model,
            screenPath = text("screenPath", intent.getStringExtra("screenPath").orEmpty()) ?: current.screenPath,
            stepSource = text("stepSource", intent.getStringExtra("stepSource").orEmpty()) ?: current.stepSource,
            stepSourceBeforeOffline = if (intent.hasExtra("stepSource")) "" else current.stepSourceBeforeOffline,
            plannerFirst = flag("plannerFirst", true) ?: current.plannerFirst,
            decisionMode = text("decisionMode", intent.getStringExtra("decisionMode").orEmpty())
                ?: current.decisionMode,
            useBridge = flag("useBridge", false) ?: false,
            accessibilityAllowed = flag("accessibilityAllowed", true) ?: current.accessibilityAllowed,
            instantCommands = flag("instantCommands", current.instantCommands) ?: current.instantCommands,
            replaySkills = flag("replaySkills", current.replaySkills) ?: current.replaySkills,
            planFirst = flag("planFirst", current.planFirst) ?: current.planFirst,
            cloudFallback = flag("cloudFallback", false) ?: false,
            vision = flag("vision", current.vision) ?: current.vision,
            ocr = flag("ocr", current.ocr) ?: current.ocr,
            treeRanker = flag("treeRanker", false) ?: false,
            hybridLadder = flag("hybridLadder", current.hybridLadder) ?: current.hybridLadder,
            notifyAnswers = false,
        )
        container.settings.update { next }
        val key = intent.getStringExtra("key")
        if (!key.isNullOrBlank()) {
            container.settings.setModelKey(key)
        }
        if (intent.getBooleanExtra("resetBudget", false)) {
            container.tokenBudget.clear()
        }
        if (intent.hasExtra("hybridMmbertUrl")) {
            container.evalHybridMmbertUrl = intent.getStringExtra("hybridMmbertUrl").orEmpty().trim()
        }
        if (intent.hasExtra("hybridVlmUrl")) {
            container.evalHybridVlmUrl = intent.getStringExtra("hybridVlmUrl").orEmpty().trim()
        }
        if (intent.hasExtra("hybridMmbertEnabled")) {
            container.evalHybridMmbertEnabled = intent.getBooleanExtra("hybridMmbertEnabled", true)
        }
        if (intent.hasExtra("hybridVlmEnabled")) {
            container.evalHybridVlmEnabled = intent.getBooleanExtra("hybridVlmEnabled", true)
        }
        // Keep the floating mascot off the benchmark screen.
        runCatching { container.floatingEntry.setEnabled(false) }
        val evalDir = evalDir(context)
        evalDir.mkdirs()
        val ack = JSONObject().apply {
            put("provider", next.provider)
            put("endpoint", next.endpoint)
            put("model", next.model)
            put("screenPath", next.screenPath)
            put("stepSource", next.stepSource)
            put("plannerFirst", next.plannerFirst)
            put("instantCommands", next.instantCommands)
            put("planFirst", next.planFirst)
            put("cloudFallback", next.cloudFallback)
            put("hybridLadder", next.hybridLadder)
            put("hybridMmbertEnabled", container.evalHybridMmbertEnabled)
            put("hybridVlmEnabled", container.evalHybridVlmEnabled)
            put("hybridMmbertUrl", container.evalHybridMmbertUrl)
            put("hybridVlmUrl", container.evalHybridVlmUrl)
            put("vision", next.vision)
            put("accessibilityAllowed", next.accessibilityAllowed)
            put("hasKey", !key.isNullOrBlank())
            put("timestamp", System.currentTimeMillis())
        }
        File(evalDir, "configure-ack.json").writeText(ack.toString())
        Log.i(TAG, "configured provider=${next.provider} model=${next.model} surface=${next.screenPath}")
    }

    private suspend fun runGoal(
        context: Context,
        intent: Intent,
        container: com.hopa.app.di.AppContainer,
    ) {
        val goal = intent.getStringExtra("goal")
            ?: intent.getStringExtra("goal_b64")?.let { encoded ->
                runCatching {
                    String(android.util.Base64.decode(encoded, android.util.Base64.NO_WRAP), Charsets.UTF_8)
                }.getOrNull()
            }.orEmpty()
        val id = intent.getStringExtra("id").orEmpty()
        if (goal.isBlank()) {
            return
        }
        val started = System.currentTimeMillis()
        val settings = container.settings.settings.first()
        // The product gate, unchanged: trust only what the person configured.
        container.useGate(settings.trustedApps.toList())
        container.useDecisions(settings.decisionMode, settings.shadowDecisions)
        val benchmarkApproval = intent.getBooleanExtra("benchmarkApproval", false)
        val revealPrivateValues = intent.getBooleanExtra("benchmarkRevealPrivateValues", false)
        container.device.revealPrivateValues = revealPrivateValues
        val approvalWatcher = if (benchmarkApproval) {
            CoroutineScope(Dispatchers.IO).launch {
                container.pendingApproval.collect { request ->
                    if (request != null) {
                        Log.i(TAG, "benchmarkApproval allowing ${request.title}")
                        delay(50)
                        container.resolveApproval(true)
                    }
                }
            }
        } else {
            null
        }
        val device = container.surfaces(settings)
        try {
            val planLines = intent.getStringExtra("plan").orEmpty()
                .split(';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val plan = if (planLines.isEmpty()) {
                null
            } else {
                val installed = runCatching { container.packages.installed() }
                    .getOrDefault(emptyList())
                AppPlan.of(goal, planLines, installed)
            }
            val conversationId = intent.getStringExtra("conversationId").orEmpty()
            val budget = intent.getLongExtra("budgetMillis", 0L).takeIf { it > 0 }
            Log.i(
                TAG,
                "goal id=$id maxSteps=${intent.getIntExtra("maxSteps", 0)} " +
                    "budget=$budget conversation=$conversationId",
            )
            val request = container.runs.request(
                goal = goal,
                device = device,
                settings = settings,
                runId = UUID.randomUUID().toString(),
                traceId = UUID.randomUUID().toString(),
                history = emptyList(),
                onProgress = null,
                appPlan = plan,
                budgetMillis = budget,
            ).copy(
                conversationId = conversationId,
                maxSteps = intent.getIntExtra("maxSteps", 0),
                maxTokensPerTurn = intent.getIntExtra("maxTokensPerTurn", 0),
            )
            val outcome = container.runTurn(request) { false }
            outcome.records.forEach { record ->
                Log.i(
                    TAG,
                    "step ${record.step} ${record.action.kind} " +
                        "${record.action.app.orEmpty()} executed=${record.executed}",
                )
            }
            Log.i(
                TAG,
                "done id=$id steps=${outcome.records.size} source=${outcome.source} " +
                    "answer=${outcome.answer.take(120)}",
            )
            writeResult(context, id, outcomeJson(id, goal, started, outcome))
        } finally {
            approvalWatcher?.cancel()
            container.device.revealPrivateValues = false
            container.releaseSurfaces()
        }
    }

    private fun outcomeJson(
        id: String,
        goal: String,
        started: Long,
        outcome: com.hopa.agent.turn.TurnOutcome,
    ): String = JSONObject().apply {
        put("id", id)
        put("goal", goal)
        put("ok", outcome.error == null && outcome.options.isEmpty())
        put("source", outcome.source.name)
        put("answer", outcome.answer)
        put("errorCode", outcome.error?.code ?: JSONObject.NULL)
        put("errorMessage", outcome.error?.message ?: JSONObject.NULL)
        put("surfaceName", outcome.surfaceName)
        put("options", JSONArray(outcome.options))
        put("executed", outcome.executed)
        put("verified", outcome.verified)
        put("recipeSaved", outcome.recipeSaved)
        put("millis", System.currentTimeMillis() - started)
        put("runMillis", outcome.millis)
        put("usage", JSONObject().apply {
            put("prompt", outcome.usage.promptTokens)
            put("completion", outcome.usage.completionTokens)
            put("total", outcome.usage.totalTokens)
        })
        put("records", JSONArray().apply {
            outcome.records.forEach { record ->
                put(JSONObject().apply {
                    put("step", record.step)
                    put("kind", record.action.kind)
                    put("ref", record.action.ref.orEmpty())
                    put("text", record.action.text.orEmpty())
                    put("app", record.action.app.orEmpty())
                    put("url", record.action.url.orEmpty())
                    put("direction", record.action.direction.orEmpty())
                    put("x", record.action.x ?: JSONObject.NULL)
                    put("y", record.action.y ?: JSONObject.NULL)
                    put("executed", record.executed)
                    put("verified", record.verified)
                    put("error", record.error.orEmpty())
                    put("classification", record.classification)
                    put("approved", record.approved ?: JSONObject.NULL)
                    put("targetKey", record.targetKey.orEmpty())
                    put("beforeHash", record.beforeHash.orEmpty())
                    put("afterHash", record.afterHash.orEmpty())
                })
            }
        })
        put("stepSources", JSONObject().apply {
            outcome.stepSources.forEach { (step, source) -> put(step.toString(), source) }
        })
        put("handoffs", JSONObject().apply {
            outcome.handoffs.forEach { (step, lines) -> put(step.toString(), JSONArray(lines)) }
        })
        put("collected", JSONObject().apply {
            outcome.collected.forEach { (key, value) -> put(key, value) }
        })
        put("pendingPlan", JSONArray(outcome.pendingPlan))
        put("narration", JSONArray(outcome.narration))
        put("timestamp", System.currentTimeMillis())
    }.toString()

    private fun failureJson(error: Throwable): String = JSONObject().apply {
        put("ok", false)
        put("source", "DEBUG_ERROR")
        put("answer", "")
        put("errorCode", "DEBUG_ERROR")
        put("errorMessage", error.message ?: error.javaClass.simpleName)
        put("records", JSONArray())
    }.toString()

    private fun writeResult(context: Context, id: String, json: String) {
        runCatching {
            val safe = id.replace(Regex("[^A-Za-z0-9_.-]"), "_").ifBlank { "default" }
            val external = evalDir(context).also { it.mkdirs() }
            File(external, "result-$safe.json").writeText(json)
            File(external, "last-result.json").writeText(json)
            val internal = File(context.filesDir, "eval").also { it.mkdirs() }
            File(internal, "result-$safe.json").writeText(json)
            File(internal, "last-result.json").writeText(json)
        }
    }

    private fun evalDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "eval")

    internal companion object {
        const val TAG = "HopaDebugGoal"
        const val ACTION_CONFIGURE = "com.hopa.debug.CONFIGURE"
        const val ACTION_START_GOAL = "com.hopa.debug.START_GOAL"
    }
}
