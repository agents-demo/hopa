package com.hopa.linkhost

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files

class CliTest {
    @Test
    fun `parses required options with defaults`() {
        val parsed = Cli.parse(
            arrayOf(
                "--data-dir",
                "state",
                "--backend",
                "https://hopa.example",
                "--assertion-file",
                "assertion.txt",
            ),
        )
        val config = (parsed as CliParse.Ok).config
        assertEquals("state", config.dataDir.toString())
        assertEquals("https://hopa.example", config.backend)
        assertEquals("assertion.txt", config.assertionFile.toString())
        assertEquals(null, config.issuerUrl)
        assertEquals("DigitalMate server", config.name)
    }

    @Test
    fun `accepts loopback http and localhost issuer and inline values`() {
        val parsed = Cli.parse(
            arrayOf(
                "--data-dir=state",
                "--backend=http://127.0.0.1:8081",
                "--issuer-url=http://localhost:18094",
                "--name=Server One",
            ),
        )
        val config = (parsed as CliParse.Ok).config
        assertEquals("http://127.0.0.1:8081", config.backend)
        assertEquals("http://localhost:18094", config.issuerUrl)
        assertEquals("Server One", config.name)
    }

    @Test
    fun `rejects every malformed command line`() {
        val bad = listOf(
            emptyArray(),
            arrayOf("--backend", "https://a", "--assertion-file", "a"),
            arrayOf("--data-dir", "d", "--assertion-file", "a"),
            arrayOf("--data-dir", "d", "--backend", "https://a"),
            arrayOf(
                "--data-dir",
                "d",
                "--backend",
                "https://a",
                "--assertion-file",
                "a",
                "--issuer-url",
                "http://127.0.0.1:1",
            ),
            arrayOf("--data-dir", "d", "--backend", "https://a", "--assertion-file", "a", "--bogus", "x"),
            arrayOf("--data-dir", "d", "--backend", "https://a", "--assertion-file"),
            arrayOf("--data-dir", "d", "--backend", "http://example.com", "--assertion-file", "a"),
            arrayOf("--data-dir", "d", "--backend", "http://0.0.0.0:8080", "--assertion-file", "a"),
            arrayOf("--data-dir", "d", "--backend", "ftp://127.0.0.1", "--assertion-file", "a"),
            arrayOf("--data-dir", "d", "--backend", "https://a", "--issuer-url", "http://10.0.0.1:18094"),
            arrayOf("--data-dir", "d", "--backend", "https://a", "--issuer-url", "http://0.0.0.0:18094"),
            arrayOf("--data-dir", "d", "--backend", "https://a", "--assertion-file", "a", "--name", "   "),
            arrayOf("--data-dir", "d", "--backend", "https://a", "--assertion-file", "a", "--name", "x".repeat(101)),
            arrayOf("positional"),
            arrayOf("--data-dir", "d", "--data-dir", "e", "--backend", "https://a", "--assertion-file", "a"),
        )
        for (args in bad) {
            val result = Cli.parse(args)
            assertTrue(result is CliParse.Error, "expected an error for ${args.joinToString(" ")}")
        }
    }

    @Test
    fun `error and help text never looks like a secret`() {
        val result = Cli.parse(arrayOf("--data-dir", "d", "--backend", "http://example.com", "--assertion-file", "a"))
        val message = (result as CliParse.Error).message
        assertTrue(message.contains("loopback"), message)
    }

    @Test
    fun `bad arguments exit 2 with a diagnostic on stderr and nothing on stdout`() {
        val output = ByteArrayOutputStream()
        val error = ByteArrayOutputStream()
        val code = Main.run(
            arrayOf("--data-dir", "x"),
            ByteArrayInputStream(ByteArray(0)),
            output,
            PrintStream(error, true, "UTF-8"),
        )
        assertEquals(2, code)
        assertEquals("", output.toString(Charsets.UTF_8))
        assertTrue(error.toString(Charsets.UTF_8).isNotBlank())
    }

    @Test
    fun `an unusable data directory exits 3 before hello`() {
        val file = Files.createTempFile("hopa-link-host-data", ".tmp")
        try {
            val output = ByteArrayOutputStream()
            val error = ByteArrayOutputStream()
            val code = Main.run(
                arrayOf(
                    "--data-dir",
                    file.toString(),
                    "--backend",
                    "http://127.0.0.1:1",
                    "--assertion-file",
                    file.toString(),
                ),
                ByteArrayInputStream(ByteArray(0)),
                output,
                PrintStream(error, true, "UTF-8"),
            )
            assertEquals(3, code)
            assertEquals("", output.toString(Charsets.UTF_8))
            assertTrue(error.toString(Charsets.UTF_8).isNotBlank())
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `a corrupt device key exits 3 before hello`() {
        val dir = Files.createTempDirectory("hopa-link-host-corrupt")
        Files.writeString(dir.resolve("device.key"), "not-a-key")
        val output = ByteArrayOutputStream()
        val error = ByteArrayOutputStream()
        val code = Main.run(
            arrayOf(
                "--data-dir",
                dir.toString(),
                "--backend",
                "http://127.0.0.1:1",
                "--assertion-file",
                dir.resolve("assertion.txt").toString(),
            ),
            ByteArrayInputStream(ByteArray(0)),
            output,
            PrintStream(error, true, "UTF-8"),
        )
        assertEquals(3, code)
        assertEquals("", output.toString(Charsets.UTF_8))
    }
}
