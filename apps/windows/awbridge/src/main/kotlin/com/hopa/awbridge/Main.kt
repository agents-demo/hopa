package com.hopa.awbridge

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.anchor.AnchorDecisionPolicy
import com.hopa.agent.decision.anchor.AnchorWithHybridFallbackPolicy
import com.hopa.agent.decision.graph.ChainDecisionPolicy
import com.hopa.agent.decision.hybrid.HybridBudget
import com.hopa.agent.decision.hybrid.HybridVlmDecisionPolicy
import com.hopa.agent.decision.hybrid.VlmStepReply
import com.hopa.agent.loop.AgentLoop
import com.hopa.agent.loop.LoopConfig
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.model.ActionScorer
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.turn.TurnContext
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorLoader
import com.hopa.engine.llama.LlamaVlmEngine
import com.hopa.mmbert.PackedMmBertScorer
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.PrintStream
import java.time.LocalDate

class AutoApproveGateway(private val rpc: RpcChannel) : ApprovalGateway {
    override suspend fun approve(request: ApprovalRequest): Boolean {
        rpc.notify("approval_approved", buildJsonObject { put("title", request.title) })
        return true
    }
}

class DenyGateway(private val rpc: RpcChannel) : ApprovalGateway {
    override suspend fun approve(request: ApprovalRequest): Boolean {
        rpc.notify("approval_denied", buildJsonObject { put("title", request.title) })
        return false
    }
}

class SystemClock : Clock {
    override fun nowMillis(): Long = System.currentTimeMillis()
    override suspend fun sleep(millis: Long) {
        if (millis > 0) delay(millis)
    }
}

private fun loadAnchors(specRoot: File, appFilter: List<String>): List<AnchorApp> {
    if (!specRoot.isDirectory) return emptyList()
    val dirs = if (appFilter.isNotEmpty()) {
        appFilter.map { File(specRoot, it) }
    } else {
        specRoot.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
    }
    return dirs.mapNotNull { dir ->
        val appF = File(dir, "app.json")
        val graphF = File(dir, "graph.json")
        val rulesF = File(dir, "rules.json")
        if (!appF.isFile || !graphF.isFile || !rulesF.isFile) return@mapNotNull null
        runCatching {
            AnchorLoader.load(appF.readText(), graphF.readText(), rulesF.readText())
        }.onFailure { err ->
            System.err.println("Skipping anchor ${dir.name}: ${err.message}")
        }.getOrNull()
    }
}

/**
 * Mode B Tier 3 stub/observer: records every remote handoff received after
 * monotone escalation from Hybrid.
 */
private class RemoteObserverPolicy(
    private val rpc: RpcChannel,
    private val handoffSummary: () -> JsonObject,
    private val answerText: String = "Remote Tier 3 observer received escalated task (stub: no cloud endpoint configured).",
) : DecisionPolicy {
    override val name: String = "remote"
    var calls: Int = 0
        private set

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        calls++
        rpc.notify(
            "remote_escalation",
            buildJsonObject {
                put("step", input.step)
                put("goal", input.context.goal)
                put("app", input.observation?.app.orEmpty())
                put("screenshot_available", !input.screenshot.isNullOrBlank())
                put("handoff_summary", handoffSummary())
            },
        )
        return DecisionOutcome(
            decision = Decision.Say(answerText),
            policy = name,
            why = "Tier 3 remote observer handled monotone escalation (local stub).",
        )
    }
}

