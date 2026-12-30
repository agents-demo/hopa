package com.hopa.app.link

import com.hopa.app.link.push.FirebaseToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class FirebasePushTokenSourceTest {
    @Test
    fun `the embed push-token port reads the FCM token`() {
        FirebaseToken.set(null)
        try {
            assertNull(FirebasePushTokenSource.current())

            FirebaseToken.set("fcm-test-token")

            assertEquals("fcm-test-token", FirebasePushTokenSource.current())
        } finally {
            FirebaseToken.set(null)
        }
    }
}
