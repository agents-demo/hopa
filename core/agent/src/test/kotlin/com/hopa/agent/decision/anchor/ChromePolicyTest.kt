package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.MissionParser
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Chrome BrowserOpen (local file through Files) and BrowserUrl on the shipped anchor. */
class ChromePolicyTest {
    private val app = AnchorCatalog.load(listOf("chrome")).single()
    private val chrome = "com.android.chrome"
    private val files = "com.google.android.documentsui"
    private var now = 0L

    private fun newPolicy(goal: String) = AnchorDecisionPolicy(goal, listOf(app), clock = { now })

    private fun newMissionPolicy(goal: String) =
        AnchorDecisionPolicy(goal, listOf(app), mission = MissionParser.parse(app, goal), clock = { now })

    private fun screen(pkg: String, vararg children: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2179),
        app = pkg,
        tree = ObservationNode(ref = "root", type = "root", children = children.toList()),
    )

    private fun home() = screen(
        "com.google.android.apps.nexuslauncher",
        ObservationNode(ref = "app", text = "Chrome"),
    )

    private fun chromePage(url: String) = screen(
        chrome,
        ObservationNode(ref = "url", id = "$chrome:id/url_bar", text = url, clickable = true),
        ObservationNode(ref = "menu", id = "$chrome:id/menu_button", clickable = true),
        ObservationNode(ref = "toolbar", id = "$chrome:id/toolbar"),
    )

    private fun filesReady(filename: String = "task.html") = screen(
        files,
        ObservationNode(ref = "list", id = "$files:id/dir_list"),
        ObservationNode(ref = "crumb", id = "$files:id/breadcrumb_text", text = "Downloads"),
        ObservationNode(
            ref = "file_row",
            type = "androidx.cardview.widget.CardView",
            clickable = true,
            children = listOf(
                ObservationNode(ref = "file_title", id = "android:id/title", text = filename),
            ),
        ),
    )

    private fun chooser() = screen(
        "android",
        ObservationNode(ref = "alert", id = "miuix.stub:id/alertTitle", text = "Open with"),
        ObservationNode(ref = "grid", id = "android.miui:id/resolver_grid"),
        ObservationNode(
            ref = "chrome_row",
            type = "android.widget.LinearLayout",
            clickable = true,
            children = listOf(
                ObservationNode(ref = "chrome_label", id = "android:id/text1", text = "Chrome"),
            ),
        ),
    )

    private fun chromeHome() = screen(
        chrome,
        ObservationNode(ref = "search_box", id = "$chrome:id/search_box"),
        ObservationNode(
            ref = "search_box_text",
            id = "$chrome:id/search_box_text",
            text = "search or type web address",
            clickable = true,
        ),
        ObservationNode(ref = "feed", id = "$chrome:id/feed_stream_recycler_view"),
    )

    private fun chromeWelcome() = screen(
        chrome,
        ObservationNode(ref = "welcome_title", text = "Welcome to Chrome"),
        ObservationNode(ref = "add_account", text = "Add account to device", clickable = true),
        ObservationNode(
            ref = "use_without_account",
            id = "$chrome:id/signin_fre_dismiss_button",
            text = "Use without an account",
            clickable = true,
        ),
    )

    private fun chromeTerms() = screen(
        chrome,
        ObservationNode(ref = "terms_title", text = "Welcome to Chrome"),
        ObservationNode(
            ref = "accept_terms",
            id = "$chrome:id/terms_accept",
            text = "Accept & continue",
            clickable = true,
        ),
    )

    private fun chromeSignIn() = screen(
        chrome,
        ObservationNode(ref = "sync_title", text = "Turn on sync?"),
        ObservationNode(
            ref = "no_thanks",
            id = "$chrome:id/negative_button",
            text = "No thanks",
            clickable = true,
        ),
        ObservationNode(
            ref = "add_account",
            id = "$chrome:id/signin_fre_continue_button",
            text = "Add account",
            clickable = true,
        ),
    )

    private fun filePage() = chromePage(
        "content://com.android.providers.downloads.documents/document/msf%3A692",
    )

    private fun decide(goal: String, observation: Observation, policy: AnchorDecisionPolicy, step: Int): Decision {
        var current = step
        while (true) {
            val decision = runBlocking {
                policy.decide(
                    DecisionInput(context = TurnContext(goal = goal), observation = observation, step = current),
                ).decision
            }
            if (decision is Decision.Act && decision.action.kind == "ui.observe") {
                current++
                continue
            }
            if (decision is Decision.Act && decision.action.kind == "ui.wait") {
                now += decision.action.timeoutMs.toLong()
                current++
                continue
            }
            return decision
        }
    }

    @Test
    fun `the supplied Chrome prompts parse and route to the Chrome anchor`() {
        val open = MissionParser.parse(app, "Open Downloads/task.html")
        assertEquals("OK", open.status, open.reason)
        assertEquals("browser_open", open.kind)
        assertEquals("Downloads", open.variables["subfolder"])
        assertEquals("task.html", open.variables["filename"])

        val openWithFile = MissionParser.parse(app, "Open file Downloads/task.html")
        assertEquals("OK", openWithFile.status, openWithFile.reason)
        assertEquals("browser_open", openWithFile.kind)

        val site = MissionParser.parse(app, "Open site google.com")
        assertEquals("OK", site.status, site.reason)
        assertEquals("browser_url", site.kind)
        assertEquals("google.com", site.variables["url"])

        assertEquals("Chrome", AnchorCatalog.target(AnchorCatalog.load(), "Open Downloads/task.html")?.name)
        assertEquals("Chrome", AnchorCatalog.target(AnchorCatalog.load(), "Open site google.com")?.name)
    }

    @Test
    fun `opening a website uses the https deep link and finishes on the loaded page`() {
        val goal = "Open site google.com"
        val policy = newPolicy(goal)
        val open = decide(goal, chromePage("example.com"), policy, 0) as Decision.Act
        assertEquals("system.openLink", open.action.kind)
        assertEquals("https://google.com", open.action.url)

        val done = decide(goal, chromePage("google.com"), policy, 1)
        assertTrue(done is Decision.Say, "expected finish, got $done")
    }

    @Test
    fun `opening a local file launches Files, picks the file, chooses Chrome and finishes`() {
        val goal = "Open Downloads/task.html"
        val policy = newPolicy(goal)

        val launch = decide(goal, chromePage("example.com"), policy, 0) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(files, launch.action.app)

        val pickFile = decide(goal, filesReady(), policy, 1) as Decision.Act
        assertEquals("ui.tap", pickFile.action.kind)
        assertEquals("file_row", pickFile.action.ref)

        val pickChrome = decide(goal, chooser(), policy, 2) as Decision.Act
        assertEquals("ui.tap", pickChrome.action.kind)
        assertEquals("chrome_row", pickChrome.action.ref)

        val done = decide(goal, filePage(), policy, 3)
        assertTrue(done is Decision.Say, "expected finish, got $done")
    }

    @Test
    fun `tapping the file opens the local page directly without a chooser and finishes`() {
        val goal = "Open Downloads/task.html"
        val policy = newPolicy(goal)

        val pickFile = decide(goal, filesReady(), policy, 0) as Decision.Act
        assertEquals("ui.tap", pickFile.action.kind)
        assertEquals("file_row", pickFile.action.ref)

        val done = decide(goal, filePage(), policy, 1)
        assertTrue(done is Decision.Say, "expected finish on the directly opened file page, got $done")
    }

    @Test
    fun `a fresh Chrome launches first and gets through terms and sync before opening the file`() {
        val goal = "Open file Downloads/task.html"
        val policy = newMissionPolicy(goal)

        val launch = decide(goal, home(), policy, 0) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(chrome, launch.action.app)

        val accept = decide(goal, chromeTerms(), policy, 1) as Decision.Act
        assertEquals("ui.tap", accept.action.kind)
        assertEquals("accept_terms", accept.action.ref)

        val noThanks = decide(goal, chromeSignIn(), policy, 2) as Decision.Act
        assertEquals("ui.tap", noThanks.action.kind)
        assertEquals("no_thanks", noThanks.action.ref)

        val openFiles = decide(goal, chromeHome(), policy, 3) as Decision.Act
        assertEquals("ui.launch", openFiles.action.kind)
        assertEquals(files, openFiles.action.app)

        val pickFile = decide(goal, filesReady(), policy, 4) as Decision.Act
        assertEquals("ui.tap", pickFile.action.kind)
        assertEquals("file_row", pickFile.action.ref)

        val done = decide(goal, filePage(), policy, 5)
        assertTrue(done is Decision.Say, "expected finish after first-run onboarding, got $done")
    }

    @Test
    fun `a fresh Chrome welcome screen is dismissed once and the file is then opened from Files`() {
        val goal = "Open file Downloads/task.html"
        val policy = newMissionPolicy(goal)

        val launch = decide(goal, home(), policy, 0) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(chrome, launch.action.app)

        val dismiss = decide(goal, chromeWelcome(), policy, 1) as Decision.Act
        assertEquals("ui.tap", dismiss.action.kind)
        assertEquals("use_without_account", dismiss.action.ref)

        val openFiles = decide(goal, chromeHome(), policy, 2) as Decision.Act
        assertEquals("ui.launch", openFiles.action.kind)
        assertEquals(files, openFiles.action.app)

        val pickFile = decide(goal, filesReady(), policy, 3) as Decision.Act
        assertEquals("ui.tap", pickFile.action.kind)
        assertEquals("file_row", pickFile.action.ref)

        val done = decide(goal, filePage(), policy, 4)
        assertTrue(done is Decision.Say, "expected finish after first-run onboarding, got $done")
    }

    @Test
    fun `a chat turn launches Chrome first so a fresh first-run screen is cleared before Files`() {
        val goal = "Open Downloads/task.html"
        val parsed = MissionParser.parse(app, goal)
        val policy = AnchorDecisionPolicy(goal, listOf(app), mission = parsed, clock = { now })
        val launch = decide(goal, home(), policy, 0) as Decision.Act
        assertEquals("ui.launch", launch.action.kind)
        assertEquals(chrome, launch.action.app)

        val accept = decide(goal, chromeTerms(), policy, 1) as Decision.Act
        assertEquals("accept_terms", accept.action.ref)
        val noThanks = decide(goal, chromeSignIn(), policy, 2) as Decision.Act
        assertEquals("no_thanks", noThanks.action.ref)
        val openFiles = decide(goal, chromeHome(), policy, 3) as Decision.Act
        assertEquals("ui.launch", openFiles.action.kind)
        assertEquals(files, openFiles.action.app)

        val pickFile = decide(goal, filesReady(), policy, 4) as Decision.Act
        assertEquals("file_row", pickFile.action.ref)
        val pickChrome = decide(goal, chooser(), policy, 5) as Decision.Act
        assertEquals("chrome_row", pickChrome.action.ref)
        val done = decide(goal, filePage(), policy, 6)
        assertTrue(done is Decision.Say, "expected finish, got $done")
    }

    @Test
    fun `a missing file in Files hands the step to the model`() {
        val goal = "Open file Downloads/missing.html"
        val policy = newPolicy(goal)
        val noPath = decide(goal, filesReady("other.html"), policy, 0)
        assertTrue(noPath is Decision.NoPath, "expected NoPath, got $noPath")
    }
}
