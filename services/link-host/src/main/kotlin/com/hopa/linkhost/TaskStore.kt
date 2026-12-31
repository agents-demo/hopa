package com.hopa.linkhost

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

/** One task as the link host remembers it: the public protocol task shape. */
data class TaskRecord(
    val operationId: String,
    val taskId: String,
    val toDeviceId: String,
    val state: String,
    val summary: String? = null,
    val updatedAt: String,
)

/** `tasks.json`: at most the last [maxTasks] records, written atomically with mode 0600. */
class TaskStore(
    private val dataDir: DataDir,
    private val maxTasks: Int = 500,
) {
    private val gate = Mutex()
    private val tasks = mutableListOf<TaskRecord>()

    init {
        load()
    }

    private fun load() {
        val text = dataDir.readTasksText() ?: return
        val elements = try {
            (com.hopa.contracts.json.HopaJson.element.parseToJsonElement(text) as? JsonArray)
                ?: throw DataDirException("tasks file is unusable")
        } catch (failure: DataDirException) {
            throw failure
        } catch (failure: Exception) {
            throw DataDirException("tasks file is unusable", failure)
        }
        val loaded = elements.map { element ->
            val payload = element as? JsonObject ?: throw DataDirException("tasks file is unusable")
            TaskRecord(
                operationId = payload.required("operationId"),
                taskId = payload.required("taskId"),
                toDeviceId = payload.required("toDeviceId"),
                state = payload.required("state"),
                summary = optionalString(payload, "summary"),
                updatedAt = payload.required("updatedAt"),
            )
        }
        tasks.addAll(loaded.takeLast(maxTasks))
    }

    suspend fun findByTaskId(taskId: String): TaskRecord? = gate.withLock {
        tasks.lastOrNull { it.taskId == taskId }
    }

    suspend fun findByOperationId(operationId: String): TaskRecord? = gate.withLock {
        tasks.lastOrNull { it.operationId == operationId }
    }

    suspend fun save(record: TaskRecord) {
        gate.withLock {
            tasks.removeAll { existing ->
                existing.taskId == record.taskId || existing.operationId == record.operationId
            }
            tasks.add(record)
            while (tasks.size > maxTasks) {
                tasks.removeAt(0)
            }
            persist()
        }
    }

    suspend fun all(): List<TaskRecord> = gate.withLock { tasks.toList() }

    private fun persist() {
        val json = JsonArray(tasks.map { it.toJsonObject() })
        dataDir.writeTasksText(json.toString())
    }

    companion object {
        fun nowIso(clockMs: Long): String = Instant.ofEpochMilli(clockMs).toString()
    }
}

private fun JsonObject.required(key: String): String {
    val value = this[key] as? JsonPrimitive ?: throw DataDirException("tasks file is unusable")
    if (!value.isString) throw DataDirException("tasks file is unusable")
    return value.contentOrNull?.takeIf { it.isNotBlank() }
        ?: throw DataDirException("tasks file is unusable")
}

private fun optionalString(payload: JsonObject, key: String): String? {
    val value = payload[key] ?: return null
    val primitive = value as? JsonPrimitive ?: throw DataDirException("tasks file is unusable")
    if (!primitive.isString) throw DataDirException("tasks file is unusable")
    return primitive.contentOrNull
}
