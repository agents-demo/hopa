package com.hopa.wear

import android.content.Context
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable

/**
 * The wire between the watch and the phone. Both installs share one
 * applicationId, so the Wearable Data Layer pairs them without a code.
 *
 * Status: `<state>|<startedAtMillis>|<line>|<detail>`. `state` is `working`,
 * `idle` or `needs`; the watch counts from the stamp so the phone does not send
 * a message every second. Commands: `ask`, `stop`, `open`, `status`, `say|<text>`.
 */
object WearWire {
    const val STATUS_PATH = "/hopa/status"
    const val STATE_PATH = "/hopa/state"
    const val COMMAND_PATH = "/hopa/command"
    const val ASK = "ask"
    const val STOP = "stop"
    const val OPEN = "open"
    const val STATUS = "status"
    const val SAY = "say"
    const val BEAT = "beat"

    const val IDLE = "idle"
    const val WORKING = "working"
    const val NEEDS = "needs"

    /** One status line from the phone, already split. */
    data class Status(
        val state: String,
        val startedAt: Long,
        val line: String,
        val detail: String,
    )

    fun listen(
        context: Context,
        onStatus: (Status) -> Unit,
    ): MessageClient.OnMessageReceivedListener {
        val listener = MessageClient.OnMessageReceivedListener { event ->
            if (event.path != STATUS_PATH) return@OnMessageReceivedListener
            onStatus(parse(String(event.data)))
        }
        Wearable.getMessageClient(context).addListener(listener)
        return listener
    }

    /** `<state>|<startedAt>|<line>|<detail>`, tolerant of a short payload. */
    fun parse(raw: String): Status {
        val parts = raw.split('|', limit = 4)
        return Status(
            state = parts.getOrNull(0).orEmpty(),
            startedAt = parts.getOrNull(1)?.toLongOrNull() ?: 0L,
            line = parts.getOrNull(2).orEmpty(),
            detail = parts.getOrNull(3).orEmpty(),
        )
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
