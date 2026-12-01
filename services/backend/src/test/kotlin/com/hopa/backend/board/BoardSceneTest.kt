package com.hopa.backend.board

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardHouseholds.HOLDER
import com.hopa.backend.board.BoardHouseholds.MEMBER
import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.module
import com.hopa.backend.pairing.X25519Keys
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import com.hopa.backend.store.PgMemberStore
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.io.BufferedReader
import java.io.BufferedWriter
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/**
 * Board Scene 1 with two Windows sidecars against this backend and Postgres (family W1.7): the
 * group of two is seeded through the harness; each device runs the real sidecar board headless
 * (`--board-check`) over the real gateway and routes. The assigner's PC assigns a critical pickup,
 * the assignee's PC sees it and is reminded three times, nobody answers, the assigner's PC gets the
 * escalation, and the assignee's answer withdraws the escalation by its key on the other PC.
 *
 * Runs only with `HOPA_SIDECAR_LIB` pointing at the sidecar's `build/install/.../lib` directory;
 * `HOPA_EVIDENCE_OUT` names a file for the transcript. The transcript and the sidecars' logs carry no
 * board content: the test checks it.
 */
@EnabledIfEnvironmentVariable(named = "HOPA_SIDECAR_LIB", matches = ".+")
class BoardSceneTest {
    private val db = PostgresHarness.appDatabase()
    private val transcript: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val secretTitle = "SECRET-PICKUP-TITLE"

