package com.hopa.stores

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NetworkReachabilityTest {
    private val reachability = NetworkReachability()

    @Test
    fun `mobile data keeps the phone online while Wi-Fi is off`() {
        assertTrue(
            reachability.available(
                hasActiveNetwork = true,
                hasInternetCapability = true,
            ),
        )
    }

    @Test
    fun `no active network is offline`() {
        assertFalse(
            reachability.available(
                hasActiveNetwork = false,
                hasInternetCapability = false,
            ),
        )
    }

    @Test
    fun `an active network without internet capability is offline`() {
        assertFalse(
            reachability.available(
                hasActiveNetwork = true,
                hasInternetCapability = false,
            ),
        )
    }
}
