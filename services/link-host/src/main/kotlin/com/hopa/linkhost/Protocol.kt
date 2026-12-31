package com.hopa.linkhost

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The stable link-host protocol error codes. */
object ErrorCodes {
    const val SCHEMA = "E_SCHEMA"
    const val KEY_WAITING = "E_KEY_WAITING"
    const val LINK_DOWN = "E_LINK_DOWN"
    const val UNKNOWN = "E_UNKNOWN"
    const val NOT_FOUND = "E_NOT_FOUND"
    const val DEVICE = "E_DEVICE"
    const val AUTH = "E_AUTH"
}

/** One device row in a `devices` response. */
data class DeviceEntry(
    val deviceId: String,
    val name: String,
    val platform: String,
    val reachable: Boolean,
    val hasKey: Boolean,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("deviceId", deviceId)
        put("name", name)
        put("platform", platform)
        put("reachable", reachable)
        put("hasKey", hasKey)
    }
}

fun TaskRecord.toJsonObject(): JsonObject = buildJsonObject {
    put("taskId", taskId)
    put("operationId", operationId)
    put("toDeviceId", toDeviceId)
    put("state", state)
    summary?.let { put("summary", it) }
    put("updatedAt", updatedAt)
}

/** Builders for every NDJSON response and event; one place keeps the field names exact. */
object Protocol {
    const val VERSION = 1

    fun hello(signedIn: Boolean, keyHeld: Boolean): JsonObject = buildJsonObject {
        put("type", "hello")
        put("protocol", VERSION)
        put("signedIn", signedIn)
        put("keyHeld", keyHeld)
    }

    fun session(signedIn: Boolean, keyHeld: Boolean): JsonObject = buildJsonObject {
        put("type", "session")
        put("signedIn", signedIn)
        put("keyHeld", keyHeld)
    }

    fun keyReady(): JsonObject = buildJsonObject {
        put("type", "key.ready")
    }

    fun linkState(connected: Boolean, reason: String?): JsonObject = buildJsonObject {
        put("type", "link.state")
        put("connected", connected)
        reason?.takeIf { it.isNotBlank() }?.let { put("reason", it) }
    }

    fun taskUpdated(task: TaskRecord): JsonObject = buildJsonObject {
        put("type", "task.updated")
        put("task", task.toJsonObject())
    }

    fun error(id: String?, code: String): JsonObject = buildJsonObject {
        put("type", "error")
        putId(id)
        put("code", code)
    }

    fun status(
        id: String?,
        signedIn: Boolean,
        keyHeld: Boolean,
        connected: Boolean,
        deviceId: String?,
        accountHash: String?,
    ): JsonObject = buildJsonObject {
        put("type", "status")
        putId(id)
        put("signedIn", signedIn)
        put("keyHeld", keyHeld)
        put("connected", connected)
        deviceId?.takeIf { it.isNotBlank() }?.let { put("deviceId", it) }
        accountHash?.takeIf { it.isNotBlank() }?.let { put("accountHash", it) }
    }

    fun devices(id: String?, devices: List<DeviceEntry>): JsonObject = buildJsonObject {
        put("type", "devices")
        putId(id)
        put("devices", kotlinx.serialization.json.JsonArray(devices.map { it.toJson() }))
    }

    fun taskSent(id: String?, taskId: String, replayed: Boolean): JsonObject = buildJsonObject {
        put("type", "task.sent")
        putId(id)
        put("taskId", taskId)
        put("replayed", replayed)
    }

    fun task(id: String?, task: TaskRecord): JsonObject = buildJsonObject {
        put("type", "task")
        putId(id)
        put("task", task.toJsonObject())
    }

    fun bye(id: String?): JsonObject = buildJsonObject {
        put("type", "bye")
        putId(id)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putId(id: String?) {
        if (id == null) {
            put("id", JsonNull)
        } else {
            put("id", JsonPrimitive(id))
        }
    }
}
