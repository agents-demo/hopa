package com.hopa.app.service

import android.content.Context
import com.google.android.gms.wearable.PutDataRequest
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.launch
import com.google.android.gms.wearable.Wearable

/**
 * The one place that talks to a paired watch. The phone owns the run; the
 * watch mirrors it. No watch, no Play services or a dead node: silence, never
 * a crash.
 *
 * Payload: `<state>|<startedAtMillis>|<line>|<detail>`.
 */
object WatchStatus {
    const val PATH = "/hopa/status"
    const val STATE_PATH = "/hopa/state"
    const val IDLE = "idle"
    const val WORKING = "working"
    const val NEEDS = "needs"

    /** The last status sent, replayed to a watch that just connected. */
    @Volatile
    private var last = payload(IDLE, "")

    private const val PREFS = "watch_status"
    private const val KEY = "payload"

    /** Widget refreshes are fire-and-forget; a refused update is not an error. */
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )

    fun payload(
        state: String,
        line: String,
        detail: String = "",
        startedAt: Long = 0L,
    ): String = "$state|$startedAt|$line|$detail"

    fun publish(context: Context, payload: String) {
        last = payload
        remember(context, payload)
        // A DataItem survives a dead node and a closed app, so the watch can
        // open on the current state instead of asking again.
        runCatching {
            Wearable.getDataClient(context).putDataItem(
                PutDataRequest.create(STATE_PATH).setData(payload.toByteArray()),
            )
        }
        send(context, payload)
        // The home-screen widget is a static snapshot: ask it to redraw.
        scope.launch {
            try {
                com.hopa.app.widget.HopaWidget().updateAll(context)
            } catch (ignored: Exception) {
                // A refused widget update is not a run failure.
            }
        }
    }

    /** The last payload, kept for the widget and for a cold start. */
    fun remember(context: Context, payload: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, payload)
            .apply()
    }

    fun remembered(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()

    /** One line for a surface that has no way to ask, like the widget. */
    fun label(context: Context): String {
        val parts = remembered(context).split('|', limit = 4)
        return when (parts.getOrNull(0)) {
            WORKING -> parts.getOrNull(2).orEmpty().ifBlank { "HOPA is working" }
            NEEDS -> parts.getOrNull(2).orEmpty().ifBlank { "Needs your OK" }
            else -> "Ready when you are"
        }
    }

    fun current(): String = last

    /** Answer one node, e.g. a watch that just opened and asked. */
    fun sendTo(context: Context, nodeId: String, payload: String = last) {
        runCatching {
            Wearable.getMessageClient(context).sendMessage(nodeId, PATH, payload.toByteArray())
        }
    }

    private fun send(context: Context, payload: String) {
        runCatching {
            val messages = Wearable.getMessageClient(context)
            Wearable.getNodeClient(context).connectedNodes.addOnSuccessListener { nodes ->
                nodes.forEach { node ->
                    runCatching { messages.sendMessage(node.id, PATH, payload.toByteArray()) }
                }
            }
        }
    }
}
