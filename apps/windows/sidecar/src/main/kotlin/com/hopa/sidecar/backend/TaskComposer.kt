package com.hopa.sidecar.backend

import com.hopa.backend.devices.HouseholdDevice
import com.hopa.backend.link.FileFields
import com.hopa.backend.link.TaskDraft

/**
 * The window's one way to send a task to another household device. The
 * sidecar owns the content key and the link, so the goal (and, for a file
 * handoff, the file) reaches the wire sealed and the window never sees either.
 */
internal fun interface TaskSender {
    /**
     * Seals [goal] — and, when [filePath] names a file, that file — and sends a
     * `task.create`; returns the client task id.
     */
    suspend fun send(toDeviceId: String, goal: String, filePath: String?): String
}

/** The household's devices for the composer's picker. */
internal fun interface DeviceLister {
    /** Throws [com.hopa.backend.devices.DeviceListException] with a stable code. */
    suspend fun list(): List<HouseholdDevice>
}

/** A send that cannot start or left the machine; [code] is what the window shows. */
internal class TaskSendException(
    val code: String,
    message: String = code,
) : Exception(message)

/**
 * The one place a sealed send is composed and put on the link: build the
 * `task.create` from the goal (and, when present, the file fields), then wait
 * for the server's acceptance. A refusal is the server's own code; silence is
 * `E_TIMEOUT`; a create is never reported as accepted before the server says so.
 */
internal suspend fun composeAndSend(
    gateway: BackendGateway,
    session: BackendSession,
    contentKey: ByteArray,
    toDeviceId: String,
    goal: String,
    file: FileFields?,
): String {
    val frame = try {
        TaskDraft.create(contentKey, toDeviceId, session.deviceId, goal, file = file)
    } catch (invalid: IllegalArgumentException) {
        throw TaskSendException("E_SCHEMA", "the goal must be 1..${TaskDraft.MAX_GOAL_CHARS} characters")
    }
    return when (val outcome = gateway.sendTask(frame)) {
        is TaskSendOutcome.Accepted -> outcome.taskId
        is TaskSendOutcome.Refused -> throw TaskSendException(outcome.code, "the task was not accepted")
        TaskSendOutcome.TimedOut ->
            throw TaskSendException("E_TIMEOUT", "the server did not accept the task")
    }
}
