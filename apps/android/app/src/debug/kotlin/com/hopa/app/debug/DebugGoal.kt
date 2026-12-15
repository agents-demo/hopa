package com.hopa.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.hopa.agent.plan.AppPlan
import com.hopa.app.HopaApplication
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Debug-only: run one goal through the same request/runner path the chat uses,
 * without any UI taps. The shell sends `com.hopa.debug.START_GOAL` with the
 * `goal` extra; the progress and the token count go to `HopaDebugGoal`.
 */
class DebugGoal : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val goal = intent.getStringExtra("goal").orEmpty()
        Log.i(TAG, "onReceive action=${intent.action} goalChars=${goal.length}")
        if (goal.isBlank()) {
            return
        }
        val pending = goAsync()
        val container = (context.applicationContext as HopaApplication).container
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val settings = container.settings.settings.first()
                // Debug hook: skip the approval sheet so the action reaches the
                // executor; the grant gate inside it still applies.
                container.useGate(settings.trustedApps.toList(), autonomous = true)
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
                        // The plan stays PROPOSED: only the person's approval
                        // (the plan card) approves a plan. An outward chain
                        // therefore asks honestly and never auto-sends.
                        AppPlan.of(goal, planLines, installed)
                    }
                    val request = container.request(
                        goal = goal,
                        device = device,
                        settings = settings,
                        runId = UUID.randomUUID().toString(),
                        traceId = UUID.randomUUID().toString(),
                        history = emptyList(),
                        onProgress = null,
                        appPlan = plan,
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
                        "done steps=${outcome.records.size} usage=${outcome.usage} " +
                            "answer=${outcome.answer.take(120)}",
                    )
                    Log.i(TAG, "handoffs=${outcome.handoffs} steps=${outcome.stepSources}")
                } finally {
                    container.releaseSurfaces()
                }
            } catch (error: Exception) {
                Log.i(TAG, "failed: ${error.message}")
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "HopaDebugGoal"
    }
}
