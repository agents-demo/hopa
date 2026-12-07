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
    fun `a tool intent rejects a game HUD`() {
        val clicker = """
            <!doctype html><html><body>
            <div><span>SCORE</span><b>0</b><span>COMBO</span></div>
            <button>Upgrade</button><p>Level up to ship faster.</p>
            </body></html>
        """.trimIndent()
        val problem = SpaceValidator.problem(clicker, SpaceKind.TOOL)
        assertTrue(problem != null && problem.contains("game"))
    }

    @Test
    fun `a tool intent accepts a plain tool`() {
        val tool = """
            <!doctype html><html><body>
            <input id="name"><button>Add</button><ul id="items"></ul>
            </body></html>
        """.trimIndent()
        assertNull(SpaceValidator.problem(tool, SpaceKind.TOOL))
    }

    @Test
    fun `a game intent still allows the HUD`() {
        val game = """
            <!doctype html><html><body>
            <div><span>SCORE</span><b>0</b></div><button>Restart</button>
            </body></html>
        """.trimIndent()
        assertNull(SpaceValidator.problem(game, SpaceKind.GAME))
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
