package com.hopa.sidecar.backend

import com.hopa.backend.devices.HouseholdDevice

/**
 * The window's one way to send a task to another household device. The
 * sidecar owns the content key and the link, so the goal reaches the wire
 * sealed and the window never sees either.
 */
internal fun interface TaskSender {
    /** Seals [goal] and sends a `task.create`; returns the client task id. */
    suspend fun send(toDeviceId: String, goal: String): String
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
