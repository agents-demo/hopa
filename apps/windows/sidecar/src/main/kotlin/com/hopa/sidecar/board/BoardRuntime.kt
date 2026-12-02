package com.hopa.sidecar.board

import com.hopa.backend.board.client.BoardLink
import com.hopa.backend.board.client.OkHttpBoardHttp
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.pairing.BackendUrls
import com.hopa.board.model.Scope
import java.nio.file.Path
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** The window's side of the board: frames to send, and the log. */
interface BoardOut {
    fun send(frame: JsonObject)

    fun log(text: String)
}

/** The frames the board sends; built by `Protocol`. */
interface BoardFrames {
    fun changed(seqs: Map<String, Long>, updateRequired: Boolean): JsonObject

    fun dropped(opId: String, code: String): JsonObject

    fun alertShow(alert: BoardAlert): JsonObject

    fun alertCancel(key: String): JsonObject

    fun secretPut(scope: String, deviceId: String, epoch: Int, keyB64: String): JsonObject
}

/**
 * The board in a running sidecar: built when the gateway starts from a stored session (one per
 * admission), with its alert clock, and the place the protocol handler finds it. Keys the host loads
 * before the gateway starts are kept until it does (WD3).
 */
class BoardRuntime(
    private val dataDir: Path,
    private val out: BoardOut,
    private val frames: BoardFrames,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> String = { ZoneId.systemDefault().id },
) {
    @Volatile
    var host: BoardHost? = null
        private set

    @Volatile
    var alerts: AlertClock? = null
        private set

    private var loadedKeys: List<KeptKey>? = null
    private var deviceId: String? = null

    /**
     * The host sent the private keys it keeps (`secret.loaded`), possibly none. Only the keys issued
     * to this device are used: a key kept for another admission (another group, or a device id
     * this PC had before) would decrypt nothing and seal ops nobody else can open.
     */
    @Synchronized
    fun secretsLoaded(keys: List<KeptKey>) {
        loadedKeys = keys
        val current = host ?: return
        current.keys.load(own(keys))
        current.requestSync()
    }

    private fun own(keys: List<KeptKey>): Map<Int, ByteArray> {
        val mine = keys.filter { it.deviceId == deviceId }
        if (mine.size < keys.size) out.log("board: ignored ${keys.size - mine.size} kept key(s) of another device")
        return mine.associate { it.epoch to it.key }
    }

    /** Builds the board on [link] and starts its worker and alert clock in [scope]. */
    @Synchronized
    fun start(
        link: BackendLink,
        householdId: String,
        deviceId: String,
        gatewayUrl: String,
        contentKey: ByteArray,
        devicePrivateKey: ByteArray,
        token: suspend () -> String,
        scope: CoroutineScope,
        alertLoop: Boolean = true,
    ) {
        val boardLink = BoardLink(OkHttpBoardHttp(BackendUrls.httpBase(gatewayUrl), token), send = link::send)
        link.onBoard = boardLink::receive
        val keys = BoardKeys(
            householdKey = contentKey,
            ownDeviceId = deviceId,
            ownPrivateKey = devicePrivateKey,
            trust = BoardTrust(dataDir.resolve(BoardTrust.FILE)),
            vault = { keyScope, epoch, key ->
                out.send(frames.secretPut(keyScope, deviceId, epoch, Base64.getEncoder().encodeToString(key)))
            },
            log = out::log,
        )
        this.deviceId = deviceId
        loadedKeys?.let { keys.load(own(it)) }
        lateinit var clockRef: AlertClock
        val board = BoardHost(
            link = boardLink,
            householdId = householdId,
            deviceId = deviceId,
            keys = keys,
            store = BoardFileStore(dataDir.resolve(BOARD_FILE), log = out::log, clock = clock),
            events = object : BoardEvents {
                override fun changed(seqs: Map<Scope, Long>, updateRequired: Boolean) {
                    out.send(frames.changed(seqs.mapKeys { it.key.wire }, updateRequired))
                    clockRef.poke()
                }

                override fun dropped(opId: String, code: String) {
                    out.send(frames.dropped(opId, code))
                }
            },
            log = out::log,
            clock = clock,
            zone = zone,
        )
        val alertClock = AlertClock(
            host = board,
            sink = object : AlertSink {
                override fun show(alert: BoardAlert) = out.send(frames.alertShow(alert))

                override fun cancel(key: String) = out.send(frames.alertCancel(key))
            },
            log = out::log,
        )
        clockRef = alertClock
        board.attach()
        use(board, alertClock)
        board.run(scope)
        if (alertLoop) alertClock.run(scope)
        scope.launch {
            var wasLive = false
            link.state.collect { state ->
                val live = state is BackendState.Live
                if (live && !wasLive) board.reconnected()
                wasLive = live
            }
        }
    }

    /** Installs a built board; [start] does it, tests call it with a board on a fake server. */
    @Synchronized
    internal fun use(board: BoardHost, alertClock: AlertClock, deviceId: String? = null) {
        host = board
        alerts = alertClock
        if (deviceId != null) this.deviceId = deviceId
    }

    /** A private-scope key the host keeps, with the device it was issued to. */
    class KeptKey(val deviceId: String, val epoch: Int, val key: ByteArray)

    companion object {
        const val BOARD_FILE = "board.json"
    }
}
