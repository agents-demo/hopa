package com.hopa.decision.anchor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Cross-app routing against the FULL shipped catalog: one anchor app may only
 * claim a goal when no other anchor's pattern also matches it (the planner
 * decides between them), and a goal no anchor covers is never claimed. A
 * greedy pattern in catalog order must not hijack another app's goal or an
 * everyday prompt.
 */
class AnchorCatalogTargetTest {
    private val apps = AnchorCatalog.load()

    @Test
    fun `an unambiguous goal routes to its one anchor app`() {
        assertEquals(
            "Gmail",
            AnchorCatalog.target(apps, "check my gmail inbox")?.name,
        )
        assertEquals(
            "Google Calendar",
            AnchorCatalog.target(apps, "What's on my calendar today?")?.name,
        )
        assertEquals(
            "Gmail",
            AnchorCatalog.target(apps, "find an email from alice@example.com")?.name,
        )
        assertEquals(
            "Gmail",
            AnchorCatalog.target(apps, "search for emails about Anchor test")?.name,
        )
        assertEquals(
            "Google Maps",
            AnchorCatalog.target(apps, "search for pizza near me")?.name,
        )
        assertEquals(
            "Instagram",
            AnchorCatalog.target(apps, "Open the Instagram profile of instagram")?.name,
        )
        assertEquals(
            "Instagram",
            AnchorCatalog.target(apps, "Search for coffee shops in Tel Aviv on Instagram")?.name,
        )
        assertEquals(
            "Instagram",
            AnchorCatalog.target(apps, "Show me the latest posts in my Instagram feed")?.name,
        )
        assertEquals(
            "WhatsApp",
            AnchorCatalog.target(
                apps,
                "Send a WhatsApp message to 14155550100 saying \"Running 10 minutes late\"",
            )?.name,
        )
        assertEquals(
            "WhatsApp",
            AnchorCatalog.target(apps, "Open a WhatsApp chat with 14155550100")?.name,
        )
        assertEquals(
            "WhatsApp",
            AnchorCatalog.target(apps, "Post a WhatsApp Status saying \"Back in 10\"")?.name,
        )
        assertEquals(
            "Gemini",
            AnchorCatalog.target(apps, "add recent picture to gemini")?.name,
        )
        assertEquals(
            "Gemini",
            AnchorCatalog.target(apps, "write prompt draw a red apple on a white background")?.name,
        )
        assertEquals(
            "Gemini",
            AnchorCatalog.target(apps, "share generated picture on whatsapp to yoni")?.name,
        )
    }

    @Test
    fun `a booking goal is not a maps route`() {
        // The date range "from X to Y" must not match the maps navigate
        // pattern; Agoda owns this prompt.
        assertNull(
            AnchorCatalog.target(
                apps,
                "Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026",
            )?.takeIf { it.name == "Google Maps" },
        )
    }

    @Test
    fun `an everyday prompt no anchor covers is never claimed`() {
        assertNull(AnchorCatalog.target(apps, "what is the weather today"))
        assertNull(AnchorCatalog.target(apps, "find my Bluetooth settings"))
        assertNull(AnchorCatalog.target(apps, "recommend a good podcast"))
        assertNull(AnchorCatalog.target(apps, "where is the download folder"))
    }

    @Test
    fun `a contact creation goal routes to the contacts anchor`() {
        assertEquals(
            "Contacts",
            AnchorCatalog.target(
                apps,
                "Create a new contact for Hugo Pereira. Their number is +13920741751.",
            )?.name,
        )
    }

    @Test
    fun `a contact draft is not the contacts add mission`() {
        // The draft task must not be saved; the add pattern never claims it.
        assertNull(
            AnchorCatalog.target(
                apps,
                "Create a new contact draft for Hugo Pereira. Their number is +13920741751.",
            ),
        )
    }

    @Test
    fun `files move-file goals route to the files anchor`() {
        assertEquals(
            "Files",
            AnchorCatalog.target(
                apps,
                "Move the file sample_pdf.pdf from Documents to Downloads",
            )?.name,
        )
        assertEquals(
            "Files",
            AnchorCatalog.target(
                apps,
                "Move the file holiday_photos.jpg from Podcasts within the sdk_gphone_x86_64 storage area " +
                    "to the DCIM within the same sdk_gphone_x86_64 storage area in the Android filesystem.",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld camera capture goals route to the camera anchor`() {
        assertEquals("Camera", AnchorCatalog.target(apps, "Take one photo.")?.name)
        assertEquals("Camera", AnchorCatalog.target(apps, "Take one video.")?.name)
        assertEquals("com.android.camera2", AnchorCatalog.target(apps, "Take one photo.")?.app)
    }

    @Test
    fun `AndroidWorld OpenTracks goals route to the OpenTracks anchor`() {
        assertEquals(
            "OpenTracks",
            AnchorCatalog.target(
                apps,
                "Show activities on December 20 2026",
            )?.name,
        )
        assertEquals(
            "OpenTracks",
            AnchorCatalog.target(
                apps,
                "Show duration of skiing on December 31 2026",
            )?.name,
        )
        assertEquals(
            "OpenTracks",
            AnchorCatalog.target(
                apps,
                "Show number of activity running this week",
            )?.name,
        )
        assertEquals(
            "OpenTracks",
            AnchorCatalog.target(
                apps,
                "Show longest distance in mountain biking this week",
            )?.name,
        )
        assertEquals(
            "OpenTracks",
            AnchorCatalog.target(
                apps,
                "Show total duration of running this week",
            )?.name,
        )
        assertEquals(
            "OpenTracks",
            AnchorCatalog.target(
                apps,
                "Show total distance covered for kayaking from December 28 2026 to December 29 2026",
            )?.name,
        )
        assertEquals(
            "OpenTracks",
            AnchorCatalog.target(
                apps,
                "Show duration of skiing on October 12 2023",
            )?.name,
        )
        assertEquals(
            "OpenTracks",
            AnchorCatalog.target(
                apps,
                "Show activities on October 1 2023",
            )?.name,
        )
    }

    @Test
    fun `a contact draft goal routes to the contacts anchor`() {
        assertEquals(
            "Contacts",
            AnchorCatalog.target(
                apps,
                "Go to the new contact screen and enter the following details: " +
                    "First Name: Grace, Last Name: Taylor, Phone: 799-802-1530, " +
                    "Phone Label: Work. Do NOT hit save.",
            )?.name,
        )
    }
}
