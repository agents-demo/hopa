package com.hopa.linkhost

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

class DataDirTaskStoreTest {
    private fun mode(path: Path): String = PosixFilePermissions.toString(Files.getPosixFilePermissions(path))

    @Test
    fun `device key is created with mode 0600 and reloads identically`() {
        val dir = DataDir.open(Files.createTempDirectory("hopa-link-datadir"))
        val first = dir.loadOrCreateDeviceKey()
        val keyPath = dir.root.resolve("device.key")
        assertTrue(Files.exists(keyPath))
        assertEquals("rw-------", mode(keyPath))
        assertArrayEquals(first, dir.loadOrCreateDeviceKey())
        assertEquals(32, com.hopa.backend.pairing.X25519Keys.publicKeyBytes(first).size)
    }

    @Test
    fun `session and personal key persist with mode 0600 and delete cleanly`() {
        val dir = DataDir.open(Files.createTempDirectory("hopa-link-datadir"))
        val session = StoredSession(
            accountId = UUID.randomUUID().toString(),
            groupId = UUID.randomUUID().toString(),
            deviceId = UUID.randomUUID().toString(),
            refreshToken = "refresh-secret-value",
        )
        dir.saveSession(session)
        assertEquals(session, dir.loadSession())
        assertEquals("rw-------", mode(dir.root.resolve("session.json")))
        val key = ByteArray(32) { (it + 1).toByte() }
        dir.savePersonalKey(key)
        assertArrayEquals(key, dir.loadPersonalKey())
        assertEquals("rw-------", mode(dir.root.resolve("personal.key")))
        dir.deleteSession()
        assertNull(dir.loadSession())
        assertFalse(Files.exists(dir.root.resolve("session.json")))
    }

    @Test
    fun `corrupt session is reported as an unusable data directory`() {
        val dir = DataDir.open(Files.createTempDirectory("hopa-link-datadir"))
        Files.writeString(dir.root.resolve("session.json"), "{not-json")
        assertThrows(DataDirException::class.java) { dir.loadSession() }
    }

    @Test
    fun `task store keeps the last 500 and reloads them from disk`() = runBlocking {
        val dir = DataDir.open(Files.createTempDirectory("hopa-link-datadir"))
        val store = TaskStore(dir)
        val start = System.currentTimeMillis()
        for (index in 0 until 505) {
            val operationId = UUID.randomUUID().toString()
            store.save(
                TaskRecord(
                    operationId = operationId,
                    taskId = UUID.randomUUID().toString(),
                    toDeviceId = UUID.randomUUID().toString(),
                    state = "sent",
                    summary = "summary-$index",
                    updatedAt = TaskStore.nowIso(start + index),
                ),
            )
        }
        val all = store.all()
        assertEquals(500, all.size)
        assertEquals("summary-5", all.first().summary)
        assertEquals(TaskStore.nowIso(start + 5), all.first().updatedAt)
        assertTrue(Files.exists(dir.root.resolve("tasks.json")))
        assertEquals("rw-------", mode(dir.root.resolve("tasks.json")))
        val text = Files.readString(dir.root.resolve("tasks.json"))
        assertTrue(text.trim().startsWith("["))
        val reloaded = TaskStore(dir).all()
        assertEquals(500, reloaded.size)
        assertEquals(all.first().taskId, reloaded.first().taskId)
        assertEquals(all.last().taskId, reloaded.last().taskId)
        val last = reloaded.last()
        assertEquals(last, store.findByTaskId(last.taskId))
        assertEquals(last, store.findByOperationId(last.operationId))
        assertNotNull(store.findByOperationId(last.operationId))
    }

    @Test
    fun `corrupt tasks file is reported as unusable`() {
        val dir = DataDir.open(Files.createTempDirectory("hopa-link-datadir"))
        Files.writeString(dir.root.resolve("tasks.json"), "{broken")
        assertThrows(DataDirException::class.java) { TaskStore(dir) }
    }
}
