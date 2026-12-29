package com.hopa.decision.task

import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.MissionParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * The single app-tasks JSON catalog and the one-app tool: structured tasks
 * resolve to validated arguments, ordered channel plans and an anchor fallback
 * mission; invalid values never produce an action.
 */
class AppTaskCatalogTest {
    private val catalog = AppTaskCatalog.load()
    private val tool = AppTaskTool(catalog)
    private val now = LocalDate.of(2026, 11, 29)
    private val anchors = AnchorCatalog.load().associateBy { it.id }

    @Test
    fun `gmail send resolves one mailto intent and a parseable anchor mission`() {
        val resolved = catalog.resolve(
            AppTask(
                app = "gmail",
                task = "send",
                arguments = mapOf("to" to "a@b.com", "subject" to "Lunch", "body" to "see you at 1"),
            ),
            now,
        )!!
        assertTrue(resolved.ok, resolved.problems.toString())
        val channel = resolved.channels.single()
        assertEquals("intent", channel.channelType)
        assertEquals("android.intent.action.SENDTO", channel.androidAction)
        assertEquals(
            "mailto:a%40b.com?subject=Lunch&body=see%20you%20at%201",
            channel.toAction().url,
        )
        assertEquals(setOf("s8"), channel.landing)
        val parsed = MissionParser.parse(anchors.getValue("gmail"), resolved.anchorMission)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("send", parsed.kind)
    }

    @Test
    fun `a contact name has no mailto channel and stays on the anchor`() {
        val resolved = catalog.resolve(
            AppTask(
                app = "gmail",
                task = "send",
                arguments = mapOf("to" to "Dana Cohen", "subject" to "Lunch", "body" to "see you at 1"),
            ),
            now,
        )!!
        assertTrue(resolved.ok, resolved.problems.toString())
        assertTrue(resolved.channels.isEmpty())
        assertTrue(resolved.anchorMission.isNotBlank())
    }

    @Test
    fun `maps directions carry the mode into the URL landing states and mission`() {
        val transit = catalog.resolve(
            AppTask(
                app = "maps",
                task = "navigate",
                arguments = mapOf("src" to "Haifa", "dst" to "Tel Aviv", "mode" to "transit"),
            ),
            now,
        )!!
        assertTrue(transit.ok, transit.problems.toString())
        val channel = transit.channels.single()
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&origin=Haifa&destination=Tel%20Aviv&travelmode=transit",
            channel.toAction().url,
        )
        assertEquals(anchors.getValue("maps").modeTerminals.getValue("transit"), channel.landing)
        assertTrue(channel.satisfiesTyped)
        val parsed = MissionParser.parse(anchors.getValue("maps"), transit.anchorMission)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("navigate", parsed.kind)

        val unsupported = catalog.resolve(
            AppTask("maps", "navigate", mapOf("src" to "Haifa", "dst" to "Tel Aviv", "mode" to "helicopter")),
            now,
        )!!
        assertFalse(unsupported.ok)
        assertTrue(unsupported.channels.isEmpty())

        val open = catalog.resolve(AppTask("maps", "open_app"), now)!!
        assertTrue(open.ok, open.problems.toString())
        assertEquals("https://www.google.com/maps", open.channels.single().toAction().url)
        assertEquals(setOf("s1"), open.channels.single().landing)

        val timeline = catalog.resolve(AppTask("maps", "open_timeline"), now)!!
        assertTrue(timeline.ok, timeline.problems.toString())
        assertEquals("https://www.google.com/maps/timeline", timeline.channels.single().toAction().url)
        assertEquals(setOf("s69"), timeline.channels.single().landing)

