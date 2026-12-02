package com.hopa.backend.tools

import com.hopa.backend.ServerConfig
import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.files.client.OkHttpFileHttp
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newHousehold
import com.hopa.backend.harness.seedHousehold
import com.hopa.backend.module
import com.hopa.backend.pairing.PgAuth
import com.hopa.backend.pairing.TokenIssuer
import com.hopa.backend.store.Database
import com.hopa.backend.store.PgBlobStore
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * The file half of the week-3 exit check (plan B6): a 10 MB file travels PC to
 * phone over the real `POST/GET /v1/files` routes and the real Postgres from
 * [PostgresHarness]. The receiver's deciphered sha256 equals the sender's, and a
 * `pg_dump` of the test database contains no plaintext marker: the ciphertext
 * row is the only stored form.
 */
class FileExitRunTest {
    private companion object {
        /** 10 MiB, inside the 25 MiB upload cap. */
        const val FILE_BYTES = 10 * 1024 * 1024

        /** The greppable plaintext marker the dump must not contain. */
        const val MARKER = "HOPA-FILE-MARKER"
    }

    // Lazy so the test instance can be built (and skipped) without touching Docker.
    private val db: Database by lazy { PostgresHarness.appDatabase() }
    private val clock = AtomicLong(System.currentTimeMillis())
    private val auth: PgAuth by lazy { PgAuth(db, clock = clock::get) }
    private val tokens: TokenIssuer by lazy {
        TokenIssuer(db, clock = clock::get, onRevoke = { deviceId, _ -> auth.revoke(deviceId) })
    }
    private val store: PgBlobStore by lazy { PgBlobStore(db) }

    private data class Device(val id: String, val token: String)

    /** One member with a PC and a phone device, each holding a real bearer. */
    private fun seed(): Pair<Device, Device> {
        val household = newHousehold()
        val member = UUID.randomUUID().toString()
        val pc = newDevice()
        val phone = newDevice()
        seedHousehold(db, household, pc, member)
        db.tenant(household) { connection ->
            connection.prepareStatement(
                "insert into devices(id, household_id, member_id, platform, name) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Pixel')",
            ).use {
                it.setString(1, phone)
                it.setString(2, household)
                it.setString(3, member)
                it.executeUpdate()
            }
        }
        return Device(pc, tokens.issueAccess(pc, household, member).token) to
            Device(phone, tokens.issueAccess(phone, household, member).token)
    }

    private fun config() = ServerConfig(
        version = "0.1.0",
        auth = auth,
        blobStore = store,
    )

    /** 10 MB of a repeating ASCII marker, greppable in a plaintext scan. */
    private fun markerBytes(): ByteArray {
        val line = "$MARKER-0123456789\n".toByteArray(Charsets.US_ASCII)
        return ByteArray(FILE_BYTES) { line[it % line.size] }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Docker's server must answer: without it a skip is honest, not a stack trace. */
    private fun dockerAvailable(): Boolean = runCatching {
        val probe = ProcessBuilder("docker", "version", "--format", "{{.Server.Version}}")
            .redirectErrorStream(true)
            .start()
        val finished = probe.waitFor(20, TimeUnit.SECONDS)
        if (!finished) {
            probe.destroyForcibly()
            false
        } else {
            probe.inputStream.readAllBytes()
            probe.exitValue() == 0
        }
    }.getOrDefault(false)

    @Test
    fun `a ten megabyte file round-trips as ciphertext with no plaintext marker in the dump`() {
        assumeTrue(
            dockerAvailable(),
            "no Docker here: the Postgres-backed file exit check is not run in this environment",
        )
        val (pc, phone) = seed()
        val server = embeddedServer(Netty, port = 0) { module(config()) }.start(wait = false)
        try {
            val port = runBlocking { server.engine.resolvedConnectors().first().port }
            val baseUrl = "http://127.0.0.1:$port"

            val plaintext = markerBytes()
            val contentKey = ByteArray(32).also(SecureRandom()::nextBytes)
            val senderHash = sha256Hex(plaintext)
            val sealed = PayloadCipher.seal(contentKey, plaintext)

            runBlocking {
                val pcHttp = OkHttpFileHttp(baseUrl, token = { pc.token })
                val phoneHttp = OkHttpFileHttp(baseUrl, token = { phone.token })

                val upload = pcHttp.postBytes("/v1/files", sealed)
                assertEquals(200, upload.status, "the upload must be accepted: ${upload.body}")
                val id = Json.parseToJsonElement(upload.body).jsonObject["id"]!!.jsonPrimitive.content

                val download = phoneHttp.getBytes("/v1/files/$id")
                assertEquals(200, download.status, "the receiver's download must succeed")

                val opened = PayloadCipher.open(contentKey, download.bytes)
                assertArrayEquals(plaintext, opened, "the receiver's bytes must match the sender's")
                assertEquals(senderHash, sha256Hex(opened), "the receiver's sha256 must equal the sender's")
            }

            val dump = PostgresHarness.dumpDataOnly()
            assertFalse(dump.contains(MARKER), "the plaintext marker \"$MARKER\" appears in the database dump")
            println("file exit run: $FILE_BYTES bytes round-tripped as ciphertext; marker absent from pg_dump")
        } finally {
            server.stop(0, 0)
        }
    }
}
