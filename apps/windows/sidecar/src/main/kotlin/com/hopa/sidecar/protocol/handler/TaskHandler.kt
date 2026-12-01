package com.hopa.sidecar.protocol.handler

import com.hopa.backend.devices.DeviceListException
import com.hopa.backend.link.TaskDraft
import com.hopa.contracts.wire.Approver
import com.hopa.sidecar.backend.DeviceLister
import com.hopa.sidecar.backend.TaskSendException
import com.hopa.sidecar.backend.TaskSender
import com.hopa.sidecar.protocol.Protocol
import com.hopa.sidecar.protocol.Protocol.text
import com.hopa.sidecar.store.TaskStore
import com.hopa.sidecar.protocol.Stdio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * Task shapes from `protocol.md`, as seen by the window: create, read, list,
 * hand off, apply a gateway event, and the two composer calls — `task.send` and
 * `devices.list`. The phone transport lives elsewhere.
 *
 * A send runs on [scope] because closing the socket waits on the link; the
 * goal travels only inside the sealed body and is never echoed in a reply or a
 * log line.
 */
internal class TaskHandler(
    private val io: Stdio,
    private val tasks: TaskStore,
    private val sender: TaskSender,
    private val devices: DeviceLister,
    private val scope: CoroutineScope,
) : MessageHandler {
    override fun handle(type: String, message: JsonObject): Boolean {
        when (type) {
            "task.start" -> {
                val from = message.text("device").ifBlank { "pc" }
                val result = runCatching {
                    tasks.create(
                        id = message.text("taskId"),
                        goal = message.text("goal"),
                        from = from,
                    )
                }
                val task = result.getOrNull()
                if (task == null) {
                    io.send(
                        Protocol.taskError(
                            message.text("id"),
                            "task.start",
                            "E_SCHEMA",
                            result.exceptionOrNull()?.message ?: "bad task",
                        ),
                    )
                } else {
                    io.send(Protocol.task(message.text("id"), task))
                }
            }

            "task.get" -> {
                val task = tasks.get(message.text("taskId"))
                if (task == null) {
                    io.send(Protocol.taskError(message.text("id"), "task.get", "E_SCHEMA", "unknown task"))
                } else {
                    io.send(Protocol.task(message.text("id"), task, "task.get"))
                }
            }

            "task.list" -> io.send(Protocol.taskList(message.text("id"), tasks.list()))

            "task.handoff" -> {
                val target = message.text("target")
                val result = runCatching { tasks.handoff(message.text("taskId"), target) }
                val task = result.getOrNull()
                if (task == null) {
                    io.send(
                        Protocol.taskError(
                            message.text("id"),
                            "task.handoff",
                            "E_SCHEMA",
                            result.exceptionOrNull()?.message ?: "unknown task",
                        ),
                    )
                } else {
                    io.send(Protocol.task(message.text("id"), task, "task.handoff"))
                }
            }

            // The host forwards gateway task events; `from` is the server-set
            // device id, mapped to pc/phone. A `platform` on a result becomes
            // the approver label on the record (ADR-0024).
            "task.event" -> {
                val result = runCatching {
                    val platform = message.text("platform")
                    tasks.apply(
                        taskId = message.text("taskId"),
                        type = message.text("event"),
                        from = message.text("from").ifBlank { "pc" },
                        at = message.text("at").toLongOrNull() ?: System.currentTimeMillis(),
                        approver = platform.takeIf { it.isNotBlank() }?.let { Approver.fromPlatform(it) },
                        error = message.text("error").ifBlank { null },
                    )
                }
                val task = result.getOrNull()
                if (task == null) {
                    io.send(
                        Protocol.taskError(
                            message.text("id"),
                            "task.event",
                            "E_SCHEMA",
                            result.exceptionOrNull()?.message ?: "unknown task",
                        ),
                    )
                } else {
                    io.send(Protocol.task(message.text("id"), task, "task.event"))
                }
            }

            "task.send" -> handleSend(message)

            "devices.list" -> handleDevices(message)

            else -> return false
        }
        return true
    }

    /** Seals and sends one goal, or one goal plus a file; the reply names the server's task id. */
    private fun handleSend(message: JsonObject): Boolean {
        val id = message.text("id")
        val toDeviceId = message.text("toDeviceId").trim()
        val goal = message.text("goal").trim()
        val filePath = message.text("filePath").trim().ifBlank { null }
        if (toDeviceId.isBlank() || goal.isBlank() || goal.length > TaskDraft.MAX_GOAL_CHARS) {
            io.send(Protocol.taskSendFailed(id, "E_SCHEMA"))
            return true
        }
        scope.launch {
            try {
                io.send(Protocol.taskSent(id, sender.send(toDeviceId, goal, filePath)))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: TaskSendException) {
                io.send(Protocol.taskSendFailed(id, failed.code))
            } catch (failed: Exception) {
                io.send(Protocol.taskSendFailed(id, "E_DEVICE"))
            }
        }
        return true
    }

    /** The household's devices, or the stable code that kept them away. */
    private fun handleDevices(message: JsonObject): Boolean {
        val id = message.text("id")
        scope.launch {
            try {
                io.send(Protocol.devicesList(id, devices.list()))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: DeviceListException) {
                io.send(Protocol.devicesError(id, failed.code))
            } catch (failed: TaskSendException) {
                io.send(Protocol.devicesError(id, failed.code))
            } catch (failed: Exception) {
                io.send(Protocol.devicesError(id, "E_SYNC"))
            }
        }
        return true
    }
}
