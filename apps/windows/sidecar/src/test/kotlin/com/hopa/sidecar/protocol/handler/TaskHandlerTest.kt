package com.hopa.sidecar.protocol.handler

import com.hopa.backend.devices.HouseholdDevice
import com.hopa.backend.link.TaskDraft
import com.hopa.sidecar.backend.DeviceLister
import com.hopa.sidecar.backend.TaskSendException
import com.hopa.sidecar.backend.TaskSender
import com.hopa.sidecar.protocol.Protocol.text
import com.hopa.sidecar.protocol.Protocol.type
import com.hopa.sidecar.protocol.Stdio
import com.hopa.sidecar.store.TaskStore
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `task.send` and `devices.list`: the window names a peer and a goal, the
 * sidecar seals the goal with the household key and sends it. The goal travels
 * only inside the sealed body and never in a reply or a log line.
 */
class TaskHandlerTest {
    @Test
    fun `task send replies with the server task id and keeps the goal sealed`() = runBlocking {
        Harness().use { harness ->
            harness.handler.handle(
                "task.send",
                buildJsonObject {
                    put("id", "r-1")
                    put("toDeviceId", "phone-1")
                    put("goal", "open the settings app")
                },
            )

            awaitUntil { harness.messages.any { it.type() == "task.send" } }
            val reply = harness.messages.first { it.type() == "task.send" }
            assertEquals("r-1", reply.text("id"))
            assertEquals("true", reply.text("ok"))
            assertEquals("srv-1", reply.text("taskId"))
            assertEquals(listOf("phone-1" to "open the settings app"), harness.sent)
            assertTrue(!harness.logText.contains("open the settings app"))
        }
    }

    @Test
    fun `task send refuses a blank target or goal without sending`() = runBlocking {
        Harness().use { harness ->
            harness.handler.handle(
                "task.send",
                buildJsonObject {
                    put("id", "r-2")
                    put("toDeviceId", " ")
                    put("goal", "open settings")
                },
            )

            val reply = harness.messages.single { it.type() == "task.send" }
            assertEquals("r-2", reply.text("id"))
            assertEquals("false", reply.text("ok"))
            assertEquals("E_SCHEMA", reply.text("code"))
            assertTrue(harness.sent.isEmpty())
        }
    }

    @Test
    fun `task send refuses an over-long goal before it reaches the wire`() = runBlocking {
        Harness().use { harness ->
            harness.handler.handle(
                "task.send",
                buildJsonObject {
                    put("id", "r-3")
                    put("toDeviceId", "phone-1")
                    put("goal", "a".repeat(TaskDraft.MAX_GOAL_CHARS + 1))
                },
            )

            val reply = harness.messages.single { it.type() == "task.send" }
            assertEquals("false", reply.text("ok"))
            assertEquals("E_SCHEMA", reply.text("code"))
            assertTrue(harness.sent.isEmpty())
        }
    }

    @Test
    fun `a refused send is the server's code and no goal`() = runBlocking {
        Harness(sendFailure = TaskSender { _, _, _ -> throw TaskSendException("E_TENANT", "not your task") })
            .use { harness ->
                harness.handler.handle(
                    "task.send",
                    buildJsonObject {
                        put("id", "r-4")
                        put("toDeviceId", "phone-1")
                        put("goal", "open the settings app")
                    },
                )

                awaitUntil { harness.messages.any { it.type() == "task.send" } }
                val reply = harness.messages.first { it.type() == "task.send" }
                assertEquals("false", reply.text("ok"))
                assertEquals("E_TENANT", reply.text("code"))
                assertTrue(!reply.text("code").contains("open the settings app"))
                assertTrue(!harness.logText.contains("open the settings app"))
            }
    }

