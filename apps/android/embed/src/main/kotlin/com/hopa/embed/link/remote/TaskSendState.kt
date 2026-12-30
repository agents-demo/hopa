package com.hopa.embed.link.remote

/** How the last task this phone sent to a peer is going. */
sealed interface TaskSendState {
    data object Idle : TaskSendState

    /** The frame left this phone; the server has not accepted or refused it yet. */
    data class Sending(val toName: String) : TaskSendState

    /** The server accepted the create; [taskId] is the id it routes under. */
    data class Sent(val toName: String, val taskId: String) : TaskSendState

    /** The peer ran the task and its answer came back sealed. */
    data class Replied(val toName: String, val text: String) : TaskSendState

    /** A stable code only; an English message never crosses the wire. */
    data class Failed(val code: String) : TaskSendState
}
