package com.hopa.sidecar.board

import com.hopa.backend.board.client.BoardLink
import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.pairing.X25519Keys
import com.hopa.board.model.Permissions
import com.hopa.board.model.Scope
import java.nio.file.Path

/** One PC's board against a [FakeBoardServer]: its link, keys, store and captured events and logs. */
internal class BoardRig(
    val server: FakeBoardServer,
    val dir: Path,
    val device: String = BoardKit.PC,
    val groupKey: ByteArray = GROUP_KEY,
    val privateKey: ByteArray = X25519Keys.generatePrivateKey(),
    ackTimeoutMs: Long = 2_000,
    var now: Long = 1_795_939_200_000, // 2026-11-29T08:00:00Z
    private val idPrefix: String = "pc",
) {
    val publicKey: ByteArray get() = X25519Keys.publicKeyBytes(privateKey)
    val logs = mutableListOf<String>()
    val changes = mutableListOf<Pair<Map<Scope, Long>, Boolean>>()
    val dropped = mutableListOf<Pair<String, String>>()
    val vault = mutableMapOf<Int, ByteArray>()
    val trust = BoardTrust(dir.resolve(BoardTrust.FILE))
    private var ids = 0

    lateinit var link: BoardLink
    val keys = BoardKeys(groupKey, device, privateKey, trust, { _, epoch, key -> vault[epoch] = key.copyOf() }, { logs += it })
    val host: BoardHost

    init {
        link = BoardLink(
            server.http(device),
            send = server.sender(device) { link },
            clock = { now },
            ackTimeoutMs = ackTimeoutMs,
            groupId = BoardKit.GROUP,
        )
        host = BoardHost(
            link = link,
            groupId = BoardKit.GROUP,
            deviceId = device,
            keys = keys,
            store = BoardFileStore(dir.resolve("board.json"), log = { logs += it }, clock = { now }),
            events = object : BoardEvents {
                override fun changed(seqs: Map<Scope, Long>, updateRequired: Boolean) {
                    changes += seqs to updateRequired
                }

                override fun dropped(opId: String, code: String) {
                    dropped += opId to code
                }
            },
            log = { logs += it },
            clock = { now },
            newId = { "$idPrefix-${++ids}" },
            zone = { BoardKit.ZONE },
        )
        host.attach()
    }

    suspend fun view() = host.withBoard { engine, _ -> engine.view }!!

    suspend fun items(scope: Scope = Scope.SHARED) = view().partition(scope)?.items.orEmpty()

    suspend fun outbox() = host.withBoard { engine, _ -> engine.outbox() }!!

    companion object {
        val GROUP_KEY: ByteArray = KeyWrap.generateContentKey()

        /** A server with the kit's two members, the PC (member A or [pcMember]) and member A's phone. */
        fun server(pcMember: String = BoardKit.HOLDER): FakeBoardServer = FakeBoardServer().apply {
            members += FakeBoardServer.FakeMember(BoardKit.HOLDER, "A", listOf(Permissions.BOARD_PRIVATE))
            members += FakeBoardServer.FakeMember(BoardKit.OTHER, "B", emptyList())
            devices += FakeBoardServer.Device(BoardKit.PC, pcMember)
            devices += FakeBoardServer.Device(BoardKit.PHONE, BoardKit.HOLDER)
        }
    }
}
