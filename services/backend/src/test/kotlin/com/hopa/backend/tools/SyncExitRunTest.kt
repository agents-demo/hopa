package com.hopa.backend.tools

import com.hopa.backend.ServerConfig
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newHousehold
import com.hopa.backend.harness.seedHousehold
import com.hopa.backend.harness.seedMember
import com.hopa.backend.module
import com.hopa.backend.pairing.PgAuth
import com.hopa.backend.pairing.TokenIssuer
import com.hopa.backend.store.Database
import com.hopa.backend.store.PgDevices
import com.hopa.backend.store.PgSyncStore
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * The machine-checkable part of plan M7 (issue #32 Phase 2): [SyncExitRun]
 * against the real routes on a loopback socket and the real Postgres schema from
 * [PostgresHarness]. The on-device render leg of the exit check needs a phone and
 * a PC and stays pending in the evidence file.
 *
 * Every timed round asserts the plan's 2 s bound on its own; the shared-machine
 * p50/max line printed here is the number the evidence file quotes.
 */
class SyncExitRunTest {
    /** Rounds per direction and the batch size: the brief's 10 and 20. */
    private companion object {
        const val ROUNDS = 10
        const val BATCH = 20

        /** The plan's clause: one turn each way within two seconds. */
        const val BOUND_MS = 2_000L
    }

    // Lazy so the test instance can be built (and skipped) without touching Docker.
    private val db: Database by lazy { PostgresHarness.appDatabase() }
    private val clock = AtomicLong(System.currentTimeMillis())
    private val auth: PgAuth by lazy { PgAuth(db, clock = clock::get) }
    private val tokens: TokenIssuer by lazy {
        TokenIssuer(db, clock = clock::get, onRevoke = { deviceId, _ -> auth.revoke(deviceId) })
    }

    private data class Household(
        val householdId: String,
        val memberId: String,
        val otherMemberId: String,
        val phone: String,
        val pc: String,
        val other: String,
        val phoneToken: String,
        val pcToken: String,
        val otherToken: String,
    )

    /** A phone and a PC of one member, and a second member's device, each with a real bearer. */
    private fun seed(): Household {
        val household = newHousehold()
        val member = UUID.randomUUID().toString()
        val otherMember = UUID.randomUUID().toString()
        val phone = newDevice()
        val pc = newDevice()
        val other = newDevice()
        seedHousehold(db, household, phone, member)
        db.tenant(household) { connection ->
            connection.prepareStatement(
                "insert into devices(id, household_id, member_id, platform, name) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'windows', 'Studio')",
            ).use {
                it.setString(1, pc)
                it.setString(2, household)
                it.setString(3, member)
                it.executeUpdate()
            }
        }
        seedMember(db, household, otherMember, other)
        return Household(
            householdId = household,
            memberId = member,
            otherMemberId = otherMember,
            phone = phone,
            pc = pc,
            other = other,
            phoneToken = tokens.issueAccess(phone, household, member).token,
            pcToken = tokens.issueAccess(pc, household, member).token,
            otherToken = tokens.issueAccess(other, household, otherMember).token,
        )
    }

    private fun config() = ServerConfig(
        version = "0.1.0",
        auth = auth,
        devices = PgDevices(db),
        tokenIssuer = tokens,
        registry = DeviceRegistry(),
        syncStore = PgSyncStore(db),
    )

    /** Every stored op body of the household, read through the same tenant scope the store uses. */
    private fun storedBodies(household: String): List<ByteArray> =
        db.tenant(household) { connection ->
            connection.prepareStatement("select body from sync_ops where household_id = ?::uuid").use {
                it.setString(1, household)
                it.executeQuery().use { rows ->
                    buildList { while (rows.next()) add(rows.getBytes(1)) }
                }
            }
        }

    private fun holds(haystack: ByteArray, needle: String): Boolean {
        val bytes = needle.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > haystack.size) return false
        outer@ for (start in 0..haystack.size - bytes.size) {
            for (offset in bytes.indices) {
                if (haystack[start + offset] != bytes[offset]) continue@outer
            }
            return true
        }
        return false
    }

    /**
     * Docker's server must answer: without it the container cannot start, and a
     * skip is honest where a stack trace is not. A probe that answers but a
     * container that fails is a real failure, not a skip.
     */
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
    fun `ten sealed rounds each way, ciphertext only, a revoked device refused and a second member isolated`() {
        assumeTrue(
            dockerAvailable(),
            "no Docker here: the Postgres-backed sync exit check is not run in this environment",
        )
        val group = seed()
        val server = embeddedServer(Netty, port = 0) { module(config()) }.start(wait = false)
        try {
            val port = runBlocking { server.engine.resolvedConnectors().first().port }
            val baseUrl = "http://127.0.0.1:$port"

            val report = SyncExitRun.run(
                baseUrl = baseUrl,
                phoneToken = group.phoneToken,
                pcToken = group.pcToken,
                otherToken = group.otherToken,
                rounds = ROUNDS,
            )
            println(report.summary())

            assertEquals(ROUNDS, report.phoneToPcMs.size)
            assertEquals(ROUNDS, report.pcToPhoneMs.size)
            report.phoneToPcMs.forEachIndexed { index, ms ->
                assertTrue(ms <= BOUND_MS, "phone->PC round ${index + 1} took $ms ms, over the ${BOUND_MS} ms bound")
            }
            report.pcToPhoneMs.forEachIndexed { index, ms ->
                assertTrue(ms <= BOUND_MS, "PC->phone round ${index + 1} took $ms ms, over the ${BOUND_MS} ms bound")
            }
            assertTrue(report.ciphertextOnly, "a stored body held plaintext")
            assertTrue(report.revokedRefused, "the revoked device's push was not refused with 401, or it wrote a row")
            assertTrue(report.otherMemberIsolated, "the second member pulled the first member's ops")

            // Twenty ops in one request and one pull: the batch carries the same
            // bound as one turn, and no per-op request hides in it.
            val batch = SyncExitRun.pushBatch(baseUrl, group.phoneToken, group.pcToken, ops = BATCH)
            println(
                "sync exit run batch: ops=${batch.pushed} accepted=${batch.accepted} " +
                    "page=${batch.pageOps} hasMore=${batch.hasMore} ms=${batch.ms}",
            )
            assertEquals(BATCH, batch.accepted, "one push must ack all $BATCH ops")
            assertEquals(BATCH, batch.pageOps, "one pull must carry all $BATCH ops")
            assertFalse(batch.hasMore, "the batch must fit one page")
            assertTrue(batch.ms <= BOUND_MS, "the batch of $BATCH ops took ${batch.ms} ms, over the ${BOUND_MS} ms bound")

            // The schema, not the wire: every accepted op is stored once, and no
            // stored body holds the plaintext that produced it.
            val bodies = storedBodies(group.householdId)
            assertEquals(
                ROUNDS * 2 + BATCH,
                bodies.size,
                "the store must hold exactly the accepted ops: the refused push wrote no row",
            )
            assertTrue(
                bodies.none { holds(it, SyncExitRun.MARKER) },
                "the plaintext marker \"${SyncExitRun.MARKER}\" appears in sync_ops.body",
            )
        } finally {
            server.stop(0, 0)
        }
    }
}
