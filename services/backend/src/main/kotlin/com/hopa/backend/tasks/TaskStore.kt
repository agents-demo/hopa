package com.hopa.backend.tasks

import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The event body written when a task is closed past its deadline. */
val E_DEADLINE_BODY: JsonObject = buildJsonObject { put("code", "E_DEADLINE") }

/** The event body written when a task exhausts its delivery retries. */
val E_UNDELIVERABLE_BODY: JsonObject = buildJsonObject { put("code", "E_UNDELIVERABLE") }

/**
 * One task as the backend sees it: an identified message, its route, and the
 * durable state a reconnect resumes from.
 */
data class TaskRecord(
    val id: String,
    val groupId: String,
    val memberId: String,
    val from: String,
    val to: String,
    val messageId: String,
    val trace: String,
    val ts: Long,
    val body: JsonObject,
    val state: String,
    val deadlineAt: Long,
    /** The envelope type this task is delivered as; server diagnostics set it. */
    val type: String = "task.create",
)

interface TaskStore {
    /** True when this message id won the idempotency window, false when it was already live. */
    fun remember(groupId: String, messageId: String, task: TaskRecord): Boolean

    fun recall(groupId: String, messageId: String): TaskRecord?

    fun find(taskId: String, groupId: String): TaskRecord?

    fun update(task: TaskRecord)

    fun pendingFor(deviceId: String, groupId: String, now: Long): List<TaskRecord>

    fun markDelivered(taskId: String, groupId: String)

    fun event(taskId: String, groupId: String, kind: String, body: JsonObject, at: Long)

    /**
     * Closes every non-terminal task past its deadline (state `failed`, an
     * `expired` event each) and returns what it closed. Called per group on
     * the tenant's next hello, not by a global sweeper.
     */
    fun expireDue(groupId: String, now: Long): List<TaskRecord>

    /**
     * Closes one task that exhausted its delivery retries (state `failed`, an
     * `undeliverable` event) in a single transaction, like [expireDue]. Returns
     * the closed row, or null when the task is already terminal or absent.
     */
    fun failUndeliverable(taskId: String, groupId: String, now: Long): TaskRecord?

    /** How many successful deliveries (kind `deliver` events) a task has had. */
    fun deliveryCount(taskId: String, groupId: String): Int

    /** The task's event kinds, in the order they were recorded. */
    fun eventKinds(taskId: String, groupId: String): List<String>
}

class InMemoryTaskStore : TaskStore {
    private val byMessage = ConcurrentHashMap<String, TaskRecord>()
    private val byId = ConcurrentHashMap<String, TaskRecord>()
    private val events = ConcurrentHashMap<String, MutableList<Pair<String, JsonObject>>>()

    override fun remember(groupId: String, messageId: String, task: TaskRecord): Boolean {
        val key = key(groupId, messageId)
        if (byMessage.putIfAbsent(key, task) != null) return false
        byId[task.id] = task
        return true
    }

    override fun recall(groupId: String, messageId: String): TaskRecord? =
        byMessage[key(groupId, messageId)]

    override fun find(taskId: String, groupId: String): TaskRecord? =
        byId[taskId]?.takeIf { it.groupId == groupId }

    override fun update(task: TaskRecord) {
        byId[task.id] = task
        byMessage[key(task.groupId, task.messageId)] = task
    }

    override fun pendingFor(deviceId: String, groupId: String, now: Long): List<TaskRecord> =
        byId.values
            .filter {
                it.to == deviceId &&
                    it.groupId == groupId &&
                    it.state in setOf("queued", "delivered", "needs_approval") &&
                    it.deadlineAt > now
            }
            .sortedBy { it.ts }

    override fun markDelivered(taskId: String, groupId: String) {
        byId[taskId]?.let { update(it.copy(state = "delivered")) }
    }

    override fun event(taskId: String, groupId: String, kind: String, body: JsonObject, at: Long) {
        events.computeIfAbsent(taskId) { Collections.synchronizedList(mutableListOf()) }
            .add(kind to body)
    }

    override fun expireDue(groupId: String, now: Long): List<TaskRecord> {
        val closed = byId.values
            .filter {
                it.groupId == groupId &&
                    it.state in EXPIRABLE_STATES &&
                    it.deadlineAt <= now
            }
            .map { it.copy(state = "failed") }
        closed.forEach { task ->
            update(task)
            event(task.id, groupId, "expired", E_DEADLINE_BODY, now)
        }
        return closed
    }

    override fun failUndeliverable(taskId: String, groupId: String, now: Long): TaskRecord? {
        val task = byId[taskId]?.takeIf { it.groupId == groupId } ?: return null
        if (task.state !in EXPIRABLE_STATES) return null
        val failed = task.copy(state = "failed")
        update(failed)
        event(failed.id, groupId, "undeliverable", E_UNDELIVERABLE_BODY, now)
        return failed
    }

    override fun deliveryCount(taskId: String, groupId: String): Int =
        events[taskId]?.count { it.first == "deliver" } ?: 0

    override fun eventKinds(taskId: String, groupId: String): List<String> =
        eventKinds(taskId)

    /** The event kinds for a task, in insertion order. Test observability only. */
    fun eventKinds(taskId: String): List<String> =
        events[taskId]?.map { it.first } ?: emptyList()

    private fun key(groupId: String, messageId: String) = "$groupId/$messageId"

    private companion object {
        /** The states expiry or a failed delivery may close; terminal states are left as they are. */
        val EXPIRABLE_STATES = setOf("queued", "delivered", "acked", "progress", "needs_approval")
    }
}
