package com.hopa.spaces

import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpaceValidatorTest {
    private val valid = """
        <!doctype html>
        <html><head><title>Tap</title></head>
        <body><button onclick="this.textContent='ok'">Tap</button></body></html>
    """.trimIndent()

    @Test
    fun `a plain page is accepted and gets a CSP`() {
        assertNull(SpaceValidator.problem(valid))
        val safe = SpaceValidator.sanitize(valid)
        assertTrue(safe.contains("Content-Security-Policy"))
        assertTrue(safe.contains("default-src 'none'"))
    }

    @Test
    fun `frames and external resources are rejected`() {
        assertTrue(
            SpaceValidator.problem("<!doctype html><html><iframe src='x'></iframe></html>")!!
                .contains("frame"),
        )
        assertTrue(
            SpaceValidator.problem("<!doctype html><html><img src='https://x/y.png'></html>")!!
                .contains("external"),
        )
        assertTrue(
            SpaceValidator.problem("<!doctype html><html><script src='a.js'></script></html>")!!
                .contains("remote script"),
        )
        assertTrue(
            SpaceValidator.problem("<!doctype html><html><script>fetch('https://x')</script></html>")!!
                .contains("network"),
        )
    }

    @Test
    fun `a cut-off page is rejected`() {
        val cut = "<!doctype html><html><body><style>.card{color:#fff" // no closing tags
        assertTrue(SpaceValidator.problem(cut)!!.contains("cut off"))
    }

    @Test
    fun `a page with no controls is rejected`() {
        val text =
            "<!doctype html><html><body><h1>Coming soon</h1><p>Nothing here yet.</p></body></html>"
        assertTrue(SpaceValidator.problem(text)!!.contains("nothing to tap"))
    }

    @Test
    fun `a script-driven canvas is accepted`() {
        val canvas = "<!doctype html><html><body><canvas id=\"game\"></canvas>" +
            "<script>document.getElementById('game').addEventListener('click', () => {});</script>" +
            "</body></html>"
        assertNull(SpaceValidator.problem(canvas))
    }

    @Test
    fun `a page over the limit is rejected`() {
        val huge = "<!doctype html><html><body>" +
            "x".repeat(SpaceValidator.MAX_BYTES) +
            "</body></html>"
        assertTrue(SpaceValidator.problem(huge)!!.contains("large"))
    }

    @Test
    fun `a weaker CSP is replaced`() {
        val weak = valid.replace(
            "<head>",
            """<head><meta http-equiv="Content-Security-Policy" content="default-src *">""",
        )
        val safe = SpaceValidator.sanitize(weak)
        assertTrue(safe.contains("default-src 'none'"))
        assertTrue(!safe.contains("default-src *"))
    }
}
