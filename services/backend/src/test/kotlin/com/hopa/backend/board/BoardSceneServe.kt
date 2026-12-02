package com.hopa.backend.board

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardHouseholds.HOLDER
import com.hopa.backend.board.client.KeyFingerprint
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
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/**
 * Not a test: a local backend for the owner's Scene 1 run with the Windows UI (family W2.5), started
 * by `tools/scripts/board-scene-local.ps1`. It serves the real routes and gateway on 127.0.0.1 with
 * Postgres (Testcontainers), seeds a group of two holders of `board.private` through the harness
 * ("Mom" with a headless device, "Dad" with this PC), and writes into `HOPA_SCENE_DIR`:
 *
 *  - `pc/backend-session.json` and `mom/backend-session.json`: each device's session, as admission
 *    would store it (test tokens, a fresh household key, fresh X25519 keys);
 *  - `mom/board-trust.json`: Mom's device trusts the PC's key, as if she had compared codes, so it
 *    wraps the parents' key for the PC; the PC still has to compare Mom's code on its key page;
 *  - `scene.json`: the port, member ids and Mom's code; written last, so it means "ready".
 *
 * It serves until `stop` appears in the directory, or for three hours. Runs only when
 * `HOPA_SCENE_DIR` is set; nothing here touches a real household.
 */
@EnabledIfEnvironmentVariable(named = "HOPA_SCENE_DIR", matches = ".+")
class BoardSceneServe {
    private val db = PostgresHarness.appDatabase()

    private fun session(dir: Path, device: DeviceIdentity, port: Int, householdKey: ByteArray, privateKey: ByteArray) {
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
    }

    @Test
    fun `serve a local board for the owner's scene run`() {
        val root = Path.of(System.getenv("HOPA_SCENE_DIR"))
        Files.createDirectories(root)
        val (mom, dad) = BoardHouseholds.seed(listOf(HOLDER, HOLDER))
        BoardHouseholds.linkAccount(mom)
        BoardHouseholds.linkAccount(dad)
        BoardHouseholds.rename(mom, "Mom")
        BoardHouseholds.rename(dad, "Dad")
        val momKey = X25519Keys.generatePrivateKey()
        val pcKey = X25519Keys.generatePrivateKey()
        BoardHouseholds.setPublicKey(mom, X25519Keys.publicKeyBytes(momKey))
        BoardHouseholds.setPublicKey(dad, X25519Keys.publicKeyBytes(pcKey))

        val config = ServerConfig(
            version = "0.1.0",
            auth = MapAuth(listOf(mom, dad).associateBy { "tok-${it.deviceId}" }),
            devices = PgDevices(db),
            boardStore = PgBoardStore(db),
            members = PgMemberStore(db),
        )
        val port = System.getenv("HOPA_SCENE_PORT")?.toIntOrNull() ?: DEFAULT_PORT
        val server = embeddedServer(Netty, port = port, host = "127.0.0.1") { module(config) }.start(wait = false)
        try {
            val householdKey = KeyWrap.generateContentKey()
            session(root.resolve("pc"), dad, port, householdKey, pcKey)
            session(root.resolve("mom"), mom, port, householdKey, momKey)
            Files.writeString(
                root.resolve("mom").resolve("board-trust.json"),
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("deviceId", dad.deviceId)
                            put("publicKeyB64", Base64.getEncoder().encodeToString(X25519Keys.publicKeyBytes(pcKey)))
                            put("how", "compared")
                        },
                    )
                }.toString(),
            )
            Files.writeString(
                root.resolve("scene.json"),
                buildJsonObject {
                    put("port", port)
                    put("momMemberId", mom.memberId)
                    put("dadMemberId", dad.memberId)
                    put("momFingerprint", KeyFingerprint.of(X25519Keys.publicKeyBytes(momKey)))
                    put("pcFingerprint", KeyFingerprint.of(X25519Keys.publicKeyBytes(pcKey)))
                }.toString(),
            )
            val stop = root.resolve("stop")
            val deadline = System.currentTimeMillis() + SERVE_MS
            while (!Files.exists(stop) && System.currentTimeMillis() < deadline) Thread.sleep(POLL_MS)
        } finally {
            server.stop(0, 0)
        }
    }

    private companion object {
        const val DEFAULT_PORT = 8787
        const val SERVE_MS = 3 * 60 * 60 * 1000L
        const val POLL_MS = 500L
    }
}
