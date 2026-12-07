package com.hopa.app.service

import android.content.Context
import com.google.android.gms.wearable.PutDataRequest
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

    fun payload(
        state: String,
        line: String,
        detail: String = "",
        startedAt: Long = 0L,
    ): String = "$state|$startedAt|$line|$detail"

    fun publish(context: Context, payload: String) {
        last = payload
        // A DataItem survives a dead node and a closed app, so the watch can
        // open on the current state instead of asking again.
        runCatching {
            Wearable.getDataClient(context).putDataItem(
                PutDataRequest.create(STATE_PATH).setData(payload.toByteArray()),
            )
        }
        send(context, payload)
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
