package com.hopa.linkhost

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.linkhost.support.HostRunner
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class ProtocolUnitTest {
    private fun closedPort(): Int = ServerSocket(0).use { it.localPort }

    private fun stringLine(line: JsonObject, key: String): String? =
        (line[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun boolLine(line: JsonObject, key: String): Boolean? =
        (line[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()

    private fun assertionFile(dir: Path, content: String = "not-an-assertion-secret"): Path {
        val path = dir.resolve("assertion.txt")
        Files.writeString(path, content)
        return path
    }

    @Test
    fun `hello comes before sign-in and the NDJSON protocol validates and echoes ids`() {
        val dir = Files.createTempDirectory("hopa-link-protocol")
        val assertion = assertionFile(dir)
        val host = HostRunner(dir.resolve("data"), "http://127.0.0.1:${closedPort()}", assertionFile = assertion)
        try {
            val hello = host.awaitLine { stringLine(it, "type") == "hello" }
            assertEquals(1, (hello["protocol"] as JsonPrimitive).content.toInt())
            assertFalse(boolLine(hello, "signedIn")!!)
            assertFalse(boolLine(hello, "keyHeld")!!)
            assertEquals("hello", stringLine(host.lines().first(), "type"))
            host.awaitStderr("E_UNAVAILABLE")

            val status = host.request("status", id = "status-1")
            assertEquals("status", stringLine(status, "type"))
            assertEquals("status-1", stringLine(status, "id"))
            assertFalse(boolLine(status, "signedIn")!!)
            assertFalse(boolLine(status, "keyHeld")!!)
            assertFalse(boolLine(status, "connected")!!)
            assertNull(stringLine(status, "deviceId"))
            assertNull(stringLine(status, "accountHash"))

            val devices = host.request("devices.list", id = "dev-1")
            assertEquals("error", stringLine(devices, "type"))
            assertEquals("E_AUTH", stringLine(devices, "code"))

            host.sendRaw("{bad json")
            val badJson = host.awaitLine { stringLine(it, "type") == "error" && it["id"]?.toString() == "null" }
            assertEquals("E_SCHEMA", stringLine(badJson, "code"))

            val missingIdMark = host.mark()
            host.sendRaw("""{"type":"status"}""")
            val missingId = host.awaitLineAfter(missingIdMark) {
                stringLine(it, "type") == "error" && it["id"]?.toString() == "null"
            }
            assertEquals("E_SCHEMA", stringLine(missingId, "code"))

            val unknown = host.request("mystery", id = "u-1")
            assertEquals("E_SCHEMA", stringLine(unknown, "code"))
            assertEquals("u-1", stringLine(unknown, "id"))

            val schemaCases = listOf(
                buildJsonObject { put("operationId", UUID.randomUUID().toString()) },
                buildJsonObject {
                    put("operationId", "not-a-uuid")
                    put("toDeviceId", UUID.randomUUID().toString())
                    put("goal", "hello")
                },
                buildJsonObject {
                    put("operationId", UUID.randomUUID().toString())
                    put("toDeviceId", UUID.randomUUID().toString())
                    put("goal", "x".repeat(TaskDraftLimit.MAX_GOAL_CHARS + 1))
                },
                buildJsonObject {
                    put("operationId", UUID.randomUUID().toString())
                    put("toDeviceId", UUID.randomUUID().toString())
                    put("goal", "   ")
                },
            )
            schemaCases.forEachIndexed { index, fields ->
                val response = host.request(
                    "task.send",
                    id = "schema-$index",
                ) { fields.forEach { (k, v) -> put(k, v) } }
                assertEquals("E_SCHEMA", stringLine(response, "code"), "case $index")
            }

            val waiting = host.request("task.send", id = "wait-1") {
                put("operationId", UUID.randomUUID().toString())
                put("toDeviceId", UUID.randomUUID().toString())
                put("goal", "open settings")
            }
            assertEquals("E_KEY_WAITING", stringLine(waiting, "code"))

            val missingGet = host.request("task.get", id = "get-0")
            assertEquals("E_SCHEMA", stringLine(missingGet, "code"))
            val notFoundTask = host.request("task.get", id = "get-1") { put("taskId", "nope") }
            assertEquals("E_NOT_FOUND", stringLine(notFoundTask, "code"))
            val notFoundOp = host.request("task.get", id = "get-2") { put("operationId", UUID.randomUUID().toString()) }
            assertEquals("E_NOT_FOUND", stringLine(notFoundOp, "code"))

            val bye = host.request("shutdown", id = "bye-1")
            assertEquals("bye", stringLine(bye, "type"))
            assertEquals("bye-1", stringLine(bye, "id"))
            assertEquals(0, host.awaitExit())
            assertEquals("bye", stringLine(host.lines().last(), "type"))
            val stderr = host.stderr()
            assertFalse(stderr.contains("not-an-assertion-secret"))
            assertFalse(stderr.contains("not-an-assertion"))
        } finally {
            host.close()
        }
    }

    private object TaskDraftLimit {
        const val MAX_GOAL_CHARS = 2_000
    }

    @Test
    fun `a persisted session and key are reported in hello and task send is E_LINK_DOWN while offline`() {
        val dir = Files.createTempDirectory("hopa-link-persisted")
        val dataDir = DataDir.open(dir.resolve("data"))
        dataDir.loadOrCreateDeviceKey()
        val session = StoredSession(
            accountId = UUID.randomUUID().toString(),
            groupId = UUID.randomUUID().toString(),
            deviceId = UUID.randomUUID().toString(),
            refreshToken = "refresh-secret-token",
        )
        dataDir.saveSession(session)
        val personalKey = ByteArray(32) { (it + 7).toByte() }
        dataDir.savePersonalKey(personalKey)
        val assertion = assertionFile(dir)
        val host = HostRunner(
            dataDir.root,
            "http://127.0.0.1:${closedPort()}",
            assertionFile = assertion,
        )
        try {
            val hello = host.awaitLine { stringLine(it, "type") == "hello" }
            assertTrue(boolLine(hello, "signedIn")!!)
            assertTrue(boolLine(hello, "keyHeld")!!)
            host.awaitStderr("token refresh unavailable")

            val status = host.request("status", id = "s1")
            assertTrue(boolLine(status, "signedIn")!!)
            assertTrue(boolLine(status, "keyHeld")!!)
            assertFalse(boolLine(status, "connected")!!)
            assertEquals(session.deviceId, stringLine(status, "deviceId"))
            assertNotNull(stringLine(status, "accountHash"))
            assertEquals(64, stringLine(status, "accountHash")!!.length)

            val send = host.request("task.send", id = "t1") {
                put("operationId", UUID.randomUUID().toString())
                put("toDeviceId", UUID.randomUUID().toString())
                put("goal", "open settings")
            }
            assertEquals("E_LINK_DOWN", stringLine(send, "code"))

            val bye = host.request("shutdown", id = "bye")
            assertEquals("bye", stringLine(bye, "type"))
            assertEquals(0, host.awaitExit())
            val stderr = host.stderr()
            assertFalse(stderr.contains(session.refreshToken))
            assertFalse(stderr.contains(Base64.getEncoder().encodeToString(personalKey)))
            assertFalse(stderr.contains(Base64.getUrlEncoder().withoutPadding().encodeToString(personalKey)))
        } finally {
            host.close()
        }
    }

    @Test
    fun `result summaries are opened and truncated to 2000 characters`() {
        val key = ByteArray(32) { (it + 3).toByte() }
        val longText = "result-" + "y".repeat(3_000)
        val sealed = buildJsonObject {
            put(
                "sealed",
                Base64.getUrlEncoder().withoutPadding().encodeToString(
                    PayloadCipher.seal(
                        key,
                        buildJsonObject { put("text", longText) }.toString().toByteArray(Charsets.UTF_8),
                    ),
                ),
            )
        }
        val opened = TaskService.openResultSummary(sealed, key)
        assertNotNull(opened)
        assertEquals(2_000, opened!!.length)
        assertTrue(opened.startsWith("result-"))
        assertEquals(2_000, TaskService.openResultSummary(buildJsonObject { put("summary", longText) }, null)!!.length)
        assertNull(TaskService.openResultSummary(sealed, ByteArray(32) { 9 }))
        assertNull(TaskService.openResultSummary(sealed, null))
        val short = buildJsonObject {
            put(
                "sealed",
                Base64.getUrlEncoder().withoutPadding().encodeToString(
                    PayloadCipher.seal(
                        key,
                        buildJsonObject { put("text", "short") }.toString().toByteArray(Charsets.UTF_8),
                    ),
                ),
            )
        }
        assertEquals("short", TaskService.openResultSummary(short, key))
    }

    @Test
    fun `assertion sources re-read files and post the audience to the loopback issuer`() {
        val dir = Files.createTempDirectory("hopa-link-assertion")
        val file = dir.resolve("assertion.txt")
        Files.writeString(file, "first-assertion")
        val fileSource = FileAssertionSource(file)
        assertEquals(AssertionResult.Ok("first-assertion"), fileSource.fetch())
        Files.writeString(file, "second-assertion\n")
        assertEquals(AssertionResult.Ok("second-assertion"), fileSource.fetch())
        Files.writeString(file, "   ")
        assertTrue(fileSource.fetch() is AssertionResult.Failed)
        assertTrue(FileAssertionSource(dir.resolve("missing")).fetch() is AssertionResult.Failed)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val bodies = CopyOnWriteArrayList<String>()
        server.createContext("/assertion") { exchange ->
            bodies += exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            val bytes = """{"assertion":"a.b.c"}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/bad/assertion") { exchange ->
            val bytes = """{"error":"raw-secret"}""".toByteArray()
            exchange.sendResponseHeaders(500, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertEquals(AssertionResult.Ok("a.b.c"), IssuerAssertionSource(base).fetch())
            assertEquals(1, bodies.size)
            assertEquals("""{"audience":"hopa"}""", bodies.single())
            val refused = IssuerAssertionSource("$base/bad").fetch()
            assertTrue(refused is AssertionResult.Failed)
            assertFalse((refused as AssertionResult.Failed).reason.contains("raw-secret"))
            assertEquals(AssertionResult.Ok("a.b.c"), IssuerAssertionSource("$base/").fetch())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `trace is deterministic per operation id and device ids must be uuids`() {
        val operationId = UUID.randomUUID().toString()
        assertEquals(TaskService.traceFor(operationId), TaskService.traceFor(operationId))
        assertTrue(Regex("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$").matches(TaskService.traceFor(operationId)))
        assertNotNull(TaskService.canonicalUuid(operationId.uppercase()))
        assertNull(TaskService.canonicalUuid("not-a-uuid"))
        assertEquals("sent", TaskService.mapBackendState("delivered"))
        assertEquals("received", TaskService.mapBackendState("acked"))
        assertEquals("running", TaskService.mapBackendState("progress"))
        assertEquals("waiting_approval", TaskService.mapBackendState("needs_approval"))
        assertEquals("done", TaskService.mapBackendState("done"))
        assertEquals("failed", TaskService.mapBackendState("failed"))
        assertEquals("expired", TaskService.mapBackendState("expired"))
        assertEquals("E_DEVICE", TaskService.mapGatewayError("E_TENANT"))
    }
}
