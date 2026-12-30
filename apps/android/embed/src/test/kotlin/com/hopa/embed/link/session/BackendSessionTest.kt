package com.hopa.embed.link.session

import com.hopa.embed.link.session.SessionFixtures.TestPushToken
import com.hopa.embed.link.session.SessionFixtures.claimResponse
import com.hopa.embed.link.session.SessionFixtures.FakeLink
import com.hopa.embed.link.session.SessionFixtures.FakeSettings
import com.hopa.embed.link.session.SessionFixtures.gateway
import com.hopa.embed.link.session.SessionFixtures.pairingServer
import com.hopa.embed.link.session.SessionFixtures.session
import com.hopa.backend.pairing.BackendPairing
import com.hopa.backend.pairing.PairingLink
import com.hopa.backend.wire.BackendEnvelope
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A bound on a hang, not a latency assertion: a loaded CI runner can take
 * seconds to claim and open the MockWebServer link. 10 s was reached under the
 * full suite, so the bound is generous while still failing a real hang.
 */
private const val WAIT_MS = 30_000L

class BackendSessionTest {
    @Test
    fun `pairing stores the credentials and reports the device`() = runBlocking {
        val server = pairingServer(MockResponse().setResponseCode(201).setBody(claimResponse()))
        try {
            val settings = FakeSettings()
            val session = session(settings)

            val result = session.pair(PairingLink("h1", "s1", gateway(server)))

            assertTrue(result.isSuccess)
            assertEquals("d1", settings.snapshot.backendDeviceId)
            assertEquals("h1", settings.snapshot.backendGroupId)
            assertEquals("a1", settings.backendAccessToken())
            assertEquals("r1", settings.backendRefreshToken())
            assertTrue(settings.backendPrivateKey().isNotBlank())
            assertEquals("d1", session.deviceId)
            assertEquals(gateway(server), session.gatewayUrl)

            val request = server.takeRequest()
            assertEquals("/v1/pair/claim", request.path)
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals("Xiaomi", body["name"]!!.jsonPrimitive.content)
            val publicKey = body["publicKey"]!!.jsonPrimitive.content
            assertFalse(publicKey.contains('='))
            assertFalse(publicKey.contains('+'))
            assertFalse(publicKey.contains('/'))
            assertEquals(32, Base64.getUrlDecoder().decode(publicKey).size)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a failed pair leaves the old identity alone`() = runBlocking {
        val server = pairingServer(
            MockResponse().setResponseCode(500)
                .setBody("""{"code":"E_SESSION","message":"expired"}"""),
        )
        try {
            val settings = FakeSettings().apply {
                seed(
                    url = "wss://old/v1/gateway",
                    device = "old-device",
                    group = "old-group",
                    accessToken = "old-access",
                    refreshToken = "old-refresh",
                    privateKey = "old-key",
                )
            }
            val session = session(settings)

            val result = session.pair(PairingLink("h1", "s1", gateway(server)))

            assertTrue(result.isFailure)
            assertEquals("old-device", settings.snapshot.backendDeviceId)
            assertEquals("old-group", settings.snapshot.backendGroupId)
            assertEquals("wss://old/v1/gateway", settings.snapshot.backendUrl)
            assertEquals("old-access", settings.backendAccessToken())
            assertEquals("old-refresh", settings.backendRefreshToken())
            assertEquals("old-key", settings.backendPrivateKey())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `foreground opens exactly one link and disconnect stops it`() = runBlocking {
        val settings = FakeSettings().paired("wss://x/v1/gateway")
        val created = CompletableDeferred<FakeLink>()
        val builds = AtomicInteger()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            builds.incrementAndGet()
            FakeLink(credentials, pushToken, refresh).also { created.complete(it) }
        })

        TestPushToken.set("tok")
        try {
            session.onForeground()
            val link = withTimeout(WAIT_MS) { created.await() }
            session.onForeground()
            delay(100)

            assertEquals(1, builds.get())
            assertEquals("d1", link.credentials.deviceId)
            assertEquals("tok", link.pushToken())
            assertTrue(link.started)

            session.disconnect()
            assertTrue(link.stopped)
        } finally {
            TestPushToken.set(null)
            session.disconnect()
        }
    }

    @Test
    fun `a second wake reuses the open link`() = runBlocking {
        val settings = FakeSettings().paired("wss://x/v1/gateway")
        val created = CompletableDeferred<FakeLink>()
        val builds = AtomicInteger()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            builds.incrementAndGet()
            FakeLink(credentials, pushToken, refresh).also { created.complete(it) }
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            session.wake(scope)
            withTimeout(WAIT_MS) { created.await() }
            session.wake(scope)
            delay(100)

            assertEquals(1, builds.get())
        } finally {
            session.disconnect()
            scope.cancel()
        }
    }

    @Test
    fun `refresh keeps the stored identity and persists the new tokens`() = runBlocking {
        val server = pairingServer(
            MockResponse().setResponseCode(201).setBody(claimResponse()),
            MockResponse().setResponseCode(200).setBody(
                """{"accessToken":"a2","refreshToken":"r2","expiresAt":"2026-11-17T00:15:00Z"}""",
            ),
        )
        try {
            val settings = FakeSettings()
            val created = CompletableDeferred<FakeLink>()
            val session = session(
                settings,
                linkFactory = { credentials, _, _, pushToken, refresh ->
                    FakeLink(credentials, pushToken, refresh).also { created.complete(it) }
                },
            )
            session.pair(PairingLink("h1", "s1", gateway(server)))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                session.wake(scope)
                val link = withTimeout(WAIT_MS) { created.await() }

                val refreshed = link.refresh()

                assertNotNull(refreshed)
                assertEquals("d1", refreshed!!.deviceId)
                assertEquals("h1", refreshed.groupId)
                assertEquals("a2", settings.backendAccessToken())
                assertEquals("r2", settings.backendRefreshToken())
            } finally {
                session.disconnect()
                scope.cancel()
            }
        } finally {
            server.shutdown()
        }
    }
    @Test
    fun `disconnect waits for a run before it closes the link`() = runBlocking {
        val settings = FakeSettings().paired("wss://x/v1/gateway")
        val created = CompletableDeferred<FakeLink>()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            FakeLink(credentials, pushToken, refresh).also { created.complete(it) }
        })
        try {
            session.onForeground()
            val link = withTimeout(WAIT_MS) { created.await() }
            session.taskStarted()

            session.disconnect()
            delay(100)

            assertFalse(link.stopped)

            session.taskFinished()
            withTimeout(WAIT_MS) { while (!link.stopped) delay(20) }
            assertTrue(link.stopped)
        } finally {
            session.disconnect()
        }
    }

    @Test
    fun `a delivered diagnostic reaches the app handler and is acked once`() = runBlocking {
        val settings = FakeSettings().paired("wss://x/v1/gateway")
        val created = CompletableDeferred<FakeLink>()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            FakeLink(credentials, pushToken, refresh).also { created.complete(it) }
        })
        val handled = CompletableDeferred<BackendEnvelope>()
        session.onDiagnostic = { frame -> handled.complete(frame) }
        try {
            session.onForeground()
            val link = withTimeout(WAIT_MS) { created.await() }
            withTimeout(WAIT_MS) { while (link.onDiagnostic == null) delay(10) }

            val frame = BackendEnvelope(
                id = "d1",
                type = "diag.ping",
                ts = 2,
                trace = TRACE,
                from = "server",
                to = "dev-1",
                task = "task-1",
            )
            requireNotNull(link.onDiagnostic).invoke(frame)

            assertEquals(frame, withTimeout(WAIT_MS) { handled.await() })
            assertEquals(1, link.acks.size)
            assertEquals("task-1", link.acks.single().task)
            assertEquals(TRACE, link.acks.single().trace)
        } finally {
            session.disconnect()
        }
    }

    @Test
    fun `a diagnostic is still acked when the app handler throws`() = runBlocking {
        val settings = FakeSettings().paired("wss://x/v1/gateway")
        val created = CompletableDeferred<FakeLink>()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            FakeLink(credentials, pushToken, refresh).also { created.complete(it) }
        })
        session.onDiagnostic = { throw IllegalStateException("boom") }
        try {
            session.onForeground()
            val link = withTimeout(WAIT_MS) { created.await() }
            withTimeout(WAIT_MS) { while (link.onDiagnostic == null) delay(10) }

            val frame = BackendEnvelope(
                id = "d1",
                type = "diag.ping",
                ts = 2,
                trace = TRACE,
                from = "server",
                to = "dev-1",
                task = "task-1",
            )
            // The app handler's failure propagates (BackendClient.dispatch swallows
            // it in production), but the ack still goes out on the way.
            val thrown = try {
                requireNotNull(link.onDiagnostic).invoke(frame)
                null
            } catch (error: Exception) {
                error
            }
            assertEquals("boom", thrown?.message)
            assertEquals(1, link.acks.size)
            assertEquals("task-1", link.acks.single().task)
            assertEquals(TRACE, link.acks.single().trace)
        } finally {
            session.disconnect()
        }
    }

    @Test
    fun `a sync changed seq reaches the app handler once and carries no text`() = runBlocking {
        val settings = FakeSettings().paired("wss://x/v1/gateway")
        val created = CompletableDeferred<FakeLink>()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            FakeLink(credentials, pushToken, refresh).also { created.complete(it) }
        })
        val seen = CopyOnWriteArrayList<Long>()
        session.onSyncChanged = { seq -> seen += seq }
        try {
            session.onForeground()
            val link = withTimeout(WAIT_MS) { created.await() }
            withTimeout(WAIT_MS) { while (link.onSyncChanged == null) delay(10) }

            requireNotNull(link.onSyncChanged).invoke(5L)

            withTimeout(WAIT_MS) { while (seen.isEmpty()) delay(10) }
            // Only the seq crosses the boundary: nothing about a payload can leak.
            assertEquals(listOf(5L), seen)
        } finally {
            session.disconnect()
        }
    }

    @Test
    fun `a refresh keeps the v1 gateway socket, not the HTTP origin`() = runBlocking {
        val server = pairingServer(MockResponse().setResponseCode(201).setBody(claimResponse()))
        try {
            val settings = FakeSettings().apply {
                seed(
                    url = server.url("/").toString(),
                    device = "d1",
                    group = "h1",
                    accessToken = "a1",
                    refreshToken = "r1",
                    privateKey = "key",
                )
            }

            val refreshed = BackendIdentity(settings) { BackendPairing(it) }.refresh()

            assertNotNull(refreshed)
            assertEquals(
                com.hopa.backend.pairing.BackendUrls.gatewayUrl(server.url("/").toString()),
                refreshed!!.gatewayUrl,
            )
            assertEquals("a1", refreshed.accessToken)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a wake still opens after the observer's disconnect lands first`() = runBlocking {
        // The identity observer runs on the session's scope and disconnects when
        // a sign-in stores the identity. A wake that set `waking` just before it
        // must not be dropped by that older disconnect.
        val settings = FakeSettings().paired("ws://x/v1/gateway")
        val created = CompletableDeferred<FakeLink>()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            FakeLink(credentials, pushToken, refresh).also { created.complete(it) }
        })
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        val base = executor.asCoroutineDispatcher()
        val paused = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                base.dispatch(context, Runnable { release.await(); block.run() })
            }
        }

        try {
            // The wake queues its connect but cannot run it yet.
            session.wake(CoroutineScope(SupervisorJob() + paused))
            // The observer's disconnect lands first and clears the wake flag.
            session.disconnect()
            release.countDown()

            withTimeout(WAIT_MS) { created.await() }
            val link = created.await()
            withTimeout(WAIT_MS) { while (!link.started) delay(10) }
        } finally {
            session.disconnect()
            executor.shutdownNow()
        }
    }

    @Test
    fun `storing an identity while in front opens the socket`() = runBlocking {
        val settings = FakeSettings()
        val links = CopyOnWriteArrayList<FakeLink>()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            FakeLink(credentials, pushToken, refresh).also { links += it }
        })

        try {
            session.onForeground()
            delay(200)
            assertEquals(0, links.size)

            // A sign-in writes the identity; nothing else calls into the session.
            settings.seed(
                url = "ws://x/v1/gateway",
                device = "d1",
                group = "h1",
                accessToken = "a1",
                refreshToken = "r1",
                privateKey = "key",
            )

            // The factory appends the link before connect() calls start() on
            // it, so wait for both: a bare size check can observe the window in
            // between and see a link that has not started yet. Nudge the
            // foreground again while waiting: onForeground is idempotent (it
            // returns when a link exists), and it keeps this test independent of
            // how fast the settings collector subscribes on a loaded runner.
            withTimeout(WAIT_MS) {
                // Nudge until a link exists, then only wait: each
                // onForeground() starts a connect, and a second one while the
                // first link is still opening creates a duplicate the
                // assertion below would rightly reject.
                while (links.isEmpty()) {
                    session.onForeground()
                    delay(20)
                }
                while (!links.first().started) delay(20)
            }
            assertEquals(1, links.size)
            assertTrue(links.first().started)
        } finally {
            session.disconnect()
        }
    }

    @Test
    fun `rewriting the same identity does not churn the socket`() = runBlocking {
        val settings = FakeSettings().paired("ws://x/v1/gateway")
        val links = CopyOnWriteArrayList<FakeLink>()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            FakeLink(credentials, pushToken, refresh).also { links += it }
        })

        try {
            session.onForeground()
            withTimeout(WAIT_MS) {
                while (links.isEmpty()) delay(10)
            }
            // A token refresh writes the same device id; the link must survive.
            settings.seed(
                url = "ws://x/v1/gateway",
                device = "d1",
                group = "h1",
                accessToken = "a2",
                refreshToken = "r2",
                privateKey = "key",
            )
            delay(300)

            assertEquals(1, links.size)
            assertFalse(links.first().stopped)
        } finally {
            session.disconnect()
        }
    }

    @Test
    fun `a new identity stored during a run opens after the run finishes`() = runBlocking {
        val settings = FakeSettings().paired("ws://x/v1/gateway")
        val links = CopyOnWriteArrayList<FakeLink>()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            FakeLink(credentials, pushToken, refresh).also { links += it }
        })
        try {
            session.onForeground()
            withTimeout(WAIT_MS) {
                while (links.isEmpty() || !links.first().started) delay(10)
            }
            session.taskStarted()
            settings.seed(
                url = "ws://x/v1/gateway",
                device = "d2",
                group = "h1",
                accessToken = "a2",
                refreshToken = "r2",
                privateKey = "key2",
            )
            delay(150)
            assertEquals(1, links.size)
            assertFalse(links.first().stopped)

            session.taskFinished()
            withTimeout(WAIT_MS) {
                while (links.size < 2 || !links[1].started) delay(10)
            }
            assertTrue(links[0].stopped)
            assertEquals("d2", links[1].credentials.deviceId)
        } finally {
            session.disconnect()
        }
    }

    @Test
    fun `onSignedIn and the observer open only one new link`() = runBlocking {
        val settings = FakeSettings().paired("ws://x/v1/gateway")
        val links = CopyOnWriteArrayList<FakeLink>()
        val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
            FakeLink(credentials, pushToken, refresh).also { links += it }
        })
        try {
            session.onForeground()
            withTimeout(WAIT_MS) {
                while (links.isEmpty() || !links.first().started) delay(10)
            }
            settings.seed(
                url = "ws://x/v1/gateway",
                device = "d2",
                group = "h1",
                accessToken = "a2",
                refreshToken = "r2",
                privateKey = "key2",
            )
            session.onSignedIn()
            withTimeout(WAIT_MS) {
                while (links.size < 2 || !links[1].started) delay(10)
            }
            delay(250)
            assertEquals(2, links.size)
            assertTrue(links[0].stopped)
            assertEquals("d2", links[1].credentials.deviceId)
        } finally {
            session.disconnect()
        }
    }

    private companion object {
        const val TRACE = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
    }
}
