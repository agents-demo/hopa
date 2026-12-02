package com.hopa.sidecar.protocol.handler

import com.hopa.sidecar.board.BoardHost
import com.hopa.sidecar.board.BoardOut
import com.hopa.sidecar.board.BoardPages
import com.hopa.sidecar.board.BoardRuntime
import com.hopa.sidecar.board.ProposeResult
import com.hopa.sidecar.board.scopeOf
import com.hopa.sidecar.protocol.Protocol
import com.hopa.sidecar.protocol.Protocol.text
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * The board families (`board.*`, `alert.*`, `secret.*`, family W1.5). The window asks and draws; the
 * sidecar decides (WD1). Work runs on [scope], off the stdin loop, so a slow pull never holds up a
 * chat turn; each request gets one reply by its id.
 *
 * Error codes are stable: the reducer's (`stale`, `forbidden`, `not_found`, `invalid`, `conflict`),
 * the server's (`E_SCOPE`, `E_CONFLICT`, ...), and the sidecar's (`not_ready`, `update_required`,
 * `scope_not_held`, `unknown_fingerprint`, `unknown_alert`, `E_SCHEMA`, `E_UNSUPPORTED`). Nothing
 * here logs a request body: an op, a title or a key.
 */
internal class BoardHandler(
    private val io: BoardOut,
    private val runtime: BoardRuntime,
    private val scope: CoroutineScope,
) : MessageHandler {
    override fun handle(type: String, message: JsonObject): Boolean {
        if (!type.startsWith("board.") && !type.startsWith("alert.") && !type.startsWith("secret.")) return false
        val id = message.text("id")
        if (type == "secret.loaded") {
            secretsLoaded(message)
            return true
        }
        scope.launch {
            try {
                answer(type, id, message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                io.log("board: $type failed (${failed.javaClass.simpleName})")
                io.send(Protocol.boardError(id, type, "E_INTERNAL", "the board could not answer"))
            }
        }
        return true
    }

    @Suppress("CyclomaticComplexMethod")
    private suspend fun answer(type: String, id: String, message: JsonObject) {
        val host = runtime.host
        if (host == null && type != "board.members") {
            io.send(Protocol.boardError(id, type, BoardHost.NOT_READY, "the board starts once this PC is admitted"))
            return
        }
        when (type) {
            "board.state" -> {
                val view = message.text("view").ifBlank { "group" }
                if (view !in BoardPages.NAMES) {
                    io.send(Protocol.boardError(id, type, "E_SCHEMA", "unknown board view"))
                    return
                }
                val page = host!!.withBoard { engine, _ -> BoardPages.page(view, engine, host.clock(), message.text("from").ifBlank { null }) }
                if (page == null) {
                    val code = if (host.blocked) BoardHost.UPDATE_REQUIRED else BoardHost.NOT_READY
                    io.send(Protocol.boardError(id, type, code, "the board is not available yet"))
                } else {
                    io.send(Protocol.boardState(id, page))
                }
            }

            "board.propose" -> {
                val scope = scopeOf(message.text("scope"))
                val op = message["op"] as? JsonObject
                if (scope == null || op == null || op["kind"] == null) {
                    io.send(Protocol.boardError(id, type, "E_SCHEMA", "board.propose needs a scope and an op"))
                    return
                }
                when (val result = host!!.propose(scope, op)) {
                    is ProposeResult.Queued -> io.send(Protocol.boardProposed(id, result.opId))
                    is ProposeResult.Refused -> io.send(Protocol.boardError(id, type, result.code, "the board refused the change"))
                }
            }

            "board.members" -> {
                if (host == null) {
                    io.send(Protocol.boardError(id, type, BoardHost.NOT_READY, "the board starts once this PC is admitted"))
                    return
                }
                val members = host.withBoard { engine, _ -> BoardPages.members(engine.view) to engine.snapshot().memberId }
                if (members == null) {
                    io.send(Protocol.boardError(id, type, BoardHost.NOT_READY, "the board has no roster yet"))
                } else {
                    io.send(Protocol.boardMembers(id, members.second, members.first))
                }
            }

            "board.keys" -> io.send(Protocol.boardKeys(id, host!!.keys.status(host.holdsPrivatePermission())))

            "board.verify" -> {
                val fingerprint = message.text("fingerprint")
                val deviceId = message.text("deviceId").ifBlank { null }
                if (fingerprint.isBlank()) {
                    io.send(Protocol.boardError(id, type, "E_SCHEMA", "board.verify needs a fingerprint"))
                } else if (!host!!.keys.verify(deviceId, fingerprint)) {
                    io.send(Protocol.boardError(id, type, "unknown_fingerprint", "this PC was not offered that key"))
                } else {
                    host.requestSync()
                    io.send(Protocol.boardKeys(id, host.keys.status(host.holdsPrivatePermission())))
                }
            }

            "alert.answer", "alert.snooze" -> {
                val key = message.text("key")
                val action = if (type == "alert.snooze") "snooze" else message.text("action")
                val clock = runtime.alerts
                if (key.isBlank() || action.isBlank() || clock == null) {
                    io.send(Protocol.boardError(id, type, "E_SCHEMA", "$type needs a key and an action"))
                    return
                }
                when (val result = clock.answer(key, action)) {
                    null -> io.send(Protocol.boardError(id, type, "unknown_alert", "no such alert or action"))
                    is ProposeResult.Queued -> io.send(Protocol.alertAnswered(id, result.opId))
                    is ProposeResult.Refused -> io.send(Protocol.boardError(id, type, result.code, "the board refused the answer"))
                }
            }

            else -> io.send(Protocol.boardError(id, type, "E_UNSUPPORTED", "unknown board command"))
        }
    }

    /**
     * WD3: the private keys the host keeps in Credential Manager, each with the device it was issued
     * to, in memory only. No reply, no log of a key. An entry without a device id is ignored.
     */
    private fun secretsLoaded(message: JsonObject) {
        val keys = (message["privateKeys"] as? JsonArray).orEmpty().mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            val deviceId = (entry["deviceId"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val epoch = (entry["epoch"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val key = (entry["keyB64"] as? JsonPrimitive)?.contentOrNull
                ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
                ?: return@mapNotNull null
            BoardRuntime.KeptKey(deviceId, epoch, key)
        }
        runtime.secretsLoaded(keys)
        io.log("board: the host loaded ${keys.size} private key(s)")
    }
}
