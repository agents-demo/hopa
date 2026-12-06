package com.hopa.stores

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CrashLogTest {
    @TempDir
    lateinit var folder: File

    @Test
    fun `the last crash keeps only its class, message and thread`() {
        val log = CrashLog(File(folder, "last-crash.txt"), now = { 1_000 })

        log.record("main", IllegalStateException("boom\nline"))

        val line = log.read()
        assertTrue(line.contains("1000"))
        assertTrue(line.contains("main"))
        assertTrue(line.contains("IllegalStateException"))
        assertTrue(line.contains("boom line"))
        assertFalse(line.substringAfter('\t').contains('\n'))
    }

    @Test
    fun `clear removes the line`() {
        val log = CrashLog(File(folder, "last-crash.txt"))
        log.record("main", RuntimeException("x"))

        log.clear()

        assertEquals("", log.read())
        assertFalse(File(folder, "last-crash.txt").exists())
    }

    @Test
    fun `a missing file reads empty`() {
        val log = CrashLog(File(folder, "missing.txt"))

        assertEquals("", log.read())
    }
}
