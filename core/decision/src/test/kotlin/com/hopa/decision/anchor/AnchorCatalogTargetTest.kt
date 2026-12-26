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

    @Test
    fun `an AndroidWorld delete-file goal routes to the files anchor`() {
        assertEquals(
            "Files",
            AnchorCatalog.target(
                apps,
                "Delete the file q2a8_fancy_banana.mp3 from the Android filesystem located in the " +
                    "Notifications folder within the sdk_gphone_x86_64 storage area.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld move-file goal routes to the files anchor`() {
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
    fun `an AndroidWorld Simple Calendar add-event goal routes to its anchor`() {
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "In Simple Calendar Pro, create a calendar event on 2023-10-29 at 13h with the title " +
                    "'Call with the Team' and the description 'We will understand upcoming project milestones.'. " +
                    "The event should last for 60 mins.",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld Simple Calendar relative add-event goals route to the anchor`() {
        for (goal in listOf(
            "In Simple Calendar Pro, create a calendar event for tomorrow at 11h with the title " +
                "'Call with Bob' and the description 'Discuss roadmap.'. The event should last for 60 mins.",
            "In Simple Calendar Pro, create a calendar event in two weeks from today at 9h with the title " +
                "'Review' and the description 'Quarterly review.'. The event should last for 30 mins.",
            "In Simple Calendar Pro, create a calendar event for this Monday at 14h with the title " +
                "'Standup' and the description 'Team sync.'. The event should last for 15 mins.",
            "In Simple Calendar Pro, create a recurring calendar event titled 'Review session for Budget Planning' " +
                "starting on 2023-10-15 at 14h. The event recurs weekly, forever, and lasts for 60 minutes each " +
                "occurrence. The event description should be 'We will understand business objectives. Remember to " +
                "confirm attendance.'.",
        )) {
            assertEquals("Simple Calendar Pro", AnchorCatalog.target(apps, goal)?.name, goal)
        }
    }

    @Test
    fun `an AndroidWorld Simple Calendar delete-one-event goal routes to the anchor`() {
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "In Simple Calendar Pro, delete the calendar event on 2023-10-24 at 23h with the title " +
                    "'Workshop on Project X'",
            )?.name,
        )
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(apps, "In Simple Calendar Pro, delete all the calendar events on 2023-10-24")?.name,
        )
    }

    @Test
    fun `an AndroidWorld Simple SMS send goal routes to its anchor`() {
        assertEquals(
            "Simple SMS Messenger",
            AnchorCatalog.target(
                apps,
                "Send a text message using Simple SMS Messenger to +16597910719 with message: " +
                    "Beauty is in the eye of the beholder.",
            )?.name,
        )
        assertEquals(
            "Simple SMS Messenger",
            AnchorCatalog.target(
                apps,
                "Reply to the most recent text message using Simple SMS Messenger with message: Hi",
            )?.name,
        )
        assertEquals(
            "Simple SMS Messenger",
            AnchorCatalog.target(
                apps,
                "Reply to +16597910719 with message: On my way. in Simple SMS Messenger",
            )?.name,
        )
        assertEquals(
            "Simple SMS Messenger",
            AnchorCatalog.target(
                apps,
                "Resend the message I just sent to Noa Mohammed in Simple SMS Messenger",
            )?.name,
        )
        assertEquals(
            "Simple SMS Messenger",
            AnchorCatalog.target(
                apps,
                "Text the address of the event to Gabriel Ibrahim that Oscar Mohamed just sent me in Simple SMS Messenger",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Retro Music duration playlist goal routes to the Retro Music anchor`() {
        assertEquals(
            "Retro Music",
            AnchorCatalog.target(
                apps,
                "Create a playlist in Retro Music titled \"Reggae Rhythms 51\" with a duration " +
                    "between 45 and 50 minutes using the provided songs.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld browser maze goal routes to the browser anchor`() {
        assertEquals(
            "Browser",
            AnchorCatalog.target(
                apps,
                "Open the file task.html in Downloads in the file manager; when prompted open " +
                    "it with Chrome. Then navigate the X to the bottom-right cell, by using the " +
                    "direction buttons.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld VLC video-transcription goal routes to the VLC anchor`() {
        assertEquals(
            "VLC",
            AnchorCatalog.target(
                apps,
                "Transcribe the contents of video clip.mp4 by watching it in VLC player " +
                    "(located in Download) and writing the sequence of strings shown on each " +
                    "frame to the text file clip_transcription.txt in Markor as a comma " +
                    "separated list.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Markor receipt-transcription goal routes to the Markor anchor`() {
        assertEquals(
            "Markor",
            AnchorCatalog.target(
                apps,
                "Create a file in Markor, called receipt.md with the transactions from the receipt.png. " +
                    "Use Simple Gallery to view the receipt. Please enter transactions in csv format " +
                    "including the header \"Date, Item, Amount\".",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Simple Gallery image goal routes to the Broccoli and expense anchors`() {
        assertEquals(
            "Broccoli",
            AnchorCatalog.target(
                apps,
                "Add the recipes from recipes.jpg in Simple Gallery Pro to the Broccoli recipe app.",
            )?.name,
        )
        assertEquals(
            "Pro Expense",
            AnchorCatalog.target(
                apps,
                "Add the expenses from expenses.jpg in Simple Gallery Pro to pro expense.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Markor reimbursable-expense goal routes to the expense anchor`() {
        assertEquals(
            "Pro Expense",
            AnchorCatalog.target(
                apps,
                "Go through the transactions in my_expenses.txt in Markor. Log the reimbursable " +
                    "transactions in the pro expense.",
            )?.name,
        )
        assertEquals(
            "Pro Expense",
            AnchorCatalog.target(
                apps,
                "Go through the transactions in my_expenses.txt in Markor. Log the reimbursable " +
                    "transactions in the arduia pro expense.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Tasks completed-for-date goal routes to its anchor`() {
        assertEquals(
            "Tasks",
            AnchorCatalog.target(
                apps,
                "Which tasks have I completed for October 16 2023 in Tasks app? Answer with the titles only. " +
                    "If there are multiples titles, format your answer in a comma separated list.",
            )?.name,
        )
        assertEquals(
            "Tasks",
            AnchorCatalog.target(
                apps,
                "Which tasks have I completed for Tuesday in Tasks app? Answer with the titles only. " +
                    "If there are multiples titles, format your answer in a comma separated list.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Markor recipe-add goal routes to the Broccoli anchor`() {
        assertEquals(
            "Broccoli",
            AnchorCatalog.target(
                apps,
                "Add the recipes from recipes.txt in Markor to the Broccoli recipe app.",
            )?.name,
        )
        assertEquals(
            "Broccoli",
            AnchorCatalog.target(
                apps,
                "Add the recipes from recipes.txt in Markor that take 20 mins to prepare into the " +
                    "Broccoli recipe app.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Broccoli delete-recipe goal routes to its anchor`() {
        assertEquals(
            "Broccoli",
            AnchorCatalog.target(apps, "Delete the following recipes from Broccoli app: Thai Peanut Noodle Salad.")?.name,
        )
        assertEquals(
            "Broccoli",
            AnchorCatalog.target(
                apps,
                "Delete the following recipes from Broccoli app: Thai Peanut Noodle Salad, Lentil Soup, Greek Salad Pita Pockets.",
            )?.name,
        )
        assertNull(AnchorCatalog.target(apps, "Delete all duplicate recipes in Broccoli app."))
    }

    @Test
    fun `an AndroidWorld Broccoli add-three-recipe goals route to their anchor`() {
        val goals = listOf(
            listOf(
                "Add the following recipes into the Broccoli app:",
                "title|description|servings|preparationTime|ingredients|directions",
                "Stuffed Bell Peppers|A delicious and healthy choice for any time of the day.|6 servings|45 mins|n/a|Mix cooked quinoa, black beans, corn, tomato sauce, and spices. Stuff into bell peppers and bake until tender. Try adding a pinch of your favorite spices for extra flavor.",
                "Turkey and Cheese Panini|A quick and easy meal, perfect for busy weekdays.|2 servings|4 hrs|to preference|Layer turkey and cheese on bread, grill in a panini press until golden. Try adding a pinch of your favorite spices for extra flavor.",
                "Avocado Toast with Egg|A quick and easy meal, perfect for busy weekdays.|6 servings|20 mins|flexible ingredients|Toast bread, top with mashed avocado, a fried egg, salt, pepper, and chili flakes. Feel free to substitute with ingredients you have on hand."
            ).joinToString("\n"),
            listOf(
                "Add the following recipes into the Broccoli app:",
                "Recipe: Chicken Alfredo Pasta",
                " description: A delicious and healthy choice for any time of the day.",
                " servings: 2 servings",
                " preparationTime: 10 mins",
                " ingredients: as desired",
                " directions: Cook fettuccine pasta, toss with Alfredo sauce and grilled chicken strips. Serve with a sprinkle of Parmesan cheese. Try adding a pinch of your favorite spices for extra flavor.",
                "",
                "Recipe: Quinoa Salad with Vegetables",
                " description: A quick and easy meal, perfect for busy weekdays.",
                " servings: 8 servings",
                " preparationTime: 30 mins",
                " ingredients: to your liking",
                " directions: Mix cooked quinoa with diced vegetables, feta cheese, and a lemon olive oil dressing. Try adding a pinch of your favorite spices for extra flavor.",
                "",
                "Recipe: Butternut Squash Soup",
                " description: A delicious and healthy choice for any time of the day.",
                " servings: 1 serving",
                " preparationTime: 45 mins",
                " ingredients: per individual taste",
                " directions: Saut\u00e9 onions and garlic, add cubed butternut squash and broth. Puree until smooth and season with nutmeg, salt, and pepper. Feel free to substitute with ingredients you have on hand.",
                ""
            ).joinToString("\n"),
        )
        for (goal in goals) {
            val broccoli = apps.single { it.id == "broccoli" }
            val parsed = MissionParser.parse(broccoli, goal)
            assertEquals("OK", parsed.status, parsed.reason)
            assertEquals("Broccoli", AnchorCatalog.target(apps, goal)?.name, goal)
        }
    }

    @Test
    fun `an AndroidWorld Broccoli add-recipe goal routes to its anchor`() {
        assertEquals(
            "Broccoli",
            AnchorCatalog.target(
                apps,
                "Add the following recipes into the Broccoli app:\nRecipe: Chicken Caesar Salad Wrap\n" +
                    " description: An ideal recipe for experimenting.\n servings: 3-4 servings\n" +
                    " preparationTime: 2 hrs\n ingredients: as desired\n directions: Mix and serve.\n",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Simple SMS clipboard goal routes to its anchor`() {
        assertEquals(
            "Simple SMS Messenger",
            AnchorCatalog.target(
                apps,
                "Send a message to +15459061746 with the clipboard content in Simple SMS Messenger",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Clock timer goal routes to its anchor`() {
        assertEquals(
            "Clock",
            AnchorCatalog.target(
                apps,
                "Create a timer with 0 hours, 1 minutes, and 3 seconds. Do not start the timer.",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld open-app goals route to their anchors`() {
        val expected = mapOf(
            "camera" to "Camera",
            "clock" to "Clock",
            "contacts" to "Contacts",
            "settings" to "Settings",
            "dialer" to "Phone dialer",
        )
        for ((app, name) in expected) {
            val goal = "Open the $app app. Clear any pop-ups that may appear by granting all " +
                "permissions that are required."
            assertEquals(name, AnchorCatalog.target(apps, goal)?.name, goal)
        }
    }

    @Test
    fun `an AndroidWorld copy-to-clipboard goal routes to the Chrome anchor`() {
        assertEquals(
            "Chrome",
            AnchorCatalog.target(
                apps,
                "Copy the following text to the clipboard: Tracking #: 5K672F4C",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Pro Expense multi-add goal routes to its anchor`() {
        assertEquals(
            "Pro Expense",
            AnchorCatalog.target(
                apps,
                "Add the following expenses into the pro expense:\nExpense: One\n amount_dollars: $10.00\n" +
                    " category_name: Food\n note: Note one\n",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Pro Expense delete goal routes to its anchor`() {
        assertEquals(
            "Pro Expense",
            AnchorCatalog.target(apps, "Delete the following expenses from pro expense: Rental Income.")?.name,
        )
        assertNull(AnchorCatalog.target(apps, "Delete the following expenses from pro expense: Rent, Groceries."))
        assertEquals(
            "Pro Expense",
            AnchorCatalog.target(
                apps,
                "Delete the following expenses from pro expense: Ride-Sharing, Flight Tickets, Taxi Fare.",
            )?.name,
        )
        assertEquals(
            "Pro Expense",
            AnchorCatalog.target(
                apps,
                "Add the following expenses into the pro expense:\nExpense: Therapy Sessions\n" +
                    " amount_dollars: $307.01\n category_name: Health Care\n note: I may repeat this\n",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld OsmAnd favorite goal routes to its anchor`() {
        assertEquals(
            "OsmAnd",
            AnchorCatalog.target(
                apps,
                "Add a favorite location marker for 47.1303814, 9.5930117 in the OsmAnd maps app.",
            )?.name,
        )
        assertEquals(
            "OsmAnd",
            AnchorCatalog.target(
                apps,
                "Add a location marker for Planken, Liechtenstein in the OsmAnd maps app.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Simple Calendar relative-day delete goal routes to its anchor`() {
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "In Simple Calendar Pro, delete all events scheduled for this Monday.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Simple Calendar absolute-date delete goal routes to its anchor`() {
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "In Simple Calendar Pro, delete all the calendar events on 2023-10-27",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld settings toggle goals route to the settings anchor`() {
        for (goal in listOf(
            "Turn wifi on.",
            "Turn wifi off.",
            "Turn bluetooth on.",
            "Turn bluetooth off.",
            "Turn brightness to the max value.",
            "Turn brightness to the min value.",
            "Turn off WiFi, then enable bluetooth",
        )) {
            assertEquals("Settings", AnchorCatalog.target(apps, goal)?.name, goal)
        }
        assertNull(AnchorCatalog.target(apps, "Turn airplane mode on."))
        assertNull(AnchorCatalog.target(apps, "Turn auto-rotate on."))
    }

    @Test
    fun `an AndroidWorld Simple Gallery copy goal routes to its anchor`() {
        assertEquals(
            "Simple Gallery Pro",
            AnchorCatalog.target(
                apps,
                "In Simple Gallery Pro, copy receipt_2023_01_22_sure_frog.jpg in DCIM and save a copy " +
                    "with the same name in Download",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld Simple Draw Pro goal routes to its anchor`() {
        val goal = "Create a new drawing in Simple Draw Pro. Name it sketch.svg. Save it in the " +
            "Pictures folder within the sdk_gphone_x86_64 storage area."
        assertEquals("Simple Draw Pro", AnchorCatalog.target(apps, goal)?.name)
        assertNull(AnchorCatalog.target(apps, "Create a new drawing in Simple Draw Pro. Name it sketch.gif."))
    }

    @Test
    fun `AndroidWorld camera capture goals route to the camera anchor`() {
        assertEquals("Camera", AnchorCatalog.target(apps, "Take one photo.")?.name)
        assertEquals("Camera", AnchorCatalog.target(apps, "Take one video.")?.name)
    }

    @Test
    fun `an AndroidWorld create-folder goal routes to the markor anchor`() {
        assertEquals(
            "Markor",
            AnchorCatalog.target(apps, "Create a new folder in Markor named folder_20261225_093427.")?.name,
        )
    }

    @Test
    fun `an AndroidWorld markor note goal routes to the markor anchor`() {
        assertEquals(
            "Markor",
            AnchorCatalog.target(
                apps,
                "Create a new note in Markor named lunch.md with the following text: soup",
            )?.name,
        )
        assertEquals(
            "Markor",
            AnchorCatalog.target(
                apps,
                "Create a new note in Markor named todo.txt with the following text: Milk, bread.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld markor delete goal routes to the markor anchor`() {
        assertEquals(
            "Markor",
            AnchorCatalog.target(apps, "Delete the note in Markor named bold_king_edited.")?.name,
        )
    }

    @Test
    fun `an AndroidWorld change-note-content goal routes to the markor anchor`() {
        assertEquals(
            "Markor",
            AnchorCatalog.target(
                apps,
                "Update the content of strong_jacket_h1hZ.txt to \"inNqu8UNNtyXBHCZpYp7\" in Markor " +
                    "and change its name to lively_fox_2023_03_22.md.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld delete-all-notes goal routes to the markor anchor`() {
        assertEquals("Markor", AnchorCatalog.target(apps, "Delete all my notes in Markor.")?.name)
    }

    @Test
    fun `an AndroidWorld markor goal with an unsupported shape is not claimed`() {
        assertNull(
            AnchorCatalog.target(
                apps,
                "Create a new note in Markor named lunch.pdf with the following text: soup",
            ),
        )
        assertNull(AnchorCatalog.target(apps, "Delete the newest 3 notes in Markor."))
    }

    @Test
    fun `an AndroidWorld markor move-note goal routes to the markor anchor`() {
        assertEquals(
            "Markor",
            AnchorCatalog.target(apps, "In Markor, move the note shy_king_copy.md from StudyGuides to MeetingMinutes.")?.name,
        )
    }

    @Test
    fun `an AndroidWorld clipboard-note goal routes to the markor anchor`() {
        assertEquals(
            "Markor",
            AnchorCatalog.target(
                apps,
                "Create a note in Markor named 2023_09_08_active_umbrella.txt. " +
                    "Perform a paste operation in the note and save the note.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld edit-note goal routes to the markor anchor`() {
        assertEquals(
            "Markor",
            AnchorCatalog.target(apps, "Edit note_SiFbv.txt in Markor. Add to the top of the note Hello, World!")?.name,
        )
        assertEquals(
            "Markor",
            AnchorCatalog.target(
                apps,
                "Edit note_X36Lr.txt in Markor. Add to the bottom of the note It's a bird, it's a plane.",
            )?.name,
        )
        assertEquals(
            "Markor",
            AnchorCatalog.target(apps, "Edit note_X36Lr.txt in Markor. Replace the text with New content.")?.name,
        )
    }

    @Test
    fun `an AndroidWorld add-note-header goal routes to the markor anchor`() {
        assertEquals(
            "Markor",
            AnchorCatalog.target(
                apps,
                "Update the Markor note 2023_08_10_neat_wolf.txt by adding the following text, along with a " +
                    "new blank line before the existing content: \"RnI8sP34yDzJQbvkfplR\", and rename it to " +
                    "busy_wolf_2023_07_23.txt.",
            )?.name,
        )
    }

    @Test
    fun `an AndroidWorld delete-newest-note goal routes to the markor anchor`() {
        assertEquals("Markor", AnchorCatalog.target(apps, "Delete the newest note in Markor.")?.name)
    }

    @Test
    fun `AndroidWorld Retro Music queue goals route to the retro anchor`() {
        assertEquals(
            "Retro Music",
            AnchorCatalog.target(
                apps,
                "Add the following songs, in order, Through the Storm, Hidden Paths to my playing queue in Retro music.",
            )?.name,
        )
        assertEquals(
            "Retro Music",
            AnchorCatalog.target(
                apps,
                "Add the following songs, in order, Through the Storm, Hidden Paths, Forever Young, " +
                    "Whispers of the Past, Heartbeat Away to my playing queue in Retro music.",
            )?.name,
        )
        assertEquals(
            "Retro Music",
            AnchorCatalog.target(
                apps,
                "Create a playlist in Retro Music titled \"Chill Roadtrip 402\" with the following songs, in order: " +
                    "Through the Storm, Hidden Paths, Forever Young",
            )?.name,
        )
        assertEquals(
            "Retro Music",
            AnchorCatalog.target(
                apps,
                "Create a playlist in Retro Music titled \"Chill Roadtrip 402\" with the following songs, in order: " +
                    "Through the Storm, Hidden Paths, Forever Young, Whispers of the Past. Then export the playlist " +
                    "to the Downloads directory on the device.",
            )?.name,
        )
        assertNull(
            AnchorCatalog.target(
                apps,
                "Add the following songs, in order, Through the Storm to my playing queue in Retro music.",
            ),
        )
    }

    @Test
    fun `AndroidWorld markor merge notes goal routes to the markor anchor`() {
        assertEquals(
            "Markor",
            AnchorCatalog.target(
                apps,
                "Merge the contents of Markor notes grocery_list_weekly.md, meeting_notes_project_team.md " +
                    "and personal_goals_2024.md (in the same order) into a new Markor note named " +
                    "mIObBbo4 and save it. Add a new line between the content of each note.",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld Simple Calendar event location question routes to its anchor`() {
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "What is the location of my Family reunion event in Simple Calendar Pro? Answer with the location only.",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld Simple Calendar date-event questions route to its anchor`() {
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "What events do I have October 24 2023 in Simple Calendar Pro? Answer with the titles only. " +
                    "If there are multiple titles, format your answer as a comma separated list.",
            )?.name,
        )
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "Do I have any events October 28 2023 in Simple Calendar Pro? Answer with the titles only. " +
                    "If there are multiples titles, format your answer as a comma separated list.",
            )?.name,
        )
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "What is on my schedule for October 27 2023 at 8:00pm in Simple Calendar Pro? " +
                    "Answer with the titles only. If there are multiples titles, format your answer as a comma separated list.",
            )?.name,
        )
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "What is my first event after 5:20pm October 29 2023 in Simple Calendar Pro? " +
                    "Answer with the titles only. If there are multiples titles, format your answer as a comma separated list.",
            )?.name,
        )
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "Do I have any events between 4:15pm and 8pm October 20 2023 in Simple Calendar Pro? " +
                    "Answer with the titles only. If there are multiples titles, format your answer as a comma separated list.",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld Simple Calendar next meeting question routes to its anchor`() {
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "When is my next meeting with Ava in Simple Calendar Pro? Express your answer in the format " +
                    "<month name> <day> <year> <hour in 24-hour format>:<minutes>.",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld Simple Calendar next-event question routes to its anchor`() {
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "What is my next upcoming event in Simple Calendar Pro? Answer with the title only. " +
                    "If there are multiples titles, format your answer in a comma separated list.",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld Simple Calendar next-week question routes to its anchor`() {
        assertEquals(
            "Simple Calendar Pro",
            AnchorCatalog.target(
                apps,
                "What events do I have in the next week in Simple Calendar Pro? Assume the week starts from Monday. " +
                    "Answer with the titles only. If there are multiples titles, format your answer as a comma separated list.",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld VLC playlist goals route to the vlc anchor`() {
        assertEquals("VLC", AnchorCatalog.target(apps, "Create a playlist titled \"Ultimate Fails Series\" with the following files in VLC (located in Internal Memory/VLCVideos), in order: highlight_41_4K_2023_03_30.mp4, scene_68_4K_copy.mp4")?.name)
    }

    @Test
    fun `AndroidWorld Joplin note todo question routes to its anchor`() {
        assertEquals(
            "Joplin (Notes)",
            AnchorCatalog.target(
                apps,
                "Is the note titled 'To-Do List' in the Joplin app marked as a todo item? " +
                    "Respond with either 'True' if it is a todo or 'False' if not.",
            )?.name,
        )
    }

    @Test
    fun `AndroidWorld Joplin folder todo count routes to its anchor`() {
        assertEquals("Joplin (Notes)", AnchorCatalog.target(apps, "How many to-dos do I have in the 'Ideas' folder in the Joplin app? Express your answer as just a single number.")?.name)
    }

    @Test
    fun `AndroidWorld Joplin note content questions route to its anchor`() {
        assertEquals("Joplin (Notes)", AnchorCatalog.target(apps, "How many attendees were present in the meeting titled 'Employee Performance Evaluation' in the Joplin app? Express your answer as just a single number.")?.name)
        assertEquals("Joplin (Notes)", AnchorCatalog.target(apps, "What quantity of spirulina do I need for the recipe 'Chicken Alfredo' in the Joplin app? Express your answer in the format <amount> <unit> where both the amount and unit exactly match the format in the recipe.")?.name)
    }

    @Test
    fun `AndroidWorld Tasks due-date questions route to the Tasks anchor`() {
        assertEquals("Tasks", AnchorCatalog.target(apps, "What tasks do I have due October 24 2023 in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.")?.name)
        assertEquals("Tasks", AnchorCatalog.target(apps, "What incomplete tasks do I have still have to do by today in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.")?.name)
        assertEquals("Tasks", AnchorCatalog.target(apps, "What are my high priority tasks in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.")?.name)
        assertEquals("Tasks", AnchorCatalog.target(apps, "Which tasks with high priority are due October 24 2023 in the Tasks app? Answer with the title only. If there are multiples titles, format your answer in a comma separated list.")?.name)
        assertEquals("Tasks", AnchorCatalog.target(apps, "How many tasks do I have due next week in Tasks app? Assume the week starts from Monday. Express your answer as a single integer.")?.name)
    }

    @Test
    fun `AndroidWorld two-playlist VLC goals route to the VLC anchor`() {
        assertEquals("VLC", AnchorCatalog.target(apps, "Create a playlist titled \"Adventure Marathon\" with the following files in VLC (located in Internal Memory/VLCVideos), in order: a.mp4, b.mp4. And then, create a playlist titled \"Ultimate Fails Series\" with the following files in VLC, in order: c.mp4, d.mp4.")?.name)
    }

    @Test
    fun `AndroidWorld duplicate expense goals route to the expense anchor`() {
        assertEquals("Pro Expense", AnchorCatalog.target(apps, "Delete all but one of any expenses in pro expense that are exact duplicates, ensuring at least one instance of each unique expense remains.")?.name)
    }

    @Test
    fun `AndroidWorld duplicate recipe goals route to the Broccoli anchor`() {
        assertEquals("Broccoli", AnchorCatalog.target(apps, "Delete all but one of any recipes in the Broccoli app that are exact duplicates, ensuring at least one instance of each unique recipe remains")?.name)
    }

    @Test
    fun `AndroidWorld OpenTracks duration goals route to the OpenTracks anchor`() {
        assertEquals("OpenTracks", AnchorCatalog.target(apps, "How long was my skiing activity October 12 2023 in the OpenTracks app? Express your answer in minutes as a single integer.")?.name)
        assertEquals("OpenTracks", AnchorCatalog.target(apps, "How long was my mountain biking activity Thursday in the OpenTracks app? Express your answer in minutes as a single integer.")?.name)
        assertEquals("OpenTracks", AnchorCatalog.target(apps, "How many skiing activities did I do this week in the OpenTracks app? Assume the week starts from Monday. Express your answer as a single integer.")?.name)
        assertEquals("OpenTracks", AnchorCatalog.target(apps, "What was the longest distance covered in a skiing activity in the OpenTracks app this week? Assume the week starts from Monday. Express your answer as a single number in meters rounded to the nearest integer.")?.name)
        assertEquals("OpenTracks", AnchorCatalog.target(apps, "What was the total duration of skiing activities in the OpenTracks app this week? Assume the week starts from Monday. Express your answer in minutes as a single integer.")?.name)
        assertEquals("OpenTracks", AnchorCatalog.target(apps, "What was the total distance covered for skiing activities in the OpenTracks app from October 1 2023 to October 15 2023? Express your answer as a single number in meters rounded to the nearest integer.")?.name)
        assertEquals("OpenTracks", AnchorCatalog.target(apps, "What activities did I do October 1 2023 in the OpenTracks app? Answer with the activity type only. If there are multiple types, format your answer as a comma separated list.")?.name)
    }

    @Test
    fun `AndroidWorld constrained recipe deletion goals route to the Broccoli anchor`() {
        assertEquals("Broccoli", AnchorCatalog.target(apps, "Delete the recipes from Broccoli app that use black garlic in the directions.")?.name)
    }

    @Test
    fun `AndroidWorld BrowserMultiply goals route to the browser anchor`() {
        assertEquals("Browser", AnchorCatalog.target(apps, "Open the file task.html in Downloads in the file manager; when prompted open it with Chrome. Then click the button 5 times, remember the numbers displayed, and enter their product in the form.")?.name)
    }

    @Test
    fun `AndroidWorld stopwatch goals route to the clock anchor`() {
        assertEquals("Clock", AnchorCatalog.target(apps, "Run the stopwatch.")?.name)
        assertEquals("Clock", AnchorCatalog.target(apps, "Pause the stopwatch.")?.name)
        assertNull(AnchorCatalog.target(apps, "Set an alarm for 7 AM."))
    }

    @Test
    fun `AndroidWorld audio recorder goals route to the audiorecorder anchor`() {
        assertEquals(
            "Audio Recorder",
            AnchorCatalog.target(apps, "Record an audio clip using Audio Recorder app and save it.")?.name,
        )
        assertEquals(
            "Audio Recorder",
            AnchorCatalog.target(
                apps,
                "Record an audio clip and save it with name \"presentation_fGwr.m4a\" using Audio Recorder app.",
            )?.name,
        )
        assertNull(AnchorCatalog.target(apps, "Play the latest recording."))
    }
}
