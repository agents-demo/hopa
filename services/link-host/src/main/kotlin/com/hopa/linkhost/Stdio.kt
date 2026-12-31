package com.hopa.linkhost

import com.hopa.contracts.json.HopaJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicBoolean

/** One NDJSON line writer; the lock keeps a response or event line whole. */
class LineWriter(output: OutputStream) {
    private val lock = Any()
    private val writer = OutputStreamWriter(output, Charsets.UTF_8)

    fun writeLine(line: String) {
        synchronized(lock) {
            writer.write(line)
            writer.write("\n")
            writer.flush()
        }
    }
}

/** Emits protocol events; once closed (shutdown) no late event can follow `bye`. */
class EventWriter(private val writer: LineWriter) {
    private val closed = AtomicBoolean(false)

    fun close() {
        closed.set(true)
    }

    fun emit(event: JsonObject) {
        if (!closed.get()) writer.writeLine(event.toString())
    }

    fun hello(signedIn: Boolean, keyHeld: Boolean) = emit(Protocol.hello(signedIn, keyHeld))

    fun session(signedIn: Boolean, keyHeld: Boolean) = emit(Protocol.session(signedIn, keyHeld))

    fun keyReady() = emit(Protocol.keyReady())

    fun linkState(connected: Boolean, reason: String?) = emit(Protocol.linkState(connected, reason))

    fun taskUpdated(task: TaskRecord) = emit(Protocol.taskUpdated(task))
}

sealed interface HostResponse {
    data class Respond(val body: JsonObject) : HostResponse

    data class Shutdown(val body: JsonObject) : HostResponse
}

/** Reads NDJSON requests from stdin and writes responses to stdout. */
class Stdio(
    private val host: LinkHost,
    private val events: EventWriter,
    private val writer: LineWriter,
) {
    suspend fun run(input: InputStream): Int {
        val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
        while (true) {
            val line = reader.readLine() ?: return 0
            if (line.isBlank()) continue
            val outcome = dispatch(line)
            when (outcome) {
                is HostResponse.Respond -> writer.writeLine(outcome.body.toString())
                is HostResponse.Shutdown -> {
                    events.close()
                    writer.writeLine(outcome.body.toString())
                    return 0
                }
            }
        }
    }

    private suspend fun dispatch(line: String): HostResponse {
        val element = try {
            HopaJson.element.parseToJsonElement(line)
        } catch (_: Exception) {
            return HostResponse.Respond(Protocol.error(null, ErrorCodes.SCHEMA))
        }
        val request = element as? JsonObject
            ?: return HostResponse.Respond(Protocol.error(null, ErrorCodes.SCHEMA))
        val id = (request["id"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        if (id == null) {
            return HostResponse.Respond(Protocol.error(null, ErrorCodes.SCHEMA))
        }
        return try {
            host.handleRequest(request, id)
        } catch (_: Exception) {
            HostResponse.Respond(Protocol.error(id, ErrorCodes.SCHEMA))
        }
    }
}