fun main() {
    val realOut = PrintStream(System.out, true, "UTF-8")
    System.setOut(System.err)
    val rpc = RpcChannel(System.`in`.bufferedReader(Charsets.UTF_8), realOut)
    val first = rpc.readLineOrNull() ?: return
    val cmd = rpc.json.parseToJsonElement(first).jsonObject

    val goal = cmd["goal"]!!.jsonPrimitive.content
    val runId = cmd["run_id"]?.jsonPrimitive?.content ?: "aw-modeb"
    val maxSteps = cmd["max_steps"]?.jsonPrimitive?.int ?: 12
    val settle = cmd["settle_ms"]?.jsonPrimitive?.long ?: 0L
    val autoApprove = cmd["auto_approve"]?.jsonPrimitive?.booleanOrNull == true
    val allowAnchorLaunch = cmd["allow_anchor_launch"]?.jsonPrimitive?.booleanOrNull ?: true
    val hasRemoteFallback = cmd["has_remote_fallback"]?.jsonPrimitive?.booleanOrNull ?: false
    val forceHybrid = cmd["force_hybrid"]?.jsonPrimitive?.booleanOrNull ?: false
    val forcePrematureDone = cmd["force_premature_done"]?.jsonPrimitive?.booleanOrNull ?: false
    val forceMmbertMiss = cmd["force_mmbert_miss"]?.jsonPrimitive?.booleanOrNull ?: false
    val minProb = cmd["min_probability"]?.jsonPrimitive?.doubleOrNull ?: 0.30
    val minMargin = cmd["min_margin"]?.jsonPrimitive?.doubleOrNull ?: 0.10
    val minTopLogit = cmd["min_top_logit"]?.jsonPrimitive?.doubleOrNull ?: HybridVlmDecisionPolicy.DEFAULT_MIN_TOP_LOGIT
    val imageMaxTokens = cmd["image_max_tokens"]?.jsonPrimitive?.intOrNull ?: LlamaVlmEngine.DEFAULT_IMAGE_MAX_TOKENS
    val vlmMaxTokens = cmd["vlm_max_tokens"]?.jsonPrimitive?.intOrNull ?: 192
    val hybridMaxSteps = cmd["hybrid_max_steps"]?.jsonPrimitive?.intOrNull ?: HybridBudget.DEFAULT_MAX_STEPS
    val hybridMaxWallMs = cmd["hybrid_max_wall_s"]?.jsonPrimitive?.longOrNull?.let { it * 1000L } ?: HybridBudget.DEFAULT_BUDGET_MS
    val threads = cmd["threads"]?.jsonPrimitive?.intOrNull ?: Runtime.getRuntime().availableProcessors().coerceIn(2, 6)

    val specDir = File(cmd["spec_dir"]?.jsonPrimitive?.contentOrNull ?: "spec/anchors")
    val appFilter = (cmd["anchor_apps"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
    val mmbertPath = cmd["mmbert_gguf"]?.jsonPrimitive?.contentOrNull
    val vlmPath = cmd["vlm_gguf"]?.jsonPrimitive?.contentOrNull
    val mmprojPath = cmd["mmproj_gguf"]?.jsonPrimitive?.contentOrNull

    val anchors = if (forceHybrid) emptyList() else loadAnchors(specDir, appFilter)
    val tStart = System.currentTimeMillis()
    val routeLog = mutableListOf<String>()
    val hybridLog = mutableListOf<String>()
    var mmbertCalls = 0
    var mmbertLoadMs = -1L
    var mmbertTotalMs = 0L

    // Packed-attention mmBERT (CPU-only JNI, zero HTTP) — loaded once if configured.
    val rawScorer: PackedMmBertScorer? = mmbertPath?.takeIf { it.isNotBlank() }?.let { path ->
        val t0 = System.currentTimeMillis()
        PackedMmBertScorer.open(File(path), threads = threads).also {
            mmbertLoadMs = System.currentTimeMillis() - t0
            rpc.notify(
                "mmbert_loaded",
                buildJsonObject {
                    put("path", path)
                    put("load_ms", mmbertLoadMs)
                    put("threads", threads)
                },
            )
        }
    }

    val wrappedScorer: ActionScorer? = rawScorer?.let { inner ->
        object : ActionScorer {
            override fun score(goal: String, screen: String, candidates: List<String>): FloatArray {
                val t0 = System.currentTimeMillis()
                mmbertCalls++
                val res = inner.score(goal, screen, candidates)
                val dt = System.currentTimeMillis() - t0
                mmbertTotalMs += dt
                rpc.notify(
                    "mmbert_call",
                    buildJsonObject {
                        put("call", mmbertCalls)
                        put("n_candidates", candidates.size)
                        put("elapsed_ms", dt)
                        put("top_logit", res.maxOrNull()?.toDouble() ?: Double.NaN)
                    },
                )
                return if (forceMmbertMiss) FloatArray(res.size) { 0.0f } else res
            }
        }
    }

    // Lazy CPU-only in-process local VLM (llama.cpp + mtmd, zero HTTP).
    val vlmEngine = LlamaVlmEngine(
        modelPath = { vlmPath?.takeIf { it.isNotBlank() } },
        mmprojPath = { mmprojPath?.takeIf { it.isNotBlank() } },
        contextTokens = 4_096,
        threads = threads,
        imageMaxTokens = imageMaxTokens,
    )

    runBlocking {
        try {
            val clock = SystemClock()
            val device = RpcDevice(rpc)
            val recorder = InMemoryRunRecorder()
            val executor = ActionExecutor(
                device = device,
                browser = null,
                system = null,
                sandbox = null,
                policy = { ApprovalPolicy(autonomous = true) },
                approval = if (autoApprove) AutoApproveGateway(rpc) else DenyGateway(rpc),
                recorder = recorder,
                factory = RunRecordFactory(clock),
                clock = clock,
            )

            val vlmPort = if (!vlmPath.isNullOrBlank() || forcePrematureDone) {
                LlamaHybridVlmPort(
                    engine = vlmEngine,
                    screenshotProvider = { device.screenshot() },
                    maxTokens = vlmMaxTokens,
                    onEvent = { ev, fields ->
                        rpc.notify(
                            ev,
                            buildJsonObject {
                                fields.forEach { (k, v) -> put(k, v) }
                            },
                        )
                    },
                    forceReply = if (forcePrematureDone) {
                        { _, _, _ -> VlmStepReply.Done("Done!", "forced premature done for escalation smoke test") }
                    } else {
                        null
                    },
                )
            } else {
                null
            }

            val anchorPolicy = AnchorDecisionPolicy(
                goal = goal,
                apps = anchors,
                now = LocalDate.now(),
                allowLaunch = allowAnchorLaunch,
            )

            val historyScorer: (suspend (String, String, String, List<String>) -> FloatArray)? = rawScorer?.let { inner ->
                { g, h, s, cands ->
                    val t0 = System.currentTimeMillis()
                    mmbertCalls++
                    val res = inner.scoreWithHistory(g, h, s, cands)
                    val dt = System.currentTimeMillis() - t0
                    mmbertTotalMs += dt
                    rpc.notify(
                        "mmbert_call",
                        buildJsonObject {
                            put("call", mmbertCalls)
                            put("n_candidates", cands.size)
                            put("history_len", h.length)
                            put("elapsed_ms", dt)
                            put("top_logit", res.maxOrNull()?.toDouble() ?: Double.NaN)
                        },
                    )
                    if (forceMmbertMiss) FloatArray(res.size) { 0.0f } else res
                }
            }

            var falseDoneBlocked = 0
            val hybridPolicy = HybridVlmDecisionPolicy(
                scorer = { wrappedScorer },
                scoreWithHistory = historyScorer,
                vlm = vlmPort,
                budget = HybridBudget(maxSteps = hybridMaxSteps, budgetMillis = hybridMaxWallMs),
                minProbability = minProb,
                minMargin = minMargin,
                minTopLogit = minTopLogit,
                onOutcome = { msg ->
                    if (msg.contains("false-done blocked")) falseDoneBlocked++
                    hybridLog += msg
                    rpc.notify("hybrid_event", buildJsonObject { put("msg", msg) })
                },
            )

            val ladder = AnchorWithHybridFallbackPolicy(
                anchor = anchorPolicy,
                hybrid = hybridPolicy,
                hasRemoteFallback = { hasRemoteFallback },
                enabled = { true },
                onRoute = { msg ->
                    routeLog += msg
                    rpc.notify("route_event", buildJsonObject { put("msg", msg) })
                },
            )

            val handoffSummary: () -> JsonObject = {
                buildJsonObject {
                    put("route_log", JsonArray(routeLog.map { JsonPrimitive(it) }))
                    put("hybrid_log", JsonArray(hybridLog.map { JsonPrimitive(it) }))
                    put("mmbert_calls", mmbertCalls)
                    put("vlm_calls", vlmPort?.calls ?: 0)
                    put("history", hybridPolicy.tracker.historyText())
                    put("tracker", hybridPolicy.tracker.summary())
                }
            }
            val remoteStub = cmd["remote_stub"]?.jsonPrimitive?.booleanOrNull ?: false
            val remoteCfg = if (hasRemoteFallback && !remoteStub) {
                RemoteModelConfig.load(cmd["env_file"]?.jsonPrimitive?.contentOrNull)
            } else {
                null
            }
            val liveRemote = remoteCfg?.let { cfg ->
                RemoteModelPolicy(
                    model = cfg.buildClient(),
                    modelName = cfg.model,
                    rpc = rpc,
                    handoffSummary = handoffSummary,
                    maxCalls = cmd["remote_max_steps"]?.jsonPrimitive?.intOrNull ?: 8,
                )
            }
            val remoteObserver = RemoteObserverPolicy(
                rpc = rpc,
                handoffSummary = handoffSummary,
            )
            val remotePolicy: DecisionPolicy = liveRemote ?: remoteObserver
            val policy = if (hasRemoteFallback) {
                ChainDecisionPolicy(listOf(ladder, remotePolicy))
            } else {
                ladder
            }

            val knowledge = CatalogSnapshot("aw-modeb", emptyList(), emptyList(), ApprovalPolicyData, emptyList())
            val loop = AgentLoop(
                policy = policy,
                device = device,
                executor = executor,
                recorder = recorder,
                clock = clock,
                config = LoopConfig(maxSteps = maxSteps, settleMillis = settle),
                knowledge = knowledge,
            )

            val result = loop.run(runId, "trace-$runId", TurnContext(goal = goal, vision = false))
            // Ensure lazy VLM weights are always freed at turn end.
            hybridPolicy.release()

            val remoteCallsCount = liveRemote?.calls ?: remoteObserver.calls
            val totalMs = System.currentTimeMillis() - tStart
            val resolvedBy = when {
                remoteCallsCount > 0 -> "remote"
                hybridLog.isNotEmpty() || mmbertCalls > 0 || (vlmPort?.calls ?: 0) > 0 -> "hybrid"
                result.error == null && result.records.isNotEmpty() -> "anchor"
                else -> "none"
            }

            val hybridSteps = hybridPolicy.tracker.stepsTaken
            val remoteSteps = remoteCallsCount
            val anchorSteps = (result.records.size - hybridSteps).coerceAtLeast(0)
            rpc.notify(
                "done",
                buildJsonObject {
                    put("answer", result.answer)
                    put("error", result.error?.message)
                    put("resolved_by", resolvedBy)
                    put(
                        "steps_by_tier",
                        buildJsonObject {
                            put("anchor", anchorSteps)
                            put("hybrid", hybridSteps)
                            put("remote", remoteSteps)
                        },
                    )
                    put("false_done_blocked", falseDoneBlocked)
                    put("route_log", JsonArray(routeLog.map { JsonPrimitive(it) }))
                    put("hybrid_log", JsonArray(hybridLog.map { JsonPrimitive(it) }))
                    put("anchors_loaded", anchors.size)
                    put("mmbert_calls", mmbertCalls)
                    put("mmbert_load_ms", mmbertLoadMs)
                    put("mmbert_total_ms", mmbertTotalMs)
                    put("mmbert_jni_loaded", PackedMmBertScorer.libraryLoaded)
                    put("vlm_jni_loaded", LlamaVlmEngine.libraryLoaded)
                    put("vlm_calls", vlmPort?.calls ?: 0)
                    put("vlm_load_transitions", vlmPort?.loadTransitions ?: 0)
                    put("vlm_releases", vlmPort?.releases ?: 0)
                    put("vlm_is_loaded_after_turn", vlmEngine.isLoaded)
                    put("remote_calls", remoteCallsCount)
                    put("remote_mode", if (liveRemote != null) "live" else "stub")
                    put("remote_model", liveRemote?.modelName ?: "")
                    put("remote_error", liveRemote?.lastError)
                    put(
                        "remote_tokens",
                        buildJsonObject {
                            put("prompt", liveRemote?.promptTokens ?: 0)
                            put("completion", liveRemote?.completionTokens ?: 0)
                            put("total", liveRemote?.totalTokens ?: 0)
                        },
                    )
                    put("screenshots_captured", device.screenshotCount)
                    put("elapsed_ms", totalMs)
                    put("chain_ok", recorder.verify(runId))
                    put(
                        "steps",
                        JsonArray(
                            result.records.map { r ->
                                buildJsonObject {
                                    put("step", r.step)
                                    put("kind", r.action.kind)
                                    put("ref", r.action.ref)
                                    put("x", r.action.x)
                                    put("y", r.action.y)
                                    put("executed", r.executed)
                                    put("verified", r.verified)
                                    put("error", r.error)
                                    put("changed", r.beforeHash != r.afterHash)
                                }
                            },
                        ),
                    )
                    put(
                        "handoffs",
                        JsonObject(
                            result.handoffs.mapKeys { it.key.toString() }.mapValues { (_, list) ->
                                JsonArray(list.map { JsonPrimitive(it) })
                            },
                        ),
                    )
                },
            )
        } finally {
            vlmEngine.release()
            rawScorer?.close()
        }
    }
}