        val settings = catalog.resolve(AppTask("maps", "open_settings"), now)!!
        assertTrue(settings.ok, settings.problems.toString())
        assertTrue(settings.channels.isEmpty())
        val settingsMission = MissionParser.parse(anchors.getValue("maps"), settings.anchorMission)
        assertEquals("OK", settingsMission.status, settingsMission.reason)
        assertEquals("open_settings", settingsMission.kind)
    }

    @Test
    fun `calendar add event lists the deeplink then the internal api and a parseable mission`() {
        val resolved = catalog.resolve(
            AppTask("calendar", "add_event", mapOf("title" to "my birthday", "date" to "2/7/2027")),
            now,
        )!!
        assertTrue(resolved.ok, resolved.problems.toString())
        assertEquals(listOf("deeplink", "api"), resolved.channels.map { it.channelType })
        assertEquals(
            "https://calendar.google.com/calendar/event?action=TEMPLATE" +
                "&text=my%20birthday&dates=20270207T090000/20270207T100000",
            resolved.channels[0].toAction().url,
        )
        assertEquals(setOf("a3"), resolved.channels[0].landing)
        assertEquals(setOf("a6"), resolved.channels[0].progress)
        assertEquals("system.addEvent", resolved.channels[1].toAction().kind)
        assertEquals("my birthday|2027-02-07T09:00", resolved.channels[1].toAction().text)
        val parsed = MissionParser.parse(anchors.getValue("calendar"), resolved.anchorMission)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("add_event", parsed.kind)
    }

    @Test
    fun `calendar month links resolve the device date and day queries stay on the UI anchor`() {
        val today = catalog.resolve(AppTask("calendar", "events_today"), now)!!
        assertTrue(today.ok, today.problems.toString())
        assertTrue(today.channels.isEmpty())
        val tomorrow = catalog.resolve(AppTask("calendar", "events_tomorrow"), now)!!
        assertTrue(tomorrow.ok, tomorrow.problems.toString())
        assertTrue(tomorrow.channels.isEmpty())

        val month = catalog.resolve(AppTask("calendar", "show_month", mapOf("week" to "second")), now)!!
        assertTrue(month.ok, month.problems.toString())
        assertEquals(
            "https://calendar.google.com/calendar/r/month/2026/12/1",
            month.channels.single().toAction().url,
        )
        assertEquals(setOf("s3"), month.channels.single().landing)

        val rest = catalog.resolve(AppTask("calendar", "events_this_month"), now)!!
        assertTrue(rest.ok, rest.problems.toString())
        assertEquals(
            "https://calendar.google.com/calendar/r/month/2026/11/29",
            rest.channels.single().toAction().url,
        )
        assertEquals(setOf("s1"), rest.channels.single().landing)

        val open = catalog.resolve(AppTask("calendar", "open_app"), now)!!
        assertTrue(open.ok, open.problems.toString())
        assertEquals("https://calendar.google.com/calendar/r/", open.channels.single().toAction().url)
        assertEquals(setOf("s1"), open.channels.single().landing)
    }

    @Test
    fun `whatsapp links are raw URLs and wrong link prefixes get no channel`() {
        val link = "https://chat.whatsapp.com/ABCDEF123456"
        val resolved = catalog.resolve(AppTask("whatsapp", "join_group", mapOf("link" to link)), now)!!
        assertTrue(resolved.ok, resolved.problems.toString())
        assertEquals(link, resolved.channels.single().toAction().url)
        assertEquals(setOf("s39"), resolved.channels.single().landing)

        val wrong = catalog.resolve(
            AppTask("whatsapp", "join_group", mapOf("link" to "https://example.com/group")),
            now,
        )!!
        assertTrue(wrong.ok, wrong.problems.toString())
        assertTrue(wrong.channels.isEmpty())

        val share = catalog.resolve(AppTask("whatsapp", "share_text", mapOf("message" to "Meeting moved")), now)!!
        assertEquals("system.share", share.channels.single().toAction().kind)
        assertEquals("com.whatsapp", share.channels.single().toAction().app)
    }

    @Test
    fun `the generic anchor task passes the request through and validates it`() {
        val resolved = catalog.resolve(
            AppTask("agoda", "anchor", mapOf("request" to "list my hotel reservations")),
            now,
        )!!
        assertTrue(resolved.ok, resolved.problems.toString())
        assertTrue(resolved.channels.isEmpty())
        assertEquals("list my hotel reservations", resolved.anchorMission)
        assertTrue(resolved.anchorKind.isEmpty())

        val missing = catalog.resolve(AppTask("agoda", "anchor", emptyMap()), now)!!
        assertFalse(missing.ok)
        assertTrue(missing.problems.single().contains("request is required"))
    }

    @Test
    fun `unknown apps and tasks are rejected without a channel`() {
        assertNull(catalog.resolve(AppTask("not-an-app", "send"), now))
        val unknownTask = catalog.resolve(AppTask("gmail", "not-a-task"), now)!!
        assertFalse(unknownTask.ok)
        assertTrue(unknownTask.channels.isEmpty())
    }

    @Test
    fun `the mission resolver maps parsed variables and abstains on an unsupported mode`() {
        val maps = anchors.getValue("maps")
        val parsed = MissionParser.parse(maps, "navigate from Haifa to Tel Aviv by bus")
        assertEquals("OK", parsed.status)
        val resolved = tool.resolveForAnchor("maps", "navigate", parsed.variables, "transit", now)!!
        assertEquals("transit", resolved.channels.single().toAction().url?.substringAfter("travelmode="))
        assertNull(tool.resolveForAnchor("maps", "navigate", parsed.variables, "unsupported", now))
    }

    @Test
    fun `api channels use provider and operation only when the host makes them available`() {
        val custom = AppTaskCatalog.parse(
            """
            {"schemaVersion":"1","apps":[{"id":"demo","name":"Demo","package":"com.demo",
              "anchor":"demo","tasks":[{
                "id":"lookup","description":"Look up a value",
                "params":{"id":{"type":"text","example":"42"}},
                "channels":[
                  {"type":"deeplink","action":"system.openLink",
                    "url":"https://demo.example/item/{id}","landing":["s1"]},
                  {"type":"api","action":"api.call","provider":"demo","operation":"getItem",
                    "parameters":{"id":"{id}"},"landing":["s1"]}
                ],
                "anchor":{"kind":"lookup","mission":"look up {id}"}
              }]}]}
            """.trimIndent(),
        )
        val withApi = AppTaskTool(
            custom,
            apiAvailable = { true },
        ).resolve(AppTask("demo", "lookup", mapOf("id" to "42")))!!
        assertEquals(listOf("deeplink", "api"), withApi.channels.map { it.channelType })
        val api = withApi.channels[1].toAction()
        assertEquals("api.call", api.kind)
        assertEquals("demo", api.app)
        assertEquals("getItem", api.ref)
        assertEquals("{\"id\":\"42\"}", api.text)

        val withoutApi = AppTaskTool(custom, apiAvailable = { it.channelType != "api" })
            .resolve(AppTask("demo", "lookup", mapOf("id" to "42")))!!
        assertEquals(listOf("deeplink"), withoutApi.channels.map { it.channelType })
    }

    @Test
    fun `the prompt digest lists tasks and arguments but no URLs or payloads`() {
        val digest = catalog.promptDigest()
        assertTrue(digest.contains("- gmail — Gmail"), digest)
        assertTrue(digest.contains("send(to: recipient, subject: text, body: text)"), digest)
        assertTrue(digest.contains("maps"), digest)
        assertTrue(digest.contains("mode: default|car|walk|transit|bicycle?"), digest)
        assertFalse(digest.contains("https://"), digest)
        assertFalse(digest.contains("mailto:"), digest)
        assertFalse(digest.contains("system.openLink"), digest)
    }
}