    @Test
    fun `a send with no acceptance ack is E_TIMEOUT`() = runBlocking {
        Harness(sendFailure = TaskSender { _, _, _ -> throw TaskSendException("E_TIMEOUT", "no acceptance") })
            .use { harness ->
                harness.handler.handle(
                    "task.send",
                    buildJsonObject {
                        put("id", "r-5")
                        put("toDeviceId", "phone-1")
                        put("goal", "open settings")
                    },
                )

                awaitUntil { harness.messages.any { it.type() == "task.send" } }
                val reply = harness.messages.first { it.type() == "task.send" }
                assertEquals("false", reply.text("ok"))
                assertEquals("E_TIMEOUT", reply.text("code"))
            }
    }

    @Test
    fun `devices list replies with the household's devices`() = runBlocking {
        Harness(
            devices = DeviceLister {
                listOf(
                    HouseholdDevice("phone-1", "m-1", "android", "Pixel", null, null, current = false),
                    HouseholdDevice("pc-1", "m-1", "windows", "Studio", null, null, current = true),
                )
            },
        ).use { harness ->
            harness.handler.handle("devices.list", buildJsonObject { put("id", "d-1") })

            awaitUntil { harness.messages.any { it.type() == "devices.list" } }
            val reply = harness.messages.first { it.type() == "devices.list" }
            assertEquals("d-1", reply.text("id"))
            assertEquals("true", reply.text("ok"))
            val items = reply["items"]!!.jsonArray
            assertEquals(2, items.size)
            assertEquals("phone-1", items[0].jsonObject["id"]!!.jsonPrimitive.content)
            assertEquals("Pixel", items[0].jsonObject["name"]!!.jsonPrimitive.content)
            assertEquals("true", items[1].jsonObject["current"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun `a failed devices list is its stable code`() = runBlocking {
        Harness(devices = DeviceLister { throw com.hopa.backend.devices.DeviceListException("E_AUTH", 401) })
            .use { harness ->
                harness.handler.handle("devices.list", buildJsonObject { put("id", "d-2") })

                awaitUntil { harness.messages.any { it.type() == "devices.error" } }
                val reply = harness.messages.first { it.type() == "devices.error" }
                assertEquals("d-2", reply.text("id"))
                assertEquals("false", reply.text("ok"))
                assertEquals("E_AUTH", reply.text("code"))
            }
    }

    private class Harness(
        sendFailure: TaskSender? = null,
        private val devices: DeviceLister = DeviceLister { emptyList() },
    ) : AutoCloseable {
        val sent = mutableListOf<Pair<String, String>>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val outBuffer = ByteArrayOutputStream()
        private val errBuffer = ByteArrayOutputStream()
        private val outStream = PrintStream(outBuffer, true, StandardCharsets.UTF_8)
        private val errStream = PrintStream(errBuffer, true, StandardCharsets.UTF_8)
        private val originalOut = System.out
        private val originalErr = System.err

        private val sender: TaskSender = sendFailure ?: TaskSender { to, goal, _ ->
            sent += to to goal
            "srv-1"
        }

        val handler = TaskHandler(
            io = Stdio(),
            tasks = TaskStore(),
            sender = sender,
            devices = devices,
            scope = scope,
        )

        init {
            System.setOut(outStream)
            System.setErr(errStream)
        }

        val messages: List<JsonObject>
            get() = synchronized(outStream) {
                outBuffer.toString(StandardCharsets.UTF_8)
                    .lineSequence()
                    .filter { it.isNotBlank() }
                    .map { Json.parseToJsonElement(it) as JsonObject }
                    .toList()
            }

        val logText: String get() = synchronized(errStream) { errBuffer.toString(StandardCharsets.UTF_8) }

        override fun close() {
            scope.cancel()
            System.setOut(originalOut)
            System.setErr(originalErr)
        }
    }

    private suspend fun awaitUntil(condition: () -> Boolean) {
        repeat(300) {
            if (condition()) return
            delay(10)
        }
        throw AssertionError("condition not met within 3 s")
    }
}
