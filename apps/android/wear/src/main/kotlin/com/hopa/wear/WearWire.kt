package com.hopa.wear

import android.content.Context
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable

/**
 * The wire between the watch and the phone. Both installs share one
 * applicationId, so the Wearable Data Layer pairs them without a code.
 *
 * Status: `working|<startedAtMillis>|<line>` or `idle|0|<line>`; the watch
 * counts from the stamp so the phone does not send a message every second.
 * Commands: `ask`, `stop`, `open`.
 */
object WearWire {
    const val STATUS_PATH = "/hopa/status"
    const val COMMAND_PATH = "/hopa/command"
    const val ASK = "ask"
    const val STOP = "stop"
    const val OPEN = "open"
    const val STATUS = "status"

    fun listen(
        context: Context,
        onStatus: (busy: Boolean, startedAt: Long, text: String) -> Unit,
    ): MessageClient.OnMessageReceivedListener {
        val listener = MessageClient.OnMessageReceivedListener { event ->
            if (event.path != STATUS_PATH) return@OnMessageReceivedListener
            val raw = String(event.data)
            val parts = raw.split('|', limit = 3)
            val busy = parts.firstOrNull() == "working"
            val startedAt = parts.getOrNull(1)?.toLongOrNull() ?: 0L
            val text = parts.getOrNull(2).orEmpty()
            onStatus(busy, startedAt, text)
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
