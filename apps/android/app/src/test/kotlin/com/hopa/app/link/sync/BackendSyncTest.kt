package com.hopa.app.link.sync

import com.hopa.backend.sync.client.SyncHttpException
import com.hopa.backend.sync.client.SyncKind
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.stores.InMemoryConversationStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BackendSyncTest {
    @Test
    fun `a signed-out phone takes no pass and makes no call`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        val sync = BackendSync(
            settings = FakeSyncSettings(device = "", access = "", contentKey = ""),
            store = store,
            http = server,
            scope = this,
        )

        assertEquals(SyncOutcome.SignedOut, sync.syncNow())
        assertEquals(0, server.pulls)
        assertTrue(server.pushBatches.isEmpty())
    }

    @Test
    fun `a paired phone with no household key makes no call`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        val sync = BackendSync(
            settings = FakeSyncSettings(device = "d1", access = "a1", contentKey = ""),
            store = store,
            http = server,
            scope = this,
        )

        assertEquals(SyncOutcome.SignedOut, sync.syncNow())
        assertEquals(0, server.pulls)
        assertTrue(server.pushBatches.isEmpty())
    }

    @Test
    fun `a local turn is pushed every pass and the server dedupes it`() = runBlocking {
        val store = InMemoryConversationStore()
        val chat = store.create()
        store.append(chat.id, ChatMessage("m-1", "user", "hello", 10))
        val server = FakeSyncServer()
        val sync = BackendSync(
            settings = signedIn(),
            store = store,
            http = server,
            scope = this,
        )

        val first = sync.syncNow() as SyncOutcome.Done
        // The thread upsert travels with the turn.
        assertEquals(2, first.pushed)
        assertEquals(1, server.pushBatches.size)
        assertTrue(server.pushBatches.single().any { it.opId == "m-1" && it.turnId == "m-1" })
        assertEquals(1, server.opCount("m-1"))
        assertEquals("https://hopa.test", server.baseUrls.first())

        val second = sync.syncNow() as SyncOutcome.Done
        assertEquals(2, server.pushBatches.size)
        assertTrue(server.pushBatches[1].any { it.opId == "m-1" })
        assertEquals(1, server.opCount("m-1"))
        assertEquals(0, second.pushed)
        assertEquals(1, store.allWithDeleted().single { it.id == chat.id }.messages.size)
    }

    @Test
    fun `a remote turn is applied once with its id and timestamp`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        server.seed(
            kind = SyncKind.TURN_APPEND,
            threadId = "c-remote",
            turnId = "m-remote",
            payload = turnPayload("user", "from the pc", 42),
            opId = "m-remote",
            clientAt = 42,
        )
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)

        val report = sync.syncNow() as SyncOutcome.Done

        assertEquals(1, report.applied)
        val thread = store.allWithDeleted().single { it.id == "c-remote" }
        val message = thread.messages.single()
        assertEquals("m-remote", message.id)
        assertEquals("user", message.role)
        assertEquals("from the pc", message.text)
        assertEquals(42, message.timestamp)

        sync.syncNow()
        assertEquals(1, store.allWithDeleted().single { it.id == "c-remote" }.messages.size)
    }

    @Test
    fun `a remote title renames and a later local rename wins`() = runBlocking {
        val store = InMemoryConversationStore()
        store.adopt(
            Conversation(
                id = "c-1",
                title = "Old",
                messages = listOf(ChatMessage("m-1", "user", "hi", 5)),
                updatedAt = 5,
            ),
        )
        val server = FakeSyncServer()
        server.seed(
            kind = SyncKind.THREAD_UPSERT,
            threadId = "c-1",
            turnId = null,
            payload = threadPayload("Remote", deletedAt = 0, clientAt = 10),
            opId = "remote-title",
            clientAt = 10,
        )
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)

        sync.syncNow()
        assertEquals("Remote", store.allWithDeleted().single { it.id == "c-1" }.title)

        store.rename("c-1", "Mine")
        sync.syncNow()
        assertEquals("Mine", server.titleOf("c-1"))
    }

    @Test
    fun `a tombstone hides the thread and a later title does not revive it`() = runBlocking {
        val store = InMemoryConversationStore()
        store.adopt(
            Conversation(
                id = "c-1",
                title = "Live",
                messages = listOf(ChatMessage("m-1", "user", "hi", 5)),
                updatedAt = 5,
            ),
        )
        val server = FakeSyncServer()
        server.seed(
            kind = SyncKind.THREAD_UPSERT,
            threadId = "c-1",
            turnId = null,
            payload = threadPayload(null, deletedAt = 99, clientAt = 20),
            opId = "tombstone",
            clientAt = 20,
        )
        server.seed(
            kind = SyncKind.THREAD_UPSERT,
            threadId = "c-1",
            turnId = null,
            payload = threadPayload("Back", deletedAt = 0, clientAt = 30),
            opId = "title-after-delete",
            clientAt = 30,
        )
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)

        sync.syncNow()

        val thread = store.allWithDeleted().single { it.id == "c-1" }
        assertTrue(thread.deletedAt > 0)
        assertFalse(store.all().any { it.id == "c-1" })
        assertEquals("Live", thread.title)
    }

    @Test
    fun `the cursor advances so the next pull asks after the last applied seq`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        server.seed(
            SyncKind.TURN_APPEND,
            "c-1",
            "m-1",
            turnPayload("user", "one", 10),
            opId = "m-1",
            clientAt = 10,
        )
        server.seed(
            SyncKind.TURN_APPEND,
            "c-1",
            "m-2",
            turnPayload("assistant", "two", 11),
            opId = "m-2",
            clientAt = 11,
        )
        val settings = signedIn()
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)

        val first = sync.syncNow() as SyncOutcome.Done
        assertEquals(2, first.applied)
        assertEquals(2, settings.current.backendSyncSeq)

        sync.syncNow()
        assertEquals(listOf(0L, 2L), server.pullAfters)
        assertEquals(2, store.allWithDeleted().single { it.id == "c-1" }.messages.size)
    }

    @Test
    fun `a cursor from another household starts again at zero`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        server.seed(
            SyncKind.TURN_APPEND,
            "c-1",
            "m-1",
            turnPayload("user", "one", 10),
            opId = "m-1",
            clientAt = 10,
        )
        val settings = signedIn("d1")
        // What a pass in household A left behind.
        settings.update { it.copy(backendHouseholdId = "hA", backendSyncSeq = 7) }
        // The same phone is paired into household B.
        settings.update { it.copy(backendHouseholdId = "hB", backendDeviceId = "d2") }
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)

        val outcome = sync.syncNow() as SyncOutcome.Done

        // Household B's log starts at 1: asking after 7 would never see it.
        assertEquals(listOf(0L), server.pullAfters)
        assertEquals(1, outcome.applied)
        assertEquals("one", store.allWithDeleted().single { it.id == "c-1" }.messages.single().text)
        // The cursor now belongs to B.
        assertEquals("hB", settings.current.backendSyncHouseholdId)
        assertEquals("d2", settings.current.backendSyncDeviceId)
        assertEquals(1L, settings.current.backendSyncSeq)
    }

    @Test
    fun `a title record from another household does not suppress the push`() = runBlocking {
        val store = InMemoryConversationStore()
        store.adopt(
            Conversation(
                id = "c-1",
                title = "Trip",
                messages = listOf(ChatMessage("m-1", "user", "hi", 1)),
                updatedAt = 1,
            ),
        )
        val server = FakeSyncServer()
        val settings = signedIn("d1")
        // Household A's record already holds this title; household B has never
        // seen it, so B must push it.
        settings.update {
            it.copy(
                backendHouseholdId = "hA",
                backendSyncHouseholdId = "hA",
                backendSyncDeviceId = "d1",
                backendSyncedTitles = """{"c-1":"Trip"}""",
                backendSyncedTitlesHouseholdId = "hA",
            )
        }
        settings.update { it.copy(backendHouseholdId = "hB", backendDeviceId = "d2") }
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)

        sync.syncNow()

        assertEquals(1, server.pushBatches.single().count { it.kind == SyncKind.THREAD_UPSERT })
        assertEquals("Trip", server.titleOf("c-1"))
        assertEquals("hB", settings.current.backendSyncedTitlesHouseholdId)
    }

    @Test
    fun `a pairing that lands mid-pass aborts before sending`() = runBlocking {
        val store = InMemoryConversationStore()
        val chat = store.create()
        store.append(chat.id, ChatMessage("m-1", "user", "hello", 10))
        val server = FakeSyncServer()
        val settings = signedIn("d1")
        settings.update { it.copy(backendHouseholdId = "hA") }
        // A claim for household B lands after the pass read A's token: B's key
        // and B's identity must not be combined with A's token.
        settings.afterTokenRead = {
            settings.setBackendAccessToken("a2")
            settings.setBackendContentKey(OTHER_CONTENT_KEY_BASE64)
            settings.update { it.copy(backendHouseholdId = "hB", backendDeviceId = "d2") }
        }
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)

        val outcome = sync.syncNow()

        assertEquals(SyncOutcome.SignedOut, outcome)
        assertEquals(0, server.pulls)
        assertTrue(server.pushBatches.isEmpty())
    }

    @Test
    fun `a pulled own op is not reported as skipped`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        // A turn this device wrote comes back on a pull: the cursor must move
        // past it, but nothing was lost, so it is not a skip.
        server.seed(
            SyncKind.TURN_APPEND,
            "c-1",
            "m-1",
            turnPayload("user", "mine", 10),
            opId = "m-1",
            clientAt = 10,
            fromDevice = "d1",
        )
        val settings = signedIn("d1")
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)

        val outcome = sync.syncNow() as SyncOutcome.Done

        assertEquals(0, outcome.applied)
        assertEquals(0, outcome.skippedRemote)
        assertEquals(1L, settings.current.backendSyncSeq)
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun `a genuinely unusable remote op is still reported as skipped`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        // A peer's role this store cannot hold: the engine records a skip.
        server.seed(
            SyncKind.TURN_APPEND,
            "c-1",
            "m-bad",
            turnPayload("system", "hello", 10),
            opId = "m-bad",
            clientAt = 10,
            fromDevice = "pc",
        )
        val settings = signedIn("d1")
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)

        val outcome = sync.syncNow() as SyncOutcome.Done

        assertEquals(0, outcome.applied)
        assertEquals(1, outcome.skippedRemote)
        assertEquals(1L, settings.current.backendSyncSeq)
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun `a credential write between the token and key reads aborts the pass`() = runBlocking {
        val store = InMemoryConversationStore()
        val chat = store.create()
        store.append(chat.id, ChatMessage("m-1", "user", "hello", 10))
        val server = FakeSyncServer()
        val settings = signedIn("d1")
        settings.update { it.copy(backendCredentialEpoch = 5) }
        // A claim finishes between the token and the key read: the tuple the
        // pass holds is no longer the stored one, even if the identity agrees.
        settings.afterTokenRead = { settings.bumpBackendCredentialEpoch() }
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)

        assertEquals(SyncOutcome.SignedOut, sync.syncNow())
        assertEquals(0, server.pulls)
        assertTrue(server.pushBatches.isEmpty())
    }

    @Test
    fun `a pass announces the thread it changed`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        server.seed(
            SyncKind.TURN_APPEND,
            "c-remote",
            "m-remote",
            turnPayload("assistant", "hello", 42),
            opId = "m-remote",
            clientAt = 42,
        )
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)
        val seen = mutableListOf<String>()
        val collector = launch(Dispatchers.Unconfined) { sync.changes.collect { seen += it } }

        sync.syncNow()
        collector.cancel()

        assertEquals(listOf("c-remote"), seen)
    }

    @Test
    fun `a refused call fails without moving the cursor`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer().apply {
            failure = SyncHttpException("E_AUTH", "unauthorized", 401)
        }
        val settings = signedIn()
        // A cursor this pairing already wrote; only ownership makes it usable.
        settings.update { it.copy(backendSyncSeq = 5, backendSyncDeviceId = "d1") }
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)

        assertEquals(SyncOutcome.Failed("E_AUTH"), sync.syncNow())
        assertEquals(5, settings.current.backendSyncSeq)
        assertTrue(server.pushBatches.isEmpty())
    }

    @Test
    fun `an oversize turn is skipped and the rest of the backlog still syncs`() = runBlocking {
        val store = InMemoryConversationStore()
        val chat = store.create()
        store.append(chat.id, ChatMessage("m-short-1", "user", "one", 10))
        store.append(chat.id, ChatMessage("m-big", "user", "x".repeat(70_000), 11))
        store.append(chat.id, ChatMessage("m-short-2", "assistant", "two", 12))
        val server = FakeSyncServer()
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)

        val first = sync.syncNow() as SyncOutcome.Done

        assertEquals(1, first.skippedTurns)
        assertTrue(server.pushBatches.single().any { it.opId == "m-short-1" })
        assertTrue(server.pushBatches.single().any { it.opId == "m-short-2" })
        assertFalse(server.pushBatches.single().any { it.opId == "m-big" })
        assertEquals(1, server.opCount("m-short-1"))
        assertEquals(0, server.opCount("m-big"))
        // The oversized turn stays local instead of failing every pass.
        assertEquals(3, store.allWithDeleted().single { it.id == chat.id }.messages.size)

        val second = sync.syncNow() as SyncOutcome.Done
        assertEquals(1, second.skippedTurns)
        assertEquals(2, server.pushBatches.size)
        assertEquals(0, server.opCount("m-big"))
    }

    @Test
    fun `a message on another device does not revert a rename`() = runBlocking {
        // B holds the old title and a message stamped ahead of the peer's
        // rename; it appends before it pulls, as a device with a fast clock would.
        val store = InMemoryConversationStore()
        store.adopt(
            Conversation(
                id = "c-1",
                title = "Trip",
                messages = listOf(ChatMessage("m-1", "user", "hello", 1)),
                updatedAt = 1,
            ),
        )
        val server = FakeSyncServer(device = "dB")
        val settings = signedIn("dB")
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)
        sync.syncNow()

        val ahead = System.currentTimeMillis() + 86_400_000L
        store.append("c-1", ChatMessage("m-2", "user", "later", ahead))
        server.seed(
            SyncKind.THREAD_UPSERT,
            "c-1",
            null,
            threadPayload("Mine", deletedAt = 0, clientAt = 1),
            opId = "peer-title",
            clientAt = 1,
        )

        sync.syncNow()

        assertEquals("Mine", store.allWithDeleted().single { it.id == "c-1" }.title)
        assertEquals("Mine", server.titleOf("c-1"))
    }

    @Test
    fun `renaming back to an earlier title still propagates`() = runBlocking {
        val store = InMemoryConversationStore()
        store.adopt(
            Conversation(
                id = "c-1",
                title = "A",
                messages = listOf(ChatMessage("m-1", "user", "hi", 1)),
                updatedAt = 1,
            ),
        )
        val server = FakeSyncServer(device = "dA")
        val peerStore = InMemoryConversationStore()
        val sync = BackendSync(settings = signedIn("dA"), store = store, http = server, scope = this)
        val peer = BackendSync(
            settings = signedIn("dPeer"),
            store = peerStore,
            http = server.forDevice("dPeer"),
            scope = this,
        )

        sync.syncNow()
        peer.syncNow()
        store.rename("c-1", "B")
        sync.syncNow()
        peer.syncNow()
        store.rename("c-1", "A")
        sync.syncNow()

        assertEquals("A", server.titleOf("c-1"))
        peer.syncNow()
        assertEquals("A", peerStore.allWithDeleted().single { it.id == "c-1" }.title)

        // The third title push is a new op, not the first one deduped.
        assertEquals(3, server.pushBatches.size)
        val first = server.pushBatches[0].first { it.kind == SyncKind.THREAD_UPSERT }
        val third = server.pushBatches[2].first { it.kind == SyncKind.THREAD_UPSERT }
        assertNotEquals(first.opId, third.opId)
        assertEquals(1, server.opCount(third.opId))
    }

    @Test
    fun `a message does not push a title`() = runBlocking {
        val store = InMemoryConversationStore()
        store.adopt(
            Conversation(
                id = "c-1",
                title = "Trip",
                messages = listOf(ChatMessage("m-1", "user", "hi", 1)),
                updatedAt = 1,
            ),
        )
        val server = FakeSyncServer()
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)
        sync.syncNow()

        store.append("c-1", ChatMessage("m-2", "assistant", "hello", 2))
        val second = sync.syncNow() as SyncOutcome.Done

        assertEquals(1, second.pushed)
        assertEquals(2, server.pushBatches.size)
        assertEquals(0, server.pushBatches[1].count { it.kind == SyncKind.THREAD_UPSERT })
        assertTrue(server.pushBatches[1].any { it.opId == "m-2" })
    }

    @Test
    fun `a failed push does not revert a peer rename`() = runBlocking {
        val store = InMemoryConversationStore()
        store.adopt(
            Conversation(
                id = "c-1",
                title = "Old",
                messages = listOf(ChatMessage("m-1", "user", "hi", 1)),
                updatedAt = 1,
            ),
        )
        val server = FakeSyncServer()
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)
        sync.syncNow()

        // A local rename whose push never confirms.
        store.rename("c-1", "Mine")
        server.pushFailure = SyncHttpException("E_NET", "offline", 503)
        assertEquals(SyncOutcome.Failed("E_NET"), sync.syncNow())
        server.pushFailure = null

        server.seed(
            SyncKind.THREAD_UPSERT,
            "c-1",
            null,
            threadPayload("Peer", deletedAt = 0, clientAt = 50),
            opId = "peer-title",
            clientAt = 50,
            fromDevice = "peer",
        )
        sync.syncNow()

        // The peer's rename wins; our unconfirmed title is not pushed back.
        assertEquals("Peer", store.allWithDeleted().single { it.id == "c-1" }.title)
        assertEquals("Peer", server.titleOf("c-1"))
    }

    @Test
    fun `a restart does not echo a peer rename back`() = runBlocking {
        val store = InMemoryConversationStore()
        store.adopt(
            Conversation(
                id = "c-1",
                title = "Old",
                messages = listOf(ChatMessage("m-1", "user", "hi", 1)),
                updatedAt = 1,
            ),
        )
        val server = FakeSyncServer()
        val settings = signedIn()
        BackendSync(settings = settings, store = store, http = server, scope = this).syncNow()

        server.seed(
            SyncKind.THREAD_UPSERT,
            "c-1",
            null,
            threadPayload("Peer", deletedAt = 0, clientAt = 50),
            opId = "peer-title",
            clientAt = 50,
            fromDevice = "peer",
        )
        // A new process, same settings and store: the last-synced record must
        // survive, so the applied title is not pushed back.
        val restarted = BackendSync(settings = settings, store = store, http = server, scope = this)
        restarted.syncNow()

        assertEquals("Peer", store.allWithDeleted().single { it.id == "c-1" }.title)
        assertEquals(
            0,
            server.pushBatches.last().count { it.kind == SyncKind.THREAD_UPSERT },
        )
    }

    @Test
    fun `a rename pushed after a peer's rename wins`() = runBlocking {
        val server = FakeSyncServer()
        server.seed(
            SyncKind.TURN_APPEND,
            "c-1",
            "m-1",
            turnPayload("user", "hello", 500),
            opId = "m-1",
            clientAt = 500,
        )
        val storeA = InMemoryConversationStore()
        val storeB = InMemoryConversationStore()
        val syncA = BackendSync(
            settings = signedIn("dA"),
            store = storeA,
            http = server.forDevice("dA"),
            scope = this,
        )
        val syncB = BackendSync(
            settings = signedIn("dB"),
            store = storeB,
            http = server.forDevice("dB"),
            scope = this,
        )
        syncA.syncNow()
        syncB.syncNow()

        storeA.rename("c-1", "Alpha")
        syncA.syncNow()
        // B sees Alpha, then renames on top of it.
        syncB.syncNow()
        storeB.rename("c-1", "Beta")
        syncB.syncNow()

        syncA.syncNow()
        assertEquals("Beta", server.titleOf("c-1"))
        assertEquals("Beta", storeA.allWithDeleted().single { it.id == "c-1" }.title)
        assertEquals("Beta", storeB.allWithDeleted().single { it.id == "c-1" }.title)
    }

    @Test
    fun `a failed push still announces what the pull applied`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        server.seed(
            SyncKind.TURN_APPEND,
            "c-1",
            "m-1",
            turnPayload("user", "hello", 10),
            opId = "m-1",
            clientAt = 10,
        )
        server.pushFailure = SyncHttpException("E_NET", "offline", 503)
        val settings = signedIn()
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)
        val seen = mutableListOf<String>()
        val collector = launch(Dispatchers.Unconfined) { sync.changes.collect { seen += it } }

        val outcome = sync.syncNow()
        collector.cancel()

        assertEquals(SyncOutcome.Failed("E_NET"), outcome)
        assertEquals(listOf("c-1"), seen)
        assertEquals(1, settings.current.backendSyncSeq)
        assertEquals("hello", store.allWithDeleted().single { it.id == "c-1" }.messages.single().text)
    }

    private fun signedIn(device: String = "d1"): FakeSyncSettings = FakeSyncSettings(
        device = device,
        access = "a1",
        contentKey = TEST_CONTENT_KEY_BASE64,
    )
}
