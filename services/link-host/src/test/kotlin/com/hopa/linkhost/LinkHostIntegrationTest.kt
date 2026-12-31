package com.hopa.linkhost

import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.crypto.KeyWrapClient
import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.link.BackendClient
import com.hopa.backend.pairing.BackendCredentials
import com.hopa.linkhost.support.GatewayProxy
import com.hopa.linkhost.support.HostRunner
import com.hopa.linkhost.support.PhoneAccount
import com.hopa.linkhost.support.RealBackend
import com.hopa.linkhost.support.TestPhone
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import java.util.UUID

class LinkHostIntegrationTest {
    private fun string(line: JsonObject, key: String): String? =
        (line[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun bool(line: JsonObject, key: String): Boolean =
        (line[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull() ?: false

    private fun mode(path: Path): String = PosixFilePermissions.toString(Files.getPosixFilePermissions(path))

    private fun tempDir(prefix: String): Path = Files.createTempDirectory(prefix)

    private class Waiting(
        val backend: RealBackend,
        val subject: String,
        val dataDir: Path,
        val assertionFile: Path,
        val host: HostRunner,
        val phone: PhoneAccount,
        val linkDeviceId: String,
    )

    private suspend fun startWaiting(
        backend: RealBackend,
        subject: String,
        dataDir: Path = tempDir("hopa-link-data"),
        assertionFile: Path = tempDir("hopa-link-assert").resolve("assertion.txt"),
        overrides: HostOverrides = HostOverrides(),
    ): Waiting {
        Files.writeString(assertionFile, backend.signer.liveAssertion(subject))
        val host = HostRunner(
            dataDir = dataDir,
            backendUrl = backend.baseUrl,
            assertionFile = assertionFile,
            timing = HostRunner.FAST,
            overrides = overrides,
        )
        val hello = host.awaitLine { string(it, "type") == "hello" }
        assertFalse(bool(hello, "signedIn"))
        assertFalse(bool(hello, "keyHeld"))
        host.awaitStderr("E_FIRST_DEVICE")
        assertEquals("rw-------", mode(dataDir.resolve("device.key")))
        assertFalse(Files.exists(dataDir.resolve("personal.key")))
        val phone = backend.createPhone(subject)
        host.writeAssertionFile(assertionFile, backend.signer.liveAssertion(subject))
        host.awaitEvent("session") { bool(it, "signedIn") && !bool(it, "keyHeld") }
        val status = host.request("status", id = "status-${UUID.randomUUID()}")
        assertEquals("status", string(status, "type"))
        assertTrue(bool(status, "signedIn"))
        assertFalse(bool(status, "keyHeld"))
        assertNotNull(string(status, "deviceId"))
        assertNotNull(string(status, "accountHash"))
        return Waiting(
            backend = backend,
            subject = subject,
            dataDir = dataDir,
            assertionFile = assertionFile,
            host = host,
            phone = phone,
            linkDeviceId = string(status, "deviceId")!!,
        )
    }

    private suspend fun wrapKey(waiting: Waiting) {
        val linkPublicKey = waiting.backend.devicePublicKey(waiting.linkDeviceId)
        val wrapped = KeyWrap.wrapForDevice(waiting.phone.contentKey, linkPublicKey, waiting.phone.privateKey)
        KeyWrapClient(waiting.backend.baseUrl).store(waiting.phone.accessToken, waiting.linkDeviceId, wrapped)
        waiting.host.awaitLine { string(it, "type") == "key.ready" }
        waiting.host.awaitEvent("session") { bool(it, "keyHeld") }
        val keyPath = waiting.dataDir.resolve("personal.key")
        assertTrue(Files.exists(keyPath))
        assertEquals("rw-------", mode(keyPath))
        assertTrue(Files.readAllBytes(keyPath).contentEquals(waiting.phone.contentKey))
    }

    private suspend fun connectPhone(waiting: Waiting): TestPhone {
        val phone = TestPhone(waiting.phone.deviceId, waiting.phone.accessToken)
        phone.connect(waiting.backend.wsGatewayUrl)
        phone.hello(waiting.phone.name)
        return phone
    }

    private fun phoneDevices(waiting: Waiting): List<JsonObject> {
        val response = waiting.host.request("devices.list", id = "devices-${UUID.randomUUID()}")
        assertEquals("devices", string(response, "type"))
        return (response["devices"] as JsonArray).map { it.jsonObject }
    }

    @Test
    fun `sign-in is refused first then accepted after the phone exists and every state change emits session`() =
        runBlocking {
            val backend = RealBackend()
            val subject = "principal-" + UUID.randomUUID()
            try {
                val waiting = startWaiting(backend, subject)
                wrapKey(waiting)
                val sessions = waiting.host.lines()
                    .filter { string(it, "type") == "session" }
                    .map { bool(it, "signedIn") to bool(it, "keyHeld") }
                assertEquals(listOf(true to false, true to true), sessions)
                val keyReadyAt = waiting.host.lines().indexOfFirst { string(it, "type") == "key.ready" }
                val keySessionAt = waiting.host.lines().indexOfFirst {
                    string(it, "type") == "session" && bool(it, "keyHeld")
                }
                assertTrue(keyReadyAt >= 0 && keySessionAt > keyReadyAt)

                val status = waiting.host.request("status", id = "final-status")
                assertTrue(bool(status, "signedIn"))
                assertTrue(bool(status, "keyHeld"))
                assertEquals(waiting.linkDeviceId, string(status, "deviceId"))
                assertEquals(64, string(status, "accountHash")!!.length)

                val sessionFile = waiting.dataDir.resolve("session.json")
                assertEquals("rw-------", mode(sessionFile))
                val stored = Json.parseToJsonElement(Files.readString(sessionFile)).jsonObject
                assertEquals(waiting.phone.accountId, string(stored, "accountId"))
                assertEquals(waiting.phone.groupId, string(stored, "groupId"))
                assertEquals(waiting.linkDeviceId, string(stored, "deviceId"))
                assertNotNull(string(stored, "refreshToken"))

                val byebye = waiting.host.request("shutdown", id = "bye")
                assertEquals("bye", string(byebye, "type"))
                assertEquals(0, waiting.host.awaitExit())

                val stderr = waiting.host.stderr()
                assertFalse(stderr.contains(waiting.phone.accessToken))
                assertFalse(stderr.contains(waiting.phone.refreshToken))
                assertFalse(stderr.contains(string(stored, "refreshToken")!!))
                assertFalse(stderr.contains(Base64.getEncoder().encodeToString(waiting.phone.contentKey)))
                assertFalse(
                    stderr.contains(Base64.getUrlEncoder().withoutPadding().encodeToString(waiting.phone.contentKey)),
                )
                assertFalse(stderr.contains("E_AUTH"))
            } finally {
                backend.close()
            }
        }

    @Test
    fun `key wait answers E_KEY_WAITING and devices list shows the group and key state`() = runBlocking {
        val backend = RealBackend()
        val subject = "principal-" + UUID.randomUUID()
        val waiting = startWaiting(backend, subject)
        try {
            val waitingSend = waiting.host.request("task.send", id = "send-wait") {
                put("operationId", UUID.randomUUID().toString())
                put("toDeviceId", waiting.phone.deviceId)
                put("goal", "open settings")
            }
            assertEquals("E_KEY_WAITING", string(waitingSend, "code"))
            assertFalse(Files.exists(waiting.dataDir.resolve("personal.key")))

            val before = phoneDevices(waiting)
            val phoneBefore = before.single { string(it, "deviceId") == waiting.phone.deviceId }
            assertTrue(bool(phoneBefore, "hasKey"))
            assertEquals(waiting.phone.name, string(phoneBefore, "name"))
            assertEquals("android", string(phoneBefore, "platform"))
            val linkBefore = before.single { string(it, "deviceId") == waiting.linkDeviceId }
            assertFalse(bool(linkBefore, "hasKey"))
            assertEquals("digitalmate-server", string(linkBefore, "platform"))
            assertEquals(
                setOf("deviceId", "name", "platform", "reachable", "hasKey"),
                phoneBefore.keys,
            )

            wrapKey(waiting)
            val after = phoneDevices(waiting)
            val linkAfter = after.single { string(it, "deviceId") == waiting.linkDeviceId }
            assertTrue(bool(linkAfter, "hasKey"))
        } finally {
            waiting.host.close()
            backend.close()
        }
    }

    @Test
    fun `a sent task travels sealed, reports received running done and its truncated result`() = runBlocking {
        val backend = RealBackend()
        val subject = "principal-" + UUID.randomUUID()
        val waiting = startWaiting(backend, subject)
        val phone = connectPhone(waiting)
        try {
            wrapKey(waiting)
            waiting.host.awaitEvent("link.state") { bool(it, "connected") }

            var phoneEntry: JsonObject? = null
            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline) {
                phoneEntry = phoneDevices(waiting).firstOrNull { string(it, "deviceId") == waiting.phone.deviceId }
                if (phoneEntry != null && bool(phoneEntry, "reachable")) break
                delay(50)
            }
            assertNotNull(phoneEntry)
            assertTrue(bool(phoneEntry!!, "reachable"), "phone should be reachable on the gateway roster")
            assertTrue(bool(phoneEntry, "hasKey"))

            val operationId = UUID.randomUUID().toString()
            val goal = "Open Settings and show Wi-Fi"
            val sent = waiting.host.request("task.send", id = "send-1") {
                put("operationId", operationId)
                put("toDeviceId", waiting.phone.deviceId)
                put("goal", goal)
            }
            assertEquals("task.sent", string(sent, "type"))
            assertEquals(false, bool(sent, "replayed"))
            val taskId = string(sent, "taskId")!!
            assertNotNull(TaskService.canonicalUuid(taskId))

            val delivered = phone.expect("task.create")
            assertEquals(operationId, delivered.id)
            assertEquals(waiting.linkDeviceId, delivered.from)
            assertEquals(waiting.phone.deviceId, delivered.to)
            assertEquals(taskId, delivered.task)
            assertTrue(delivered.body.containsKey("sealed"))
            assertFalse(delivered.body.containsKey("goal"))
            val sealedGoal = delivered.body["sealed"]!!.jsonPrimitive.content
            val openedGoal = Json.parseToJsonElement(
                String(
                    PayloadCipher.open(waiting.phone.contentKey, Base64.getUrlDecoder().decode(sealedGoal)),
                    Charsets.UTF_8,
                ),
            ).jsonObject
            assertEquals(goal, string(openedGoal, "goal"))
            val storedBody = backend.taskBodyText(operationId)
            assertTrue(storedBody.contains("sealed"))
            assertFalse(storedBody.contains(goal), "backend stores ciphertext only")

            phone.send(phone.reply(delivered, "task.ack", buildJsonObject { put("state", "delivered") }))
            waiting.host.awaitLine {
                string(it, "type") == "task.updated" &&
                    string(it["task"]!!.jsonObject, "taskId") == taskId &&
                    string(it["task"]!!.jsonObject, "state") == "received"
            }
            phone.send(
                phone.reply(
                    delivered,
                    "task.progress",
                    buildJsonObject {
                        put("step", 1)
                        put("note", "Reading the screen")
                    },
                ),
            )
            waiting.host.awaitLine {
                string(it, "type") == "task.updated" &&
                    string(it["task"]!!.jsonObject, "taskId") == taskId &&
                    string(it["task"]!!.jsonObject, "state") == "running"
            }
            val longSummary = "Done: " + "x".repeat(2_500)
            val sealedResult = Base64.getUrlEncoder().withoutPadding().encodeToString(
                PayloadCipher.seal(
                    waiting.phone.contentKey,
                    buildJsonObject { put("text", longSummary) }.toString().toByteArray(Charsets.UTF_8),
                ),
            )
            phone.send(phone.reply(delivered, "task.result", buildJsonObject { put("sealed", sealedResult) }))
            val doneEvent = waiting.host.awaitLine {
                string(it, "type") == "task.updated" &&
                    string(it["task"]!!.jsonObject, "taskId") == taskId &&
                    string(it["task"]!!.jsonObject, "state") == "done"
            }
            val doneTask = doneEvent["task"]!!.jsonObject
            assertEquals(2_000, string(doneTask, "summary")!!.length)
            assertTrue(string(doneTask, "summary")!!.startsWith("Done: "))
            assertEquals(operationId, string(doneTask, "operationId"))
            assertEquals(waiting.phone.deviceId, string(doneTask, "toDeviceId"))
            assertNotNull(string(doneTask, "updatedAt"))

            val byTask = waiting.host.request("task.get", id = "get-task") { put("taskId", taskId) }
            assertEquals("task", string(byTask, "type"))
            val foundTask = byTask["task"]!!.jsonObject
            assertEquals(taskId, string(foundTask, "taskId"))
            assertEquals("done", string(foundTask, "state"))
            assertEquals(2_000, string(foundTask, "summary")!!.length)
            val byOperation = waiting.host.request("task.get", id = "get-op") { put("operationId", operationId) }
            assertEquals(taskId, string(byOperation["task"]!!.jsonObject, "taskId"))
            assertEquals("done", backend.taskState(taskId))

            val missing = waiting.host.request(
                "task.get",
                id = "get-missing",
            ) { put("taskId", UUID.randomUUID().toString()) }
            assertEquals("E_NOT_FOUND", string(missing, "code"))
            val missingByOp = waiting.host.request("task.get", id = "get-missing-op") {
                put("operationId", UUID.randomUUID().toString())
            }
            assertEquals("E_NOT_FOUND", string(missingByOp, "code"))

            val unknownTarget = waiting.host.request("task.send", id = "send-unknown") {
                put("operationId", UUID.randomUUID().toString())
                put("toDeviceId", UUID.randomUUID().toString())
                put("goal", "nobody")
            }
            assertEquals("E_DEVICE", string(unknownTarget, "code"))
            phone.expectNothing("task.create")

            val tasksFile = waiting.dataDir.resolve("tasks.json")
            assertTrue(Files.exists(tasksFile))
            assertEquals("rw-------", mode(tasksFile))
            val storedTasks = Json.parseToJsonElement(Files.readString(tasksFile)).jsonArray.map { it.jsonObject }
            assertTrue(storedTasks.any { string(it, "taskId") == taskId && string(it, "state") == "done" })

            assertEquals(0, waiting.host.request("shutdown", id = "bye").let { waiting.host.awaitExit() })
        } finally {
            phone.close()
            waiting.host.close()
            backend.close()
        }
    }

    @Test
    fun `a repeated operation id answers replayed true and leaves one task row`() = runBlocking {
        val backend = RealBackend()
        val subject = "principal-" + UUID.randomUUID()
        val waiting = startWaiting(backend, subject)
        val phone = connectPhone(waiting)
        try {
            wrapKey(waiting)
            waiting.host.awaitEvent("link.state") { bool(it, "connected") }
            val operationId = UUID.randomUUID().toString()
            val fields = buildJsonObject {
                put("operationId", operationId)
                put("toDeviceId", waiting.phone.deviceId)
                put("goal", "open settings")
            }
            val first = waiting.host.request("task.send", id = "send-first") { fields.forEach { (k, v) -> put(k, v) } }
            val second = waiting.host.request(
                "task.send",
                id = "send-second",
            ) { fields.forEach { (k, v) -> put(k, v) } }
            assertEquals("task.sent", string(first, "type"))
            assertEquals("task.sent", string(second, "type"))
            assertEquals(false, bool(first, "replayed"))
            assertEquals(true, bool(second, "replayed"))
            val taskId = string(first, "taskId")!!
            assertEquals(taskId, string(second, "taskId"))
            assertEquals(1, backend.taskCountForOperation(operationId))
            phone.expect("task.create")
            phone.expectNothing("task.create")
            val got = waiting.host.request("task.get", id = "get-op") { put("operationId", operationId) }
            assertEquals(taskId, string(got["task"]!!.jsonObject, "taskId"))
            assertEquals(1, backend.taskCountForOperation(operationId))
        } finally {
            phone.close()
            waiting.host.close()
            backend.close()
        }
    }

    @Test
    fun `a broken connection after write is E_UNKNOWN and task get settles it from the backend`() = runBlocking {
        val backend = RealBackend()
        val proxy = GatewayProxy(backend.wsGatewayUrl)
        val subject = "principal-" + UUID.randomUUID()
        val linkFactory: (
            () -> BackendCredentials?,
            suspend () -> BackendCredentials?,
        ) -> com.hopa.backend.link.BackendLink =
            { credentials, refresh ->
                BackendClient(
                    credentials = { credentials()?.copy(gatewayUrl = proxy.wsUrl) },
                    pushToken = { null },
                    refresh = { refresh()?.copy(gatewayUrl = proxy.wsUrl) },
                    deviceName = "DigitalMate server",
                    appVersion = LinkHost.APP_VERSION,
                )
            }
        val waiting = startWaiting(
            backend,
            subject,
            overrides = HostOverrides(linkFactory = linkFactory),
        )
        try {
            wrapKey(waiting)
            waiting.host.awaitEvent("link.state") { bool(it, "connected") }
            val operationId = UUID.randomUUID().toString()
            val mark = waiting.host.mark()
            val sent = waiting.host.request("task.send", id = "send-unknown-outcome") {
                put("operationId", operationId)
                put("toDeviceId", waiting.phone.deviceId)
                put("goal", "settle me")
            }
            assertEquals("error", string(sent, "type"))
            assertEquals("E_UNKNOWN", string(sent, "code"))
            assertEquals(1, backend.taskCountForOperation(operationId))
            val backendTaskId = backend.taskIdForOperation(operationId)

            waiting.host.awaitLineAfter(mark) { string(it, "type") == "link.state" && !bool(it, "connected") }
            waiting.host.awaitLineAfter(mark) { string(it, "type") == "link.state" && bool(it, "connected") }

            val settled = waiting.host.request("task.get", id = "settle") { put("operationId", operationId) }
            assertEquals("task", string(settled, "type"), "settled response: $settled")
            val task = settled["task"]!!.jsonObject
            assertEquals(backendTaskId, string(task, "taskId"))
            assertEquals(operationId, string(task, "operationId"))
            assertEquals(waiting.phone.deviceId, string(task, "toDeviceId"))
            assertEquals("sent", string(task, "state"))
            assertEquals(1, backend.taskCountForOperation(operationId))
            assertEquals(backendTaskId, backend.taskIdForOperation(operationId))
        } finally {
            waiting.host.close()
            proxy.close()
            backend.close()
        }
    }

    @Test
    fun `a refused refresh ends the session and emits session signedIn false`() = runBlocking {
        val backend = RealBackend()
        val subject = "principal-" + UUID.randomUUID()
        val waiting = startWaiting(backend, subject)
        try {
            wrapKey(waiting)
            waiting.host.awaitEvent("link.state") { bool(it, "connected") }
            val http = java.net.http.HttpClient.newHttpClient()
            val request = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI("${backend.baseUrl}/v1/devices/${waiting.linkDeviceId}"))
                .header("Authorization", "Bearer ${waiting.phone.accessToken}")
                .DELETE()
                .build()
            val response = http.send(request, java.net.http.HttpResponse.BodyHandlers.discarding())
            assertEquals(204, response.statusCode())

            val ended = waiting.host.awaitLine(15_000) {
                string(it, "type") == "session" && !bool(it, "signedIn") && bool(it, "keyHeld")
            }
            assertFalse(bool(ended, "signedIn"))
            assertTrue(bool(ended, "keyHeld"))
            waiting.host.awaitStderr("token refresh refused: E_AUTH", timeoutMs = 10_000)
            assertFalse(Files.exists(waiting.dataDir.resolve("session.json")))
            val status = waiting.host.request("status", id = "after-revoke")
            assertFalse(bool(status, "signedIn"))
            assertEquals("bye", string(waiting.host.request("shutdown", id = "bye-revoke"), "type"))
            assertEquals(0, waiting.host.awaitExit())
        } finally {
            waiting.host.close()
            backend.close()
        }
    }

    @Test
    fun `session and key survive a restart and the task store keeps the result`() = runBlocking {
        val backend = RealBackend()
        val subject = "principal-" + UUID.randomUUID()
        val dataDir = tempDir("hopa-link-restart")
        val waiting = startWaiting(backend, subject, dataDir = dataDir)
        val phone = connectPhone(waiting)
        try {
            wrapKey(waiting)
            waiting.host.awaitEvent("link.state") { bool(it, "connected") }
            val operationId = UUID.randomUUID().toString()
            val sent = waiting.host.request("task.send", id = "send-before-restart") {
                put("operationId", operationId)
                put("toDeviceId", waiting.phone.deviceId)
                put("goal", "remember me")
            }
            val taskId = string(sent, "taskId")!!
            val delivered = phone.expect("task.create")
            val sealedResult = Base64.getUrlEncoder().withoutPadding().encodeToString(
                PayloadCipher.seal(
                    waiting.phone.contentKey,
                    buildJsonObject { put("text", "kept result") }.toString().toByteArray(Charsets.UTF_8),
                ),
            )
            phone.send(phone.reply(delivered, "task.result", buildJsonObject { put("sealed", sealedResult) }))
            waiting.host.awaitLine {
                string(it, "type") == "task.updated" &&
                    string(it["task"]!!.jsonObject, "taskId") == taskId &&
                    string(it["task"]!!.jsonObject, "state") == "done"
            }
            val deviceKeyBefore = Files.readAllBytes(dataDir.resolve("device.key"))
            val personalKeyBefore = Files.readAllBytes(dataDir.resolve("personal.key"))
            val sessionBefore = Json.parseToJsonElement(Files.readString(dataDir.resolve("session.json"))).jsonObject
            val devicesBefore = backend.deviceCount(waiting.phone.groupId)
            assertEquals(0, waiting.host.request("shutdown", id = "stop-first").let { waiting.host.awaitExit() })

            val restarted = HostRunner(
                dataDir = dataDir,
                backendUrl = backend.baseUrl,
                assertionFile = waiting.assertionFile,
                timing = HostRunner.FAST,
            )
            try {
                val hello = restarted.awaitLine { string(it, "type") == "hello" }
                assertTrue(bool(hello, "signedIn"))
                assertTrue(bool(hello, "keyHeld"))
                restarted.awaitEvent("link.state") { bool(it, "connected") }
                val status = restarted.request("status", id = "restarted-status")
                assertTrue(bool(status, "signedIn"))
                assertTrue(bool(status, "keyHeld"))
                assertTrue(bool(status, "connected"))
                assertEquals(waiting.linkDeviceId, string(status, "deviceId"))
                assertTrue(
                    restarted.lines().none {
                        string(it, "type") == "session" && !bool(it, "signedIn")
                    },
                )

                val sessionAfter = Json.parseToJsonElement(Files.readString(dataDir.resolve("session.json"))).jsonObject
                assertNotEquals(string(sessionBefore, "refreshToken"), string(sessionAfter, "refreshToken"))
                assertEquals(waiting.linkDeviceId, string(sessionAfter, "deviceId"))
                assertEquals(devicesBefore, backend.deviceCount(waiting.phone.groupId))
                assertTrue(Files.readAllBytes(dataDir.resolve("device.key")).contentEquals(deviceKeyBefore))
                assertTrue(Files.readAllBytes(dataDir.resolve("personal.key")).contentEquals(personalKeyBefore))
                assertEquals("rw-------", mode(dataDir.resolve("device.key")))
                assertEquals("rw-------", mode(dataDir.resolve("session.json")))
                assertEquals("rw-------", mode(dataDir.resolve("personal.key")))

                val got = restarted.request("task.get", id = "get-after-restart") { put("taskId", taskId) }
                assertEquals("task", string(got, "type"))
                val task = got["task"]!!.jsonObject
                assertEquals("done", string(task, "state"))
                assertEquals("kept result", string(task, "summary"))
                assertEquals(0, restarted.request("shutdown", id = "stop-second").let { restarted.awaitExit() })
            } finally {
                restarted.close()
            }
        } finally {
            phone.close()
            waiting.host.close()
            backend.close()
        }
    }
}
