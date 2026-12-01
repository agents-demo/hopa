package com.hopa.app.link.sync

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SyncOwnershipTest {
    @Test
    fun `backend credentials own the merge even when a bridge is configured`() = runBlocking {
        val settings = FakeSyncSettings(
            device = "d1",
            access = "a1",
            contentKey = TEST_CONTENT_KEY_BASE64,
        ).withBridge()

        assertEquals(SyncOwner.BACKEND, SyncOwnership.owner(settings))
    }

    @Test
    fun `without backend credentials the bridge owns the merge`() = runBlocking {
        assertEquals(SyncOwner.BRIDGE, SyncOwnership.owner(FakeSyncSettings().withBridge()))
    }

    @Test
    fun `without a content key the bridge still owns the merge`() = runBlocking {
        // The engine cannot open a payload without the household key, so the
        // bridge keeps the path instead of a backend that would always fail.
        val settings = FakeSyncSettings(device = "d1", access = "a1").withBridge()

        assertEquals(SyncOwner.BRIDGE, SyncOwnership.owner(settings))
    }

    @Test
    fun `no credentials and no bridge means no chat sync`() = runBlocking {
        assertEquals(SyncOwner.NONE, SyncOwnership.owner(FakeSyncSettings()))
    }
}