    /** One headless sidecar: NDJSON commands in, one answer per command out. */
    private inner class Sidecar(val name: String, dir: Path) : AutoCloseable {
        private val process: Process = ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp",
            System.getenv("HOPA_SIDECAR_LIB").trimEnd('/', '\\') + java.io.File.separator + "*",
            "com.hopa.sidecar.MainKt",
            "--board-check",
            "--data-dir",
            dir.toString(),
        ).start()
        private val input: BufferedWriter = process.outputStream.bufferedWriter()
        private val lines = LinkedBlockingQueue<JsonObject>()
        val logs: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val events: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())

        init {
            thread(isDaemon = true) {
                process.inputStream.bufferedReader().forEachLine { line ->
                    transcript += "$name < $line"
                    val frame = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return@forEachLine
                    when (frame["type"]?.jsonPrimitive?.content) {
                        "board.changed", "alert.show", "alert.cancel", "secret.put", "board.dropped" -> events += frame
                        else -> lines += frame
                    }
                }
            }
            thread(isDaemon = true) { process.errorStream.bufferedReader().let(BufferedReader::readLines).let(logs::addAll) }
            assertEquals("board-check.ready", next()["type"]!!.jsonPrimitive.content)
        }

        fun next(): JsonObject = lines.poll(30, TimeUnit.SECONDS) ?: error("$name: no answer (logs: $logs)")

        fun send(command: JsonObject): JsonObject {
            // The test's own input holds the title: the evidence shows it redacted.
            transcript += "$name > " + command.toString().replace(secretTitle, "<title>")
            input.write(command.toString())
            input.newLine()
            input.flush()
            return next()
        }

        fun clock(at: String) = send(buildJsonObject {
            put("type", "clock")
            put("at", at)
        })

        fun sync() = send(buildJsonObject { put("type", "sync") })

        fun items() = send(buildJsonObject { put("type", "items") })["items"]!!.jsonArray.map { it.jsonObject }

        override fun close() {
            runCatching {
                input.write("{\"type\":\"quit\"}")
                input.newLine()
                input.flush()
            }
            if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly()
        }
    }

    private fun session(dir: Path, device: DeviceIdentity, port: Int, householdKey: ByteArray): Path {
        val privateKey = X25519Keys.generatePrivateKey()
        BoardHouseholds.setPublicKey(device, X25519Keys.publicKeyBytes(privateKey))
        Files.createDirectories(dir)
        Files.writeString(
            dir.resolve("backend-session.json"),
            buildJsonObject {
                put("deviceId", device.deviceId)
                put("householdId", device.householdId)
                put("accessToken", "tok-${device.deviceId}")
                put("refreshToken", "unused")
                put("expiresAt", "2099-01-01T00:00:00Z")
                put("gatewayUrl", "ws://127.0.0.1:$port/v1/gateway")
                put("contentKeyBase64", Base64.getEncoder().encodeToString(householdKey))
                put("privateKeyBase64", Base64.getEncoder().encodeToString(privateKey))
            }.toString(),
        )
        return dir
    }

    private fun strings(frame: JsonObject, key: String) = frame[key]!!.jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun `scene 1 between two sidecars over the real backend`() {
        val (assigner, assignee) = BoardHouseholds.seed(listOf(HOLDER, MEMBER))
        BoardHouseholds.linkAccount(assigner)
        BoardHouseholds.linkAccount(assignee)
        val config = ServerConfig(
            version = "0.1.0",
            auth = MapAuth(listOf(assigner, assignee).associateBy { "tok-${it.deviceId}" }),
            devices = PgDevices(db),
            boardStore = PgBoardStore(db),
            members = PgMemberStore(db),
        )
        val server = embeddedServer(Netty, port = 0) { module(config) }.start(wait = false)
        val root = Files.createTempDirectory("board-scene")
        try {
            val port = runBlocking { server.engine.resolvedConnectors().first().port }
            val householdKey = KeyWrap.generateContentKey() // ADR-0026's key, shared at admission
            Sidecar("A", session(root.resolve("a"), assigner, port, householdKey)).use { a ->
                Sidecar("B", session(root.resolve("b"), assignee, port, householdKey)).use { b ->
                    play(a, b, assignee)
                    val all = transcript + a.logs + b.logs
                    assertFalse(all.any { secretTitle in it }, "board content in a transcript or log line")
                }
            }
            System.getenv("HOPA_EVIDENCE_OUT")?.takeIf { it.isNotBlank() }?.let { out ->
                Files.write(Path.of(out), transcript)
            }
        } finally {
            server.stop(0, 0)
            root.toFile().deleteRecursively()
        }
    }

    private fun play(a: Sidecar, b: Sidecar, assignee: DeviceIdentity) {
        val day = "2026-12-01"
        a.clock("${day}T12:00:00.000Z")
        b.clock("${day}T12:00:00.000Z")
        val firstA = a.sync()
        assertEquals(true, firstA["ok"]!!.jsonPrimitive.content.toBoolean(), "A started: $firstA ${a.logs}")
        assertEquals("held", firstA["keys"]!!.jsonPrimitive.content, "the holder's PC bootstrapped the private key")
        assertEquals("not_holder", b.sync()["keys"]!!.jsonPrimitive.content)

        // A (holds board.private) adds a critical pickup at 14:30 and assigns it to B.
        val create = a.send(
            buildJsonObject {
                put("type", "propose")
                put("scope", "shared")
                put(
                    "op",
                    buildJsonObject {
                        put("v", 1)
                        put("kind", "create")
                        put(
                            "item",
                            buildJsonObject {
                                put("id", "pickup-1")
                                put("type", "event")
                                put("title", secretTitle)
                                put("start", "${day}T14:30:00.000Z")
                                put("end", "${day}T15:00:00.000Z")
                                put("importance", "critical")
                            },
                        )
                    },
                )
            },
        )
        assertEquals("proposed", create["type"]!!.jsonPrimitive.content, "$create")
        val assign = a.send(
            buildJsonObject {
                put("type", "propose")
                put("scope", "shared")
                put(
                    "op",
                    buildJsonObject {
                        put("v", 1)
                        put("kind", "assign")
                        put("itemId", "pickup-1")
                        put("version", 1)
                        put("ownerId", assignee.memberId)
                    },
                )
            },
        )
        assertEquals("proposed", assign["type"]!!.jsonPrimitive.content, "$assign")
        assertEquals(mapOf("shared" to 2L), a.sync()["seqs"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content.toLong() } - "private")

        // B sees the assignment.
        b.sync()
        val pickup = b.items().single { it["id"]!!.jsonPrimitive.content == "pickup-1" }
        assertEquals(assignee.memberId, pickup["ownerId"]!!.jsonPrimitive.content)
        assertEquals("false", pickup["confirmed"]!!.jsonPrimitive.content)

        // B is asked three times, ten minutes apart; A hears nothing yet.
        val key = "pickup-1:$day.confirm"
        assertEquals(listOf("$key:a1"), strings(b.clock("${day}T13:30:00.000Z"), "shown"))
        assertEquals(emptyList<String>(), strings(a.clock("${day}T13:30:00.000Z"), "shown"))
        assertEquals(listOf("$key:a2"), strings(b.clock("${day}T13:40:00.000Z"), "shown"))
        assertEquals(listOf("$key:a3"), strings(b.clock("${day}T13:50:00.000Z"), "shown"))

        // Nobody answers: the assigner's PC gets the escalation.
        assertEquals(listOf("$key:e1"), strings(a.clock("${day}T14:00:00.000Z"), "shown"))
        assertEquals(emptyList<String>(), strings(b.clock("${day}T14:00:00.000Z"), "shown"))

        // B answers on its PC; the answer is a board op, and A withdraws its escalation by key.
        val answered = b.send(
            buildJsonObject {
                put("type", "answer")
                put("key", "$key:a3")
                put("action", "confirm")
            },
        )
        assertEquals("answered", answered["type"]!!.jsonPrimitive.content, "$answered")
        b.sync()
        assertTrue("$key:a3" in strings(b.clock("${day}T14:01:00.000Z"), "withdrawn"))
        a.sync()
        assertEquals(listOf("$key:e1"), strings(a.clock("${day}T14:01:00.000Z"), "withdrawn"))
        val confirmed = a.items().single { it["id"]!!.jsonPrimitive.content == "pickup-1" }
        assertEquals("true", confirmed["confirmed"]!!.jsonPrimitive.content)
        assertTrue(b.events.any { it["type"] == JsonPrimitive("alert.cancel") })
        assertTrue(a.events.any { it["type"] == JsonPrimitive("alert.cancel") && it["key"] == JsonPrimitive("$key:e1") })
    }
}
