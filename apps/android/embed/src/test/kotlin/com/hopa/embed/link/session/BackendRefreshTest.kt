package com.hopa.embed.link.session

import com.hopa.backend.pairing.BackendCredentials
import com.hopa.embed.link.session.SessionFixtures.FakeLink
import com.hopa.embed.link.session.SessionFixtures.FakeSettings
import com.hopa.embed.link.session.SessionFixtures.session
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

class BackendRefreshTest {
    @Test
    fun `concurrent link and poll refreshes rotate the token once`() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val refreshRequests = AtomicInteger()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "POST" && request.path == "/v1/token/refresh") {
                    refreshRequests.incrementAndGet()
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    return MockResponse().setResponseCode(200).setBody(
                        """{"accessToken":"a2","refreshToken":"r2","expiresAt":"2026-12-30T00:15:00Z"}""",
                    )
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val settings = FakeSettings().paired(server.url("/v1/gateway").toString())
            val created = CompletableDeferred<FakeLink>()
            val refreshHolder = AtomicReference<suspend () -> BackendCredentials?>()
            val session = session(settings, linkFactory = { credentials, _, _, pushToken, refresh ->
                refreshHolder.set(refresh)
                FakeLink(credentials, pushToken, refresh).also { created.complete(it) }
            })
            try {
                session.onForeground()
                withTimeout(5_000) { created.await() }
                val linkRefresh = refreshHolder.get()!!

                val first = async(Dispatchers.IO) { linkRefresh() }
                assertEquals(true, entered.await(5, TimeUnit.SECONDS))
                val second = async(Dispatchers.IO) { session.refreshAccessToken() }
                delay(150)
                release.countDown()

                val firstResult = first.await()
                val secondResult = second.await()
                assertEquals(1, refreshRequests.get())
                assertNotNull(firstResult)
                assertEquals("a2", firstResult!!.accessToken)
                assertEquals("r2", firstResult.refreshToken)
                assertEquals(TokenRefresh.Refreshed("a2"), secondResult)
                assertEquals("a2", settings.backendAccessToken())
                assertEquals("r2", settings.backendRefreshToken())
            } finally {
                release.countDown()
                session.disconnect()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `an unavailable refresh maps to Offline and keeps the stored tokens`() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "POST" && request.path == "/v1/token/refresh") {
                    MockResponse().setResponseCode(503)
                        .setBody("""{"code":"E_UNAVAILABLE","message":"try later"}""")
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        server.start()
        try {
            val settings = FakeSettings().paired(server.url("/v1/gateway").toString())
            val session = session(settings)
            try {
                assertEquals(TokenRefresh.Offline, session.refreshAccessToken())
                assertEquals("a1", settings.backendAccessToken())
                assertEquals("r1", settings.backendRefreshToken())
                assertEquals("d1", settings.snapshot.backendDeviceId)
            } finally {
                session.disconnect()
            }
        } finally {
            server.shutdown()
        }
    }
}
