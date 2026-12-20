package com.hopa.decision.anchor

import com.hopa.contracts.wire.ObservationNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class AnchorIntentTest {
    private val apps = AnchorCatalog.load().associateBy { it.id }
    private val gmail = apps.getValue("gmail")
    private val maps = apps.getValue("maps")
    private val calendar = apps.getValue("calendar")
    private val agoda = apps.getValue("agoda")
    private val instagram = apps.getValue("instagram")
    private val whatsapp = apps.getValue("whatsapp")
    private val now = LocalDate.of(2026, 11, 29)

    private fun intent(app: AnchorApp, prompt: String, mode: String? = null): AnchorIntent? {
        val parsed = MissionParser.parse(app, prompt)
        assertEquals("OK", parsed.status, parsed.reason)
        return AnchorIntents.forMission(app, parsed.kind.orEmpty(), parsed.variables, mode, now)
    }

    @Test
    fun `gmail send becomes a prefill-only mailto link`() {
        val send = intent(gmail, "send an email to a@b.com with subject Lunch saying see you at 1")!!
        assertEquals("mailto:a%40b.com?subject=Lunch&body=see%20you%20at%201", send.url)
        assertEquals("android.intent.action.SENDTO", send.androidAction)
        assertEquals(setOf("s8"), send.landing)
        assertEquals("system.openLink", send.toAction().kind)
        assertEquals("mailto:a%40b.com?subject=Lunch&body=see%20you%20at%201", send.toAction().url)

        // A contact name is not an email address: leave it to the UI recipient picker.
        assertNull(intent(gmail, "send an email to Dana Cohen with subject Lunch saying see you at 1"))
        // Search has no documented Gmail deep link; keep the UI flow.
        assertNull(intent(gmail, "find the email from Google"))

        val inbox = intent(gmail, "check my gmail inbox")!!
        assertEquals("https://mail.google.com/mail/u/0/#inbox", inbox.url)
        assertEquals(setOf("s1"), inbox.landing)
    }

    @Test
    fun `maps directions and search links carry the explicit values`() {
        val car = intent(maps, "navigate from Haifa to Tel Aviv by car", "car")!!
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&origin=Haifa&destination=Tel%20Aviv&travelmode=driving",
            car.url,
        )
        assertEquals(maps.modeTerminals.getValue("car"), car.landing)
        assertTrue(car.satisfiesTyped)

        val transit = intent(maps, "navigate from Haifa to Tel Aviv by bus", "transit")!!
        assertTrue(transit.url.orEmpty().endsWith("&travelmode=transit"))
        val walk = intent(maps, "navigate from Haifa to Tel Aviv by walking", "walk")!!
        assertTrue(walk.url.orEmpty().endsWith("&travelmode=walking"))
        val bike = intent(maps, "navigate from Haifa to Tel Aviv by bicycle", "bicycle")!!
        assertTrue(bike.url.orEmpty().endsWith("&travelmode=bicycling"))
        val default = intent(maps, "navigate from Haifa to Tel Aviv", "default")!!
        assertTrue(default.url.orEmpty().endsWith("&travelmode=driving"))

        // An unsupported mode never gets a deep link: the engine abstains.
        assertNull(intent(maps, "navigate from Haifa to Tel Aviv by helicopter", "unsupported"))

        val search = intent(maps, "search for coffee near me")!!
        assertEquals("https://www.google.com/maps/search/?api=1&query=coffee%20near%20me", search.url)
        assertEquals(setOf("s64"), search.landing)
        assertNull(search.toAction().app?.let { it.takeIf { app -> app != "com.google.android.apps.maps" } })
    }

    @Test
    fun `calendar day links and the event template link`() {
        val today = intent(calendar, "Do I have any events today?")!!
        assertEquals("https://calendar.google.com/calendar/r/day/2026/11/29", today.url)
        assertEquals(setOf("s4"), today.landing)
        val tomorrow = intent(calendar, "What's on my calendar tomorrow?")!!
        assertEquals("https://calendar.google.com/calendar/r/day/2026/11/30", tomorrow.url)
        assertEquals(setOf("s5"), tomorrow.landing)

        val add = intent(calendar, "Open calendar and add my birthday in 2/7/2027")!!
        assertEquals(
            "https://calendar.google.com/calendar/event?action=TEMPLATE" +
                "&text=my%20birthday&dates=20270207T090000/20270207T100000",
            add.url,
        )
        assertEquals(setOf("a3"), add.landing)
        assertEquals(setOf("a6"), add.progress)

        // No documented deep link reaches the month/week/schedule view directly.
        assertNull(intent(calendar, "Show me the second week of next month"))
        assertNull(intent(calendar, "When is my next appointment?"))
        assertNull(intent(calendar, "Show me events next week"))
    }

    @Test
    fun `agoda has no documented mission deep link`() {
        assertNull(intent(agoda, "List my hotel reservations"))
        assertNull(intent(agoda, "List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026"))
    }

    @Test
    fun `instagram app links cover profile post hashtag location story and home`() {
        val profile = intent(instagram, "Open the Instagram profile of instagram")!!
        assertEquals("https://www.instagram.com/instagram/", profile.url)
        assertEquals("com.instagram.android", profile.packageName)
        assertEquals(setOf("s2", "s14"), profile.landing)
        assertEquals(
            "https://www.instagram.com/natgeo/",
            intent(instagram, "How many followers does natgeo have?")!!.url,
        )
        assertEquals(
            "https://www.instagram.com/instagram/",
            intent(instagram, "Like instagram's latest Instagram post")!!.url,
        )
        assertEquals(
            "https://www.instagram.com/natgeo/",
            intent(instagram, "Follow natgeo on Instagram")!!.url,
        )

        val post = intent(instagram, "Open post C8xQh2JpV3a on Instagram")!!
        assertEquals("https://www.instagram.com/p/C8xQh2JpV3a/", post.url)
        assertEquals(setOf("s8"), post.landing)

        val tag = intent(instagram, "Show Instagram hashtag coffee")!!
        assertEquals("https://www.instagram.com/explore/tags/coffee/", tag.url)
        assertEquals(setOf("s30"), tag.landing)

        val location = intent(instagram, "Open Instagram location 213385402")!!
        assertEquals("https://www.instagram.com/explore/locations/213385402/", location.url)
        assertEquals(setOf("s31"), location.landing)

        val story = intent(instagram, "Open the Instagram story camera")!!
        assertEquals("https://www.instagram.com/create/story", story.url)
        assertEquals(setOf("s18"), story.landing)

        val home = intent(instagram, "Open Instagram")!!
        assertEquals("https://www.instagram.com/", home.url)
        assertEquals(setOf("s1"), home.landing)
        assertEquals(home.url, intent(instagram, "Show me the latest posts in my Instagram feed")!!.url)
    }

    @Test
    fun `instagram text share to Direct uses the existing share action`() {
        val share = intent(instagram, "Share Meet me at 7pm to Instagram Direct")!!
        assertEquals("android.intent.action.SEND", share.androidAction)
        assertEquals("system.share", share.toAction().kind)
        assertEquals("com.instagram.android", share.toAction().app)
        assertEquals("Meet me at 7pm", share.toAction().text)
        assertEquals(setOf("s25"), share.landing)
    }

    @Test
    fun `instagram custom schemes and media shares stay on the UI anchor`() {
        // Observed custom schemes are not in AppLinks; media share intents need
        // a typed capability HOPA does not have yet.
        assertNull(intent(instagram, "Open my Instagram Direct inbox"))
        assertNull(intent(instagram, "Open the Instagram Reels camera"))
        assertNull(intent(instagram, "Open Instagram create post"))
        assertNull(intent(instagram, "Open Instagram share"))
        assertNull(intent(instagram, "Search for coffee shops in Tel Aviv on Instagram"))
        assertNull(intent(instagram, "Post C:\\tmp\\photo.jpg to my Instagram feed"))
        assertNull(intent(instagram, "Share C:\\tmp\\photo.jpg to my Instagram Story"))
    }

    @Test
    fun `whatsapp documented links and text share`() {
        val send = intent(whatsapp, "Send a WhatsApp message to 14155550100 saying \"Running 10 minutes late\"")!!
        assertEquals("https://wa.me/14155550100?text=Running%2010%20minutes%20late", send.url)
        assertEquals("com.whatsapp", send.packageName)
        assertEquals("com.whatsapp", send.toAction().app)
        assertEquals(setOf("s33"), send.landing)

        val chat = intent(whatsapp, "Open a WhatsApp chat with 14155550100")!!
        assertEquals("https://wa.me/14155550100", chat.url)
        assertEquals(setOf("s31", "s32"), chat.landing)

        val share = intent(whatsapp, "Share \"Meeting moved to 3pm\" on WhatsApp")!!
        assertEquals("android.intent.action.SEND", share.androidAction)
        assertEquals("system.share", share.toAction().kind)
        assertEquals("com.whatsapp", share.toAction().app)
        assertEquals("Meeting moved to 3pm", share.toAction().text)
        assertEquals(setOf("s30"), share.landing)

        val prefilled = intent(whatsapp, "Open WhatsApp with \"I'm outside\" prefilled")!!
        assertEquals("whatsapp://send?text=I%27m%20outside", prefilled.url)
        assertEquals(setOf("s30"), prefilled.landing)

        assertEquals(
            "https://chat.whatsapp.com/ABCDEF123456",
            intent(whatsapp, "Join the WhatsApp group at https://chat.whatsapp.com/ABCDEF123456")!!.url,
        )
        assertEquals(
            setOf("s40", "s41", "s42"),
            intent(whatsapp, "Open the WhatsApp channel https://www.whatsapp.com/channel/0029Va1234567890")!!.landing,
        )
        assertEquals(
            setOf("s43"),
            intent(whatsapp, "Open the WhatsApp event https://event.whatsapp.com/v1/abc123")!!.landing,
        )
        assertEquals(
            setOf("s1", "s46"),
            intent(whatsapp, "Open the WhatsApp call link https://call.whatsapp.com/voice/abc123")!!.landing,
        )
    }

    @Test
    fun `whatsapp media shares and UI-only prompts stay on the UI anchor`() {
        assertNull(intent(whatsapp, "Send C:\\Users\\me\\Pictures\\beach.jpg to a WhatsApp contact"))
        assertNull(intent(whatsapp, "Share C:\\Users\\me\\Pictures\\beach.jpg to WhatsApp Status"))
        assertNull(intent(whatsapp, "Send beach.jpg to Alice on WhatsApp"))
        assertNull(intent(whatsapp, "Share beach.jpg with caption \"Weekend\" to WhatsApp Status"))
        assertNull(intent(whatsapp, "Search WhatsApp for \"Alice\""))
        assertNull(intent(whatsapp, "Read the latest message from Alice on WhatsApp"))
        assertNull(intent(whatsapp, "Show unread WhatsApp messages"))
        assertNull(intent(whatsapp, "Send \"On my way\" to Alice on WhatsApp"))
        assertNull(intent(whatsapp, "Reply to Alice with \"See you at 6\""))
        assertNull(intent(whatsapp, "Post a WhatsApp Status saying \"Back in 10\""))
        assertNull(intent(whatsapp, "Show me the latest WhatsApp Status from Alice"))
        assertNull(intent(whatsapp, "Create a WhatsApp group called \"Trip 2026\" with Alice and Bob"))
        assertNull(intent(whatsapp, "Start a video call with Alice on WhatsApp"))
        assertNull(intent(whatsapp, "Mute the WhatsApp chat with Alice for 8 hours"))
        assertNull(intent(whatsapp, "Save 14155550100 as \"Delivery\" in WhatsApp"))
        assertNull(intent(whatsapp, "Turn off WhatsApp read receipts"))
    }

    @Test
    fun `checked conditions distinguish toggle states`() {
        val id = "com.whatsapp:id/"
        val on = ScreenMatcher.flatten(
            ObservationNode(
                children = listOf(
                    ObservationNode(id = id + "read_receipts_privacy_switch", checked = true),
                ),
            ),
        )
        val off = ScreenMatcher.flatten(
            ObservationNode(
                children = listOf(
                    ObservationNode(id = id + "read_receipts_privacy_switch", checked = false),
                ),
            ),
        )
        val checked = listOf(Condition(kind = "checked_id", values = listOf("read_receipts_privacy_switch")))
        val unchecked = listOf(Condition(kind = "unchecked_id", values = listOf("read_receipts_privacy_switch")))
        assertTrue(ScreenMatcher.holds(checked, on, emptyMap()))
        assertTrue(ScreenMatcher.holds(unchecked, off, emptyMap()))
        assertTrue(!ScreenMatcher.holds(checked, off, emptyMap()))
    }

    @Test
    fun `text comparison trims the non-breaking space Gmail adds to a prefilled body`() {
        assertEquals("Test", ScreenMatcher.normalize("Test\u00a0"))
        assertEquals("see you at 1", ScreenMatcher.normalize("  see you at 1 "))
    }
}
