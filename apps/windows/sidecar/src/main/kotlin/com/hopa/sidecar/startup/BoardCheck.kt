package com.hopa.sidecar.startup

import com.hopa.backend.board.client.BoardLink
import com.hopa.backend.board.client.OkHttpBoardHttp
import com.hopa.backend.link.BackendClient
import com.hopa.backend.pairing.BackendCredentials
import com.hopa.backend.pairing.BackendUrls
import com.hopa.board.model.Ownership
import com.hopa.board.time.BoardClock
import com.hopa.sidecar.backend.BackendSessionStore
import com.hopa.sidecar.backend.backendContentKey
import com.hopa.sidecar.board.BoardAlert
import com.hopa.sidecar.board.BoardFrames
import com.hopa.sidecar.board.BoardOut
import com.hopa.sidecar.board.BoardRuntime
import com.hopa.sidecar.board.ProposeResult
import com.hopa.sidecar.board.scopeOf
import com.hopa.sidecar.board.wire
import com.hopa.sidecar.protocol.Protocol
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * `--board-check`: the family board headless, for scene checks against a real backend (family W1.7),
 * as `--turn` is for a turn. It starts the same gateway link and [BoardRuntime] as the window path
 * from the stored session, with a clock the commands set, and answers NDJSON commands on stdin:
 *
 *  - `{"type":"clock","at":ISO}` sets the clock and runs one alert tick;
 *  - `{"type":"sync"}` runs one catch-up;
 *  - `{"type":"propose","scope":...,"op":{...}}`, `{"type":"answer","key":...,"action":...}`;
 *  - `{"type":"items"}` lists item ids, versions and owners;
 *  - `{"type":"quit"}`.
 *
 * Output is content-free by construction: alerts without title or body, items without titles, the
 * private key as its epoch only. Private keys live in memory for the run (there is no Credential
 * Manager here). Returns the process exit code.
 */
internal fun runBoardCheck(options: CliOptions): Int {
    val dataDir = options.dataDir ?: defaultDataDir()
    val session = BackendSessionStore(dataDir.resolve("backend-session.json")).load()
    val contentKey = session?.let(::backendContentKey)
    if (session == null || contentKey == null) {
        System.err.println("board-check: no usable backend-session.json in $dataDir")
        return 2
    }
    val now = AtomicLong(System.currentTimeMillis())
    val printer = Json { encodeDefaults = true }
    fun emit(frame: JsonObject) = synchronized(System.out) {
        println(printer.encodeToString(JsonObject.serializer(), frame))
        System.out.flush()
    }
    val out = object : BoardOut {
        override fun send(frame: JsonObject) = emit(frame)

        override fun log(text: String) {
            System.err.println("[board-check] $text")
            System.err.flush()
        }
    }
    val frames = object : BoardFrames {
        override fun changed(seqs: Map<String, Long>, updateRequired: Boolean) = Protocol.boardChanged(seqs, updateRequired)

        override fun dropped(opId: String, code: String) = Protocol.boardDropped(opId, code)

        override fun alertShow(alert: BoardAlert) = buildJsonObject {
            put("type", "alert.show")
            put("key", alert.key)
            put("itemId", alert.itemId)
            put("urgent", alert.urgent)
            put("actions", JsonArray(alert.actions.map(::JsonPrimitive)))
        }

        override fun alertCancel(key: String) = Protocol.alertCancel(key)

        override fun secretPut(scope: String, deviceId: String, epoch: Int, keyB64: String) = buildJsonObject {
            put("type", "secret.put")
            put("scope", scope)
            put("deviceId", deviceId)
            put("epoch", epoch)
        }
    }
    val credentials = BackendCredentials(
        deviceId = session.deviceId,
        groupId = session.groupId,
        accessToken = session.accessToken,
        refreshToken = session.refreshToken,
        expiresAt = session.expiresAt,
        gatewayUrl = session.gatewayUrl,
    )
    val link = BackendClient(
        credentials = { credentials },
        pushToken = { null },
        refresh = { credentials },
        deviceName = "Windows PC (board check)",
        appVersion = Protocol.VERSION.toString(),
    )
    val runtime = BoardRuntime(dataDir, out, frames, clock = { now.get() })
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    runtime.secretsLoaded(emptyList())
    val boardLink = BoardLink(
        OkHttpBoardHttp(BackendUrls.httpBase(session.gatewayUrl), { credentials.accessToken }),
        send = link::send,
    )
    val privateKey = Base64.getDecoder().decode(session.privateKeyBase64)
    val shared = runBlocking {
        runtime.resolveShared(
            link = boardLink,
            fallbackGroupId = session.groupId,
            fallbackKey = contentKey,
            devicePrivateKey = privateKey,
        )
    }
    if (shared == null) {
        System.err.println("board-check: no shared board group or key; nothing to check")
        return 2
    }
    runtime.start(
        link = link,
        boardLink = boardLink,
        groupId = shared.groupId,
        deviceId = session.deviceId,
        contentKey = shared.key,
        devicePrivateKey = privateKey,
        scope = scope,
        alertLoop = false,
    )
    link.start(scope)
    emit(buildJsonObject { put("type", "board-check.ready") })
    try {
        while (true) {
            val line = readLine() ?: break
            if (line.isBlank()) continue
            val command = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull()
            if (command == null) {
                emit(buildJsonObject { put("type", "board-check.error"); put("error", "not a JSON object") })
                continue
            }
            val type = (command["type"] as? JsonPrimitive)?.content
            if (type == "quit") break
            runBlocking { emit(answer(type, command, runtime, now)) }
        }
    } finally {
        runBlocking { withTimeoutOrNull(2_000) { link.stop() } }
        scope.cancel()
    }
    return 0
}

