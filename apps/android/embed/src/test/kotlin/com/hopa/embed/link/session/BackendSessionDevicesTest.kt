package com.hopa.embed.link.session

import com.hopa.backend.link.BackendState
import com.hopa.embed.link.session.SessionFixtures.FakeLink
import com.hopa.embed.link.session.SessionFixtures.FakeSettings
import com.hopa.embed.link.session.SessionFixtures.session
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The session reports each `Live` roster (hello ack and presence) as a device change. */
class BackendSessionDevicesTest {
    @Test
    fun `hello ack and a presence roster re-emit call onDevicesChanged`() = runBlocking {
        val settings = FakeSettings().paired("wss://x/v1/gateway")
        val created = CompletableDeferred<FakeLink>()
        val session = session(
            settings = settings,
            linkFactory = { credentials, _, _, pushToken, refresh ->
                FakeLink(credentials, pushToken, refresh).also { created.complete(it) }
            },
        )
        val changes = AtomicInteger()
        session.onDevicesChanged = { changes.incrementAndGet() }
        session.onForeground()
        try {
            withTimeout(5_000L) { created.await() }
            withTimeout(5_000L) {
                while (changes.get() < 1) delay(5)
            }
            val link = created.await()
            link.state.value = BackendState.Live(
                deviceId = "d1",
                queued = 0,
                peers = listOf("d1", "d2"),
            )
            withTimeout(5_000L) {
                while (changes.get() < 2) delay(5)
            }
            assertTrue(changes.get() >= 2)
        } finally {
            session.onBackground()
        }
    }
}
