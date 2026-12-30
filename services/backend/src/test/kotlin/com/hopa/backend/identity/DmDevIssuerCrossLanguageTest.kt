package com.hopa.backend.identity

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.fail
import org.junit.jupiter.api.io.TempDir

/**
 * Cross-language check: an assertion minted by the Python dev issuer
 * (`services/dm-plugin`) must pass the real Kotlin verifier and JWKS loader.
 *
 * Set DM_HOPA_PYTHON (or HOPA_DM_PYTHON) to a Python interpreter that can
 * import cryptography; otherwise the test tries services/dm-plugin/.venv and
 * then python3 with services/dm-plugin/src on PYTHONPATH. If no suitable
 * interpreter exists the test is skipped so the backend suite can run without
 * Python crypto.
 */
class DmDevIssuerCrossLanguageTest {
    private val subject = "local-principal"
    private val issuer = "http://127.0.0.1:18094"

    @Test
    fun `an assertion signed by the Python dev issuer is accepted by the real verifier`(
        @TempDir tempDir: Path,
    ) {
        val repoRoot = findRepoRoot()
        val python = findPython(repoRoot)
        if (python == null) {
            Assumptions.assumeTrue(false, SKIP_REASON)
            return
        }

        val issuerDir = tempDir.resolve("issuer")
        val init = runCli(repoRoot, python, "init", "--dir", issuerDir.toString())
        assertEquals(0, init.exitCode, "init failed:\n${init.output}")

        val sign = runCli(
            repoRoot,
            python,
            "sign",
            "--dir",
            issuerDir.toString(),
            "--subject",
            subject,
            "--issuer",
            issuer,
        )
        assertEquals(0, sign.exitCode, "sign failed:\n${sign.output}")
        val assertion = sign.output.trim()
        assertTrue(
            assertion.count { it == '.' } == 2,
            "sign did not print one compact JWT",
        )

        val jwks = DmJwks.fromFile(issuerDir.resolve("jwks.json"))
        val verifier = DmAssertionVerifier(issuer = issuer, keys = jwks)
        val result = verifier.verify(assertion, MemoryAssertionUsesStore())
        val accepted = result as? DmVerification.Accepted
            ?: fail("expected the Kotlin verifier to accept the Python assertion, got $result")
        assertEquals(subject, accepted.identity.subject)
        assertEquals(issuer, accepted.identity.issuer)
        assertNull(accepted.identity.name)

        val segments = assertion.split('.')
        val signature = segments[2]
        val flipped = (if (signature.first() == 'A') 'B' else 'A') + signature.drop(1)
        val tampered = "${segments[0]}.${segments[1]}.$flipped"
        val tamperedResult = verifier.verify(tampered, MemoryAssertionUsesStore())
        assertEquals(
            DmRejectReason.SIGNATURE,
            (tamperedResult as? DmVerification.Rejected)?.reason,
        )
    }

    private data class PythonCandidate(val executable: String, val pythonPath: String)

    private data class CliResult(val exitCode: Int, val output: String)

    private class MemoryAssertionUsesStore : AssertionUsesStore {
        private val rows = mutableMapOf<String, Instant>()

        override fun recordIfUnused(jti: String, expiresAt: Instant, now: Instant): Boolean {
            rows.entries.removeAll { !it.value.isAfter(now) }
            if (jti in rows) return false
            rows[jti] = expiresAt
            return true
        }
    }

    private fun findRepoRoot(): Path {
        var dir: Path? = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize()
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("services/dm-plugin/pyproject.toml"))) return dir
            dir = dir.parent
        }
        error("cannot find repository root from ${System.getProperty("user.dir")}")
    }

    private fun findPython(repoRoot: Path): PythonCandidate? {
        val sourcePath = repoRoot.resolve("services/dm-plugin/src").toString()
        val env = System.getenv()
        val candidates = mutableListOf<PythonCandidate>()
        listOf("DM_HOPA_PYTHON", "HOPA_DM_PYTHON").forEach { name ->
            val value = env[name]?.takeIf { it.isNotBlank() }
            if (value != null) candidates += PythonCandidate(value, sourcePath)
        }
        val venvPython = repoRoot.resolve("services/dm-plugin/.venv/bin/python")
        if (Files.isExecutable(venvPython)) {
            candidates += PythonCandidate(venvPython.toString(), sourcePath)
        }
        candidates += PythonCandidate("python3", sourcePath)
        return candidates.firstOrNull { canImport(it, repoRoot) }
    }

    private fun canImport(candidate: PythonCandidate, repoRoot: Path): Boolean {
        val process = ProcessBuilder(
            candidate.executable,
            "-c",
            "import cryptography, dm_hopa.dev_issuer",
        ).directory(repoRoot.toFile())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .apply { configureEnvironment(candidate) }
            .start()
        val finished = process.waitFor(15, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            process.waitFor()
            return false
        }
        return process.exitValue() == 0
    }

    private fun runCli(
        repoRoot: Path,
        python: PythonCandidate,
        vararg args: String,
    ): CliResult {
        val command = listOf(python.executable, "-m", "dm_hopa.dev_issuer") + args
        val process = ProcessBuilder(command)
            .directory(repoRoot.toFile())
            .redirectErrorStream(true)
            .apply { configureEnvironment(python) }
            .start()
        val finished = process.waitFor(30, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            process.waitFor()
            error("dev issuer command timed out: ${command.joinToString(" ")}")
        }
        val output = process.inputStream.readAllBytes().toString(StandardCharsets.UTF_8)
        return CliResult(process.exitValue(), output)
    }

    private fun ProcessBuilder.configureEnvironment(python: PythonCandidate) {
        val existing = environment()["PYTHONPATH"]?.takeIf { it.isNotBlank() }
        environment()["PYTHONPATH"] = if (existing == null) {
            python.pythonPath
        } else {
            python.pythonPath + File.pathSeparator + existing
        }
    }

    private companion object {
        const val SKIP_REASON =
            "Cross-language dev issuer test skipped: no Python interpreter could import " +
                "cryptography and dm_hopa.dev_issuer. Set DM_HOPA_PYTHON to a Python with " +
                "cryptography, or create services/dm-plugin/.venv."
    }
}