@Suppress("CyclomaticComplexMethod")
private suspend fun answer(type: String?, command: JsonObject, runtime: BoardRuntime, now: AtomicLong): JsonObject {
    val host = waitForHost(runtime) ?: return error("the board did not start")
    val alerts = runtime.alerts ?: return error("the board did not start")
    return when (type) {
        "clock" -> {
            val at = (command["at"] as? JsonPrimitive)?.content ?: return error("clock needs at")
            now.set(BoardClock.millis(at))
            val (shown, withdrawn) = alerts.tick()
            buildJsonObject {
                put("type", "ticked")
                put("at", at)
                put("shown", JsonArray(shown.map(::JsonPrimitive)))
                put("withdrawn", JsonArray(withdrawn.map(::JsonPrimitive)))
            }
        }
        "sync" -> {
            val ok = host.sync()
            val seqs = host.withBoard { engine, _ -> engine.scopes.associate { it.wire to engine.cursor(it) } }.orEmpty()
            buildJsonObject {
                put("type", "synced")
                put("ok", ok)
                put("seqs", buildJsonObject { seqs.forEach { (scope, seq) -> put(scope, seq) } })
                put("keys", host.keys.status(host.holdsPrivatePermission()).state)
            }
        }
        "propose" -> {
            val scope = scopeOf((command["scope"] as? JsonPrimitive)?.content.orEmpty()) ?: return error("propose needs a scope")
            val op = command["op"] as? JsonObject ?: return error("propose needs an op")
            when (val result = host.propose(scope, op)) {
                is ProposeResult.Queued -> buildJsonObject {
                    put("type", "proposed")
                    put("opId", result.opId)
                }
                is ProposeResult.Refused -> buildJsonObject {
                    put("type", "refused")
                    put("code", result.code)
                }
            }
        }
        "answer" -> {
            val key = (command["key"] as? JsonPrimitive)?.content ?: return error("answer needs a key")
            val action = (command["action"] as? JsonPrimitive)?.content ?: return error("answer needs an action")
            when (val result = alerts.answer(key, action)) {
                null -> error("unknown alert or action")
                is ProposeResult.Queued -> buildJsonObject {
                    put("type", "answered")
                    put("key", key)
                    put("action", action)
                }
                is ProposeResult.Refused -> buildJsonObject {
                    put("type", "refused")
                    put("code", result.code)
                }
            }
        }
        "items" -> {
            val items = host.withBoard { engine, _ ->
                engine.scopes.flatMap { scope -> engine.view.partition(scope)?.items.orEmpty().map { scope to it } }
            }.orEmpty()
            buildJsonObject {
                put("type", "items")
                put(
                    "items",
                    buildJsonArray {
                        items.forEach { (scope, item) ->
                            add(
                                buildJsonObject {
                                    put("id", item.id)
                                    put("scope", scope.wire)
                                    put("version", item.version)
                                    put("status", item.status.name.lowercase())
                                    when (val ownership = item.ownership) {
                                        is Ownership.Assigned -> {
                                            put("ownerId", ownership.ownerId)
                                            put("confirmed", ownership.confirmed)
                                        }
                                        else -> put("ownership", ownership.javaClass.simpleName.lowercase())
                                    }
                                },
                            )
                        }
                    },
                )
            }
        }
        else -> error("unknown command")
    }
}

private suspend fun waitForHost(runtime: BoardRuntime): com.hopa.sidecar.board.BoardHost? {
    repeat(HOST_WAIT_STEPS) {
        runtime.host?.let { return it }
        delay(HOST_WAIT_MS)
    }
    return runtime.host
}

private fun error(text: String) = buildJsonObject {
    put("type", "board-check.error")
    put("error", text)
}

private const val HOST_WAIT_STEPS = 50
private const val HOST_WAIT_MS = 100L
