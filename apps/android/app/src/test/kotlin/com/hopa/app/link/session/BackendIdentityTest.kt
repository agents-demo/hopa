package com.hopa.app.link.session

import com.hopa.app.link.session.SessionFixtures.FakeSettings
import com.hopa.app.link.session.SessionFixtures.gateway
import com.hopa.app.link.session.SessionFixtures.pairingServer
import com.hopa.backend.pairing.BackendPairing
import com.hopa.backend.pairing.BackendPairingFailure
import com.hopa.backend.pairing.PairingLink
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BackendIdentityTest {
    @Test
    fun `a re-pair into another household clears the old cursor and titles`() = runBlocking {
        val server = pairingServer(
            MockResponse().setResponseCode(200).setBody(
                """{"deviceId":"d2","householdId":"h2","accessToken":"a2","refreshToken":"r2",
                   "expiresAt":"2026-11-17T00:15:00Z"}""".trimIndent(),
            ),
        )
        try {
            val settings = FakeSettings().paired(gateway(server))
            // What the old household left behind.
            settings.update {
                it.copy(
                    backendSyncSeq = 9,
                    backendSyncHouseholdId = "h1",
                    backendSyncDeviceId = "d1",
                    backendSyncedTitles = """{"c-1":"Trip"}""",
                    backendSyncedTitlesHouseholdId = "h1",
                    backendCredentialEpoch = 5,
                )
            }
            val identity = BackendIdentity(settings) { BackendPairing(it) }
            val link = PairingLink(householdId = "h2", session = "s1", gatewayUrl = gateway(server))

            identity.claim(link, "Xiaomi", pushToken = null)

            assertEquals("h2", settings.snapshot.backendHouseholdId)
            assertEquals(0L, settings.snapshot.backendSyncSeq)
            assertEquals("", settings.snapshot.backendSyncHouseholdId)
            assertEquals("", settings.snapshot.backendSyncDeviceId)
            assertEquals("", settings.snapshot.backendSyncedTitles)
            assertEquals("", settings.snapshot.backendSyncedTitlesHouseholdId)
            // The new credential tuple is marked as new.
            assertEquals(6L, settings.snapshot.backendCredentialEpoch)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a re-pair into the same household keeps the cursor`() = runBlocking {
        val server = pairingServer(
            MockResponse().setResponseCode(200).setBody(
                """{"deviceId":"d1","householdId":"h1","accessToken":"a2","refreshToken":"r2",
                   "expiresAt":"2026-11-17T00:15:00Z"}""".trimIndent(),
            ),
        )
        try {
            val settings = FakeSettings().paired(gateway(server))
            settings.update {
                it.copy(
                    backendSyncSeq = 4,
                    backendSyncHouseholdId = "h1",
                    backendSyncDeviceId = "d1",
                    backendSyncedTitles = """{"c-1":"Trip"}""",
                    backendSyncedTitlesHouseholdId = "h1",
                    backendCredentialEpoch = 5,
                )
            }
            val identity = BackendIdentity(settings) { BackendPairing(it) }
            val link = PairingLink(householdId = "h1", session = "s1", gatewayUrl = gateway(server))

            identity.claim(link, "Xiaomi", pushToken = null)

            assertEquals(4L, settings.snapshot.backendSyncSeq)
            assertEquals("h1", settings.snapshot.backendSyncHouseholdId)
            assertEquals("""{"c-1":"Trip"}""", settings.snapshot.backendSyncedTitles)
            // A new device credential is a new tuple even in the same household.
            assertEquals(6L, settings.snapshot.backendCredentialEpoch)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a cancelled refresh still persists the rotated pair`() = runBlocking {
        val server = pairingServer(
            MockResponse().setResponseCode(200)
                .setBody("""{"accessToken":"a2","refreshToken":"r2","expiresAt":"2026-11-17T00:15:00Z"}""")
                .setBodyDelay(300, TimeUnit.MILLISECONDS),
        )
        try {
            val settings = FakeSettings().paired(gateway(server))
            val identity = BackendIdentity(settings) { BackendPairing(it) }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

            val job = scope.launch { identity.refresh() }
            // Wait until the POST has reached the server, so the cancel lands
            // while the rotated pair is in flight, not before the request.
            assertTrue(server.takeRequest(2, TimeUnit.SECONDS) != null)
            job.cancelAndJoin()

            withTimeout(2_000) { while (settings.backendAccessToken() != "a2") delay(20) }
            assertEquals("a2", settings.backendAccessToken())
            assertEquals("r2", settings.backendRefreshToken())
            assertEquals("d1", settings.snapshot.backendDeviceId)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `an unreachable refresh keeps the stored identity`() = runBlocking {
        val server = pairingServer(
            MockResponse().setResponseCode(503)
                .setBody("""{"code":"E_UNAVAILABLE","message":"try later"}"""),
        )
        try {
            val settings = FakeSettings().paired(gateway(server))
            val identity = BackendIdentity(settings) { BackendPairing(it) }

            val result = runCatching { identity.refresh() }

            assertTrue(result.exceptionOrNull() is BackendPairingFailure.Unavailable)
            assertEquals("a1", settings.backendAccessToken())
            assertEquals("r1", settings.backendRefreshToken())
            assertEquals("d1", settings.snapshot.backendDeviceId)
            assertEquals("h1", settings.snapshot.backendHouseholdId)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a refused refresh asks for pairing but keeps the tokens`() = runBlocking {
        val server = pairingServer(
            MockResponse().setResponseCode(401)
                .setBody("""{"code":"E_AUTH","message":"expired"}"""),
        )
        try {
            val settings = FakeSettings().paired(gateway(server))
            val identity = BackendIdentity(settings) { BackendPairing(it) }

            val refreshed = identity.refresh()

            assertEquals(null, refreshed)
            assertEquals("a1", settings.backendAccessToken())
            assertEquals("r1", settings.backendRefreshToken())
        } finally {
            server.shutdown()
        }
    }
}
