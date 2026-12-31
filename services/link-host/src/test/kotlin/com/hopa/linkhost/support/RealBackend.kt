package com.hopa.linkhost.support

import com.hopa.backend.ServerConfig
import com.hopa.backend.accounts.AccountService
import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.identity.AuthMode
import com.hopa.backend.identity.DmAssertionVerifier
import com.hopa.backend.identity.ExchangeService
import com.hopa.backend.log.EventLog
import com.hopa.backend.module
import com.hopa.backend.pairing.ExchangeClient
import com.hopa.backend.pairing.PgAuth
import com.hopa.backend.pairing.TokenIssuer
import com.hopa.backend.pairing.X25519Keys
import com.hopa.backend.personal.PgPersonalKeyStore
import com.hopa.backend.store.Database
import com.hopa.backend.store.PgDevices
import com.hopa.backend.store.PgTaskStore
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.net.ServerSocket
import java.net.Socket
import java.time.Instant
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

data class PhoneAccount(
    val accountId: String,
    val groupId: String,
    val deviceId: String,
    val name: String,
    val accessToken: String,
    val refreshToken: String,
    val privateKey: ByteArray,
    val publicKey: ByteArray,
    val contentKey: ByteArray,
)

private val PHONE_COUNTER = AtomicInteger(0)

/** The real backend service (all routes including the gateway) on a loopback TCP port. */
class RealBackend : AutoCloseable {
    val db: Database = PostgresHarness.appDatabase()
    val signer = DmTestSigner()
    val port: Int = ServerSocket(0).use { it.localPort }
    val baseUrl: String = "http://127.0.0.1:$port"
    val wsGatewayUrl: String = "ws://127.0.0.1:$port/v1/gateway"
    private val stopEngine: () -> Unit

    init {
        val clock = { System.currentTimeMillis() }
        val registry = DeviceRegistry()
        val tokens = TokenIssuer(db, clock)
        val accounts = AccountService(db, tokens, clock = clock)
        val verifier = DmAssertionVerifier(
            issuer = signer.issuer,
            keys = signer.jwks,
            clock = { Instant.ofEpochMilli(clock()) },
            log = EventLog.None,
        )
        val exchange = ExchangeService(db, accounts, verifier, clock = clock, perMinute = 10_000)
        val config = ServerConfig(
            version = "0.1.0",
            auth = PgAuth(db, clock = clock),
            authMode = AuthMode.DIGITALMATE,
            accounts = accounts,
            exchange = exchange,
            tokenIssuer = tokens,
            registry = registry,
            tasks = PgTaskStore(db, clock),
            personalKeys = PgPersonalKeyStore(db),
            devices = PgDevices(db),
            log = EventLog.None,
        )
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { module(config) }.start(wait = false)
        stopEngine = { engine.stop(100, 1_000) }
        awaitListening()
    }

    private fun awaitListening() {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            try {
                Socket("127.0.0.1", port).use { return }
            } catch (_: Exception) {
                Thread.sleep(20)
            }
        }
        error("backend did not start listening on $port")
    }

    suspend fun createPhone(
        subject: String,
        name: String = "Pixel 8",
        contentKey: ByteArray = KeyWrap.generateContentKey(),
    ): PhoneAccount {
        val privateKey = X25519Keys.generatePrivateKey()
        val publicKey = X25519Keys.publicKeyBytes(privateKey)
        val selfWrap = KeyWrap.wrapForDevice(contentKey, publicKey, privateKey)
        val account = ExchangeClient(baseUrl).exchange(
            assertion = signer.liveAssertion(subject),
            platform = "android",
            name = name,
            publicKey = base64Url(publicKey),
            alg = "x25519",
            selfWrappedKey = base64Url(selfWrap),
        )
        return PhoneAccount(
            accountId = account.accountId,
            groupId = account.groupId,
            deviceId = account.deviceId,
            name = name,
            accessToken = account.accessToken,
            refreshToken = account.refreshToken,
            privateKey = privateKey,
            publicKey = publicKey,
            contentKey = contentKey,
        )
    }

    fun devicePublicKey(deviceId: String): ByteArray = adminDb().read { connection ->
        connection.prepareStatement("select public_key from devices where id = ?::uuid").use { statement ->
            statement.setString(1, deviceId)
            statement.executeQuery().use { rows ->
                check(rows.next()) { "device $deviceId not found" }
                rows.getBytes(1) ?: error("device $deviceId has no public key")
            }
        }
    }

    fun taskCountForOperation(operationId: String): Int = adminDb().read { connection ->
        connection.prepareStatement("select count(*) from tasks where message_id = ?::uuid").use { statement ->
            statement.setString(1, operationId)
            statement.executeQuery().use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }
    }

    fun taskIdForOperation(operationId: String): String = adminDb().read { connection ->
        connection.prepareStatement("select id::text from tasks where message_id = ?::uuid").use { statement ->
            statement.setString(1, operationId)
            statement.executeQuery().use { rows ->
                check(rows.next()) { "task for $operationId not found" }
                rows.getString(1)
            }
        }
    }

    fun taskBodyText(operationId: String): String = adminDb().read { connection ->
        connection.prepareStatement(
            "select convert_from(body, 'UTF8') from tasks where message_id = ?::uuid",
        ).use { statement ->
            statement.setString(1, operationId)
            statement.executeQuery().use { rows ->
                check(rows.next()) { "task for $operationId not found" }
                rows.getString(1)
            }
        }
    }

    fun taskState(taskId: String): String = adminDb().read { connection ->
        connection.prepareStatement("select state from tasks where id = ?::uuid").use { statement ->
            statement.setString(1, taskId)
            statement.executeQuery().use { rows ->
                check(rows.next()) { "task $taskId not found" }
                rows.getString(1)
            }
        }
    }

    fun deviceCount(groupId: String): Int = adminDb().read { connection ->
        connection.prepareStatement("select count(*) from devices where group_id = ?::uuid").use { statement ->
            statement.setString(1, groupId)
            statement.executeQuery().use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }
    }

    private fun adminDb(): Database = PostgresHarness.adminDatabase()

    override fun close() {
        stopEngine()
    }

    companion object {
        fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
