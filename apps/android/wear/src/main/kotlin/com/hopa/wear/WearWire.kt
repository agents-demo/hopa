package com.hopa.wear

import android.content.Context
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable

/**
 * The wire between the watch and the phone. Both installs share one
 * applicationId, so the Wearable Data Layer pairs them without a code.
 *
 * Status: `working|<line>` or `idle|<line>`. Commands: `ask`, `stop`, `open`.
 */
object WearWire {
    const val STATUS_PATH = "/hopa/status"
    const val COMMAND_PATH = "/hopa/command"
    const val ASK = "ask"
    const val STOP = "stop"
    const val OPEN = "open"

    fun listen(context: Context, onStatus: (busy: Boolean, text: String) -> Unit): MessageClient.OnMessageReceivedListener {
        val listener = MessageClient.OnMessageReceivedListener { event ->
            if (event.path != STATUS_PATH) return@OnMessageReceivedListener
            val raw = String(event.data)
            val cut = raw.indexOf('|')
            val busy = (if (cut >= 0) raw.substring(0, cut) else raw) == "working"
            val text = if (cut >= 0) raw.substring(cut + 1) else ""
            onStatus(busy, text)
        }
        Wearable.getMessageClient(context).addListener(listener)
        return listener
    }

    fun stopListening(context: Context, listener: MessageClient.OnMessageReceivedListener) {
        runCatching { Wearable.getMessageClient(context).removeListener(listener) }
    }

    /** Fire and forget: the phone is the only node this app talks to. */
    fun send(context: Context, command: String) {
        val message = Wearable.getMessageClient(context)
        Wearable.getNodeClient(context).connectedNodes.addOnSuccessListener { nodes ->
            nodes.forEach { node ->
                runCatching { message.sendMessage(node.id, COMMAND_PATH, command.toByteArray()) }
            }
        }
    }
}
