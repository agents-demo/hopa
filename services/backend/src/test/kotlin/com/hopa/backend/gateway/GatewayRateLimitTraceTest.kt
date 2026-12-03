package com.hopa.backend.gateway

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.harness.FakeDevice
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.MapDirectory
import com.hopa.backend.harness.bodyString
import com.hopa.backend.http.RateLimiter
import com.hopa.backend.module
import com.hopa.backend.protocol.Envelope
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.server.testing.testApplication
import java.util.UUID
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A rate limit is a refusal the sender has to be able to attribute. The composer
 * waits for the acceptance ack of one task by its traceparent, so the refusal has
 * to echo the same trace; without it the phone shows a timeout instead of E_RATE.
 */
class GatewayRateLimitTraceTest {
    private val identities = listOf(
        DeviceIdentity("dev-a", "hh-1", "mem-1"),
        DeviceIdentity("dev-b", "hh-1", "mem-1"),
    )

    private fun config() = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(identities.associate { "tok-${it.deviceId}" to it }),
        devices = MapDirectory(identities.associateBy { it.deviceId }),
        // Zero messages allowed: the first task frame is refused.
        messageLimit = RateLimiter(0, 60_000),
    )

    private fun limitedConfig(limit: Int) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(identities.associate { "tok-${it.deviceId}" to it }),
        devices = MapDirectory(identities.associateBy { it.deviceId }),
        messageLimit = RateLimiter(limit, 60_000),
    )

    @Test
    fun `a rate-limited task carries the sender's traceparent`() = testApplication {
        application { module(config()) }
        val http = createClient { install(WebSockets) }
        val device = FakeDevice("dev-a", "tok-dev-a")
        device.connect(http)
        device.send(
            Envelope(
                v = 1,
                id = UUID.randomUUID().toString(),
                type = "device.hello",
                ts = 0,
                from = "dev-a",
                body = buildJsonObject { put("platform", "android") },
            ),
        )
        device.expect("device.hello.ack")

        val trace = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
        device.send(
            Envelope(
                v = 1,
                id = UUID.randomUUID().toString(),
                type = "task.create",
                ts = 0,
                trace = trace,
                to = "dev-b",
                body = buildJsonObject { put("goal", "open the notes") },
            ),
        )

        val refusal = device.expect("error")
        assertEquals("E_RATE", refusal.bodyString("code"))
        assertEquals(trace, refusal.trace)
    }

    private suspend fun FakeDevice.roundTrip(envelope: Envelope): Envelope {
        send(envelope)
        return expect("error")
    }

    @Test
    fun `a burst of forged-group frames is throttled before membership opens a transaction`() = testApplication {
        application { module(limitedConfig(limit = 2)) }
        val http = createClient { install(WebSockets) }
        val device = FakeDevice("dev-a", "tok-dev-a")
        device.connect(http)
        device.send(
            Envelope(
                v = 1,
                id = UUID.randomUUID().toString(),
                type = "device.hello",
                ts = 0,
                from = "dev-a",
                body = buildJsonObject { put("platform", "android") },
            ),
        )
        device.expect("device.hello.ack")

        // Each frame names a UUID group the caller cannot read; the frame limit
        // is spent before `groupAccess.resolve` runs (Important 8).
        val foreign = UUID.randomUUID().toString()
        val first = device.roundTrip(
            Envelope(
                v = 1,
                id = UUID.randomUUID().toString(),
                type = "task.create",
                ts = 0,
                from = "dev-a",
                to = "dev-b",
                groupId = foreign,
                body = buildJsonObject { put("goal", "x") },
            ),
        )
        assertEquals("E_TENANT", first.bodyString("code"))
        val second = device.roundTrip(
            Envelope(
                v = 1,
                id = UUID.randomUUID().toString(),
                type = "task.create",
                ts = 0,
                from = "dev-a",
                to = "dev-b",
                groupId = foreign,
                body = buildJsonObject { put("goal", "x") },
            ),
        )
        assertEquals("E_TENANT", second.bodyString("code"))
        val third = device.roundTrip(
            Envelope(
                v = 1,
                id = UUID.randomUUID().toString(),
                type = "task.create",
                ts = 0,
                from = "dev-a",
                to = "dev-b",
                groupId = foreign,
                body = buildJsonObject { put("goal", "x") },
            ),
        )
        assertEquals("E_RATE", third.bodyString("code"))
    }
}
