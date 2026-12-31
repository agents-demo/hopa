package com.hopa.linkhost.support

import com.hopa.contracts.json.HopaJson
import com.hopa.linkhost.HostOverrides
import com.hopa.linkhost.Main
import com.hopa.linkhost.Timing
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.io.PrintStream
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/** A thread running Main.run over pipes, with every stdout line parsed and searchable. */
class HostRunner(
    dataDir: Path,
    backendUrl: String,
    assertionFile: Path? = null,
    issuerUrl: String? = null,
    name: String = "DigitalMate server",
    private val timing: Timing = FAST,
    private val overrides: HostOverrides = HostOverrides(),
) : AutoCloseable {
    private val args: Array<String> = buildList {
        add("--data-dir")
        add(dataDir.toString())
        add("--backend")
        add(backendUrl)
        if (assertionFile != null) {
            add("--assertion-file")
            add(assertionFile.toString())
        }
        if (issuerUrl != null) {
            add("--issuer-url")
            add(issuerUrl)
        }
        add("--name")
        add(name)
    }.toTypedArray()
    private val inputPipe = PipedOutputStream()
    private val input = PipedInputStream(inputPipe, 1 shl 16)
    private val captured = LineCapture()
    private val errors = ByteArrayOutputStream()
    private val errorStream = PrintStream(errors, true, "UTF-8")
    private val exit = CompletableFuture<Int>()
    private val requestIds = AtomicLong(0)
    private val thread = Thread({
        try {
            exit.complete(Main.run(args, input, captured, errorStream, timing, overrides))
        } catch (failure: Throwable) {
            exit.completeExceptionally(failure)
        }
    }, "link-host-test").apply {
        isDaemon = true
        start()
    }

    fun lines(): List<JsonObject> = captured.snapshot()

    fun awaitLine(timeoutMs: Long = 10_000, predicate: (JsonObject) -> Boolean = { true }): JsonObject =
        captured.await(predicate, timeoutMs)

    fun mark(): Int = captured.snapshot().size

    fun awaitLineAfter(mark: Int, timeoutMs: Long = 10_000, predicate: (JsonObject) -> Boolean = { true }): JsonObject =
        captured.awaitFrom(mark, predicate, timeoutMs)

    fun awaitEvent(type: String, timeoutMs: Long = 10_000, predicate: (JsonObject) -> Boolean = { true }): JsonObject =
        awaitLine(timeoutMs) { line ->
            (line["type"] as? JsonPrimitive)?.content == type && predicate(line)
        }

    fun request(
        type: String,
        id: String = "req-${requestIds.incrementAndGet()}",
        fields: JsonObjectBuilder.() -> Unit = {},
    ): JsonObject {
        val payload = buildJsonObject {
            put("id", id)
            put("type", type)
            fields()
        }
        writeLine(payload.toString())
        return awaitLine { line -> (line["id"] as? JsonPrimitive)?.content == id }
    }

    fun sendRaw(line: String) {
        writeLine(line)
    }

    private fun writeLine(line: String) {
        synchronized(inputPipe) {
            inputPipe.write((line + "\n").toByteArray(Charsets.UTF_8))
            inputPipe.flush()
        }
    }

    fun stderr(): String = synchronized(errors) { errors.toString(Charsets.UTF_8) }

    fun awaitStderr(needle: String, timeoutMs: Long = 10_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (stderr().contains(needle)) return
            Thread.sleep(20)
        }
        throw AssertionError("stderr did not contain '$needle': ${stderr()}")
    }

    fun writeAssertionFile(path: Path, assertion: String) {
        val temp = path.resolveSibling(path.fileName.toString() + ".tmp-" + UUID.randomUUID())
        java.nio.file.Files.writeString(temp, assertion)
        try {
            java.nio.file.Files.move(
                temp,
                path,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: Exception) {
            java.nio.file.Files.move(temp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun awaitExit(timeoutMs: Long = 10_000): Int = try {
        exit.get(timeoutMs, TimeUnit.MILLISECONDS)
    } catch (timeout: TimeoutException) {
        throw AssertionError("link host did not exit; stderr: ${stderr()}", timeout)
    }

    fun exited(): Boolean = exit.isDone

    override fun close() {
        if (!exit.isDone) {
            runCatching {
                val id = "shutdown-${UUID.randomUUID()}"
                val payload = buildJsonObject {
                    put("id", id)
                    put("type", "shutdown")
                }
                writeLine(payload.toString())
                exit.get(5, TimeUnit.SECONDS)
            }
        }
        if (!exit.isDone) {
            runCatching { inputPipe.close() }
            runCatching { exit.get(2, TimeUnit.SECONDS) }
        }
        runCatching { inputPipe.close() }
        runCatching { input.close() }
        runCatching { errorStream.close() }
    }

    companion object {
        val FAST = Timing(
            signInRetryMs = 50,
            authRetryMs = 50,
            keyPollMs = 50,
            refreshCheckMs = 50,
            refreshMarginMs = 60_000,
            ackTimeoutMs = 5_000,
            settleWaitMs = 8_000,
        )
    }
}

private class LineCapture : OutputStream() {
    private val lock = Object()
    private val buffer = ByteArrayOutputStream()
    private val parsed = mutableListOf<JsonObject>()
    private val raw = mutableListOf<String>()

    override fun write(byte: Int) {
        synchronized(lock) {
            buffer.write(byte)
            if (byte == '\n'.code) emitLine()
        }
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        synchronized(lock) {
            for (index in 0 until length) {
                val byte = bytes[offset + index].toInt() and 0xff
                buffer.write(byte)
                if (byte == '\n'.code) emitLine()
            }
        }
    }

    private fun emitLine() {
        val text = buffer.toString(Charsets.UTF_8).trimEnd('\r', '\n')
        buffer.reset()
        raw += text
        val element = runCatching { HopaJson.element.parseToJsonElement(text) }.getOrNull()
        parsed += element as? JsonObject ?: error("non-object stdout line: $text")
        lock.notifyAll()
    }

    fun snapshot(): List<JsonObject> = synchronized(lock) { parsed.toList() }

    @Suppress("unused")
    fun rawLines(): List<String> = synchronized(lock) { raw.toList() }

    fun await(predicate: (JsonObject) -> Boolean, timeoutMs: Long): JsonObject = awaitFrom(0, predicate, timeoutMs)

    fun awaitFrom(start: Int, predicate: (JsonObject) -> Boolean, timeoutMs: Long): JsonObject {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (true) {
                parsed.drop(start).firstOrNull(predicate)?.let { return it }
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) {
                    throw AssertionError("no matching line within $timeoutMs ms; lines: ${raw.joinToString(" | ")}")
                }
                lock.wait(remaining)
            }
        }
    }
}
