package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder

/**
 * The bridge is a singleton, so the "no installer" case must run first while no
 * handler has been installed yet; the two delivery cases overwrite the handlers
 * themselves and are otherwise order-independent.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class FloatingEntryBridgeTest {

    @Test
    @Order(1)
    fun `no installer means no crash`() {
        FloatingEntryBridge.serviceConnected(null)
        FloatingEntryBridge.serviceDisconnected()
    }

    @Test
    @Order(2)
    fun `service connect reaches the installed attach`() {
        var attached: Boolean? = null
        FloatingEntryBridge.install(
            attach = { service -> attached = service == null },
            detach = {},
        )

        FloatingEntryBridge.serviceConnected(null)

        assertEquals(true, attached)
    }

    @Test
    @Order(3)
    fun `service disconnect reaches the installed detach`() {
        var detached = false
        FloatingEntryBridge.install(
            attach = {},
            detach = { detached = true },
        )

        FloatingEntryBridge.serviceDisconnected()

        assertEquals(true, detached)
    }

    @Test
    @Order(4)
    fun `own app changes reach the installed handler`() {
        var inFront: Boolean? = null
        FloatingEntryBridge.install(
            attach = {},
            detach = {},
            ownAppInFront = { inFront = it },
        )

        FloatingEntryBridge.ownAppChanged(true)

        assertEquals(true, inFront)
    }
}
