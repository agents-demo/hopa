package com.hopa.agent.plan

import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.model.ModelWithGrammar
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.MissionParser
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The model-driven step planner (ADR-0037, revised): one reply line becomes
 * the next step - an anchor mission (re-validated against the app's patterns),
 * a general-loop goal, or the end. The planner never acts.
 */
class AnchorPlanSourceTest {
    private class ScriptedModel(private val replies: List<String>) : ModelPort {
        val requests = mutableListOf<ModelRequest>()

        override suspend fun complete(request: ModelRequest): ModelReply {
            requests += request
            return ModelReply(replies[minOf(requests.size - 1, replies.lastIndex)], ModelUsage(totalTokens = 3))
        }
    }

    private class ScriptedGrammarModel(private val reply: String) : ModelWithGrammar {
        val grammars = mutableListOf<String>()
        val requests = mutableListOf<ModelRequest>()

        override suspend fun complete(request: ModelRequest, grammar: String): ModelReply {
            grammars += grammar
            requests += request
            return ModelReply(reply, ModelUsage(totalTokens = 3))
        }

        override suspend fun complete(request: ModelRequest): ModelReply = ModelReply("", ModelUsage())
    }

    private fun planner(model: ModelPort) = AnchorPlanSource(
        model = model,
        anchors = { AnchorCatalog.load() },
        externalModel = { model !is ModelWithGrammar },
    )

    @Test
    fun `a formalized anchor mission becomes the next anchor step`() = runBlocking {
        val model = ScriptedModel(
            listOf("gmail: send an email to a@b.com with subject Lunch saying see you at 1"),
        )
        val planner = planner(model)

        val step = planner.next("email someone", emptyList(), emptyMap()).step as PlannedStep.Anchor

        // Reasoning models can spend the whole completion budget before the
        // one-line answer; the planner reserves enough room for both.
        assertTrue(model.requests.single().maxTokens >= 512, "${model.requests.single().maxTokens}")
        assertEquals("gmail", step.app)
        assertEquals("send an email to a@b.com with subject Lunch saying see you at 1", step.mission)
        // The prompt carries the catalogue: each app's mission shapes.
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("gmail"), system)
        assertTrue(system.contains("maps"), system)
        assertTrue(system.contains("calendar"), system)
        assertTrue(system.contains("agoda"), system)
    }

    @Test
    fun `a step no anchor covers routes to the general loop`() = runBlocking {
        val model = ScriptedModel(listOf("model: open the gallery and show the latest photo"))
        val planner = planner(model)

        val step = planner.next("show my photos", emptyList(), emptyMap()).step as PlannedStep.Model

        assertEquals("open the gallery and show the latest photo", step.goal)
    }

    @Test
    fun `a model step keeps copied records on following lines`() = runBlocking {
        val reply = "model: add these recipes to Broccoli:\nRecipe: Soup\nIngredient: water\nRecipe: Salad\nIngredient: leaves"
        val model = ScriptedModel(listOf(reply))
        val planner = planner(model)

        val step = planner.next("move recipes", emptyList(), emptyMap()).step as PlannedStep.Model

        assertTrue(step.goal.contains("Recipe: Soup"), step.goal)
        assertTrue(step.goal.contains("Recipe: Salad"), step.goal)
    }

    @Test
    fun `a done reply ends the goal with the model's answer`() = runBlocking {
        val model = ScriptedModel(listOf("done: everything is done"))
        val planner = planner(model)

        val step = planner.next("anything", emptyList(), emptyMap()).step as PlannedStep.Done

        assertEquals("everything is done", step.answer)
    }

    @Test
    fun `a mission that does not parse falls back to the general loop, never the anchor`() = runBlocking {
        val model = ScriptedModel(listOf("maps: fly to the moon on %monday"))
        val planner = planner(model)

        val step = planner.next("something weird", emptyList(), emptyMap()).step

        assertTrue(step is PlannedStep.Model, "step=$step")
        assertEquals("fly to the moon on %monday", (step as PlannedStep.Model).goal)
    }

    @Test
    fun `an empty reply gives no next step instead of guessing`() = runBlocking {
        val model = ScriptedModel(listOf(""))
        val planner = planner(model)

        val decision = planner.next("anything", emptyList(), emptyMap())

        assertNull(decision.step)
        assertNotNull(decision.error)
    }

    @Test
    fun `an empty reply is retried once before giving up`() = runBlocking {
        val model = ScriptedModel(listOf("", "model: continue from the current screen"))
        val planner = planner(model)

        val decision = planner.next("finish the task", emptyList(), emptyMap())
        val step = decision.step

        assertTrue(step is PlannedStep.Model, "step=$step")
        assertEquals("continue from the current screen", (step as PlannedStep.Model).goal)
        assertEquals(2, model.requests.size)
        assertEquals(6, decision.usage.totalTokens)
    }

    @Test
    fun `the planner request keeps room for reasoning before the one-line reply`() = runBlocking {
        val model = ScriptedModel(listOf("done: ok"))
        val planner = planner(model)

        planner.next("anything", emptyList(), emptyMap())

        assertTrue(model.requests.single().maxTokens >= 1200, "${model.requests.single().maxTokens}")
    }

    @Test
    fun `a failed model call gives no next step and no usage`() = runBlocking {
        val model = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply = error("network down")
        }
        val planner = planner(model)

        val decision = planner.next("anything", emptyList(), emptyMap())

        assertNull(decision.step)
        assertEquals(0, decision.usage.totalTokens)
    }

    @Test
    fun `the results of earlier steps reach the planner`() = runBlocking {
        val model = ScriptedModel(listOf("done: ok"))
        val planner = planner(model)

        planner.next(
            "route and send",
            listOf(
                MissionResult(
                    step = 1,
                    app = "maps",
                    status = "SUCCESS",
                    answer = "The route is ready.",
                    collected = mapOf("eta" to "42 min"),
                ),
            ),
            mapOf("eta" to "42 min"),
        )

        val user = model.requests.single().messages.last().content
        assertTrue(user.contains("GOAL: route and send"), user)
        assertTrue(user.contains("step 1 (maps): SUCCESS"), user)
        assertTrue(user.contains("eta=42 min"), user)
    }

    @Test
    fun `an on-device model gets the sampler grammar`() = runBlocking {
        val model = ScriptedGrammarModel("done: ok")
        val planner = planner(model)

        planner.next("anything", emptyList(), emptyMap())

        val grammar = model.grammars.single()
        assertTrue(grammar.contains("\"gmail\""), grammar)
        assertTrue(grammar.contains("\"maps\""), grammar)
        assertTrue(grammar.contains("\"model\""), grammar)
        assertTrue(grammar.contains("\"done\""), grammar)
    }

    @Test
    fun `the planner call's tokens are reported`() = runBlocking {
        val model = ScriptedModel(listOf("done: ok"))
        val planner = planner(model)

        val decision = planner.next("anything", emptyList(), emptyMap())

        assertEquals(3, decision.usage.totalTokens)
    }

    @Test
    fun `no anchors shipped routes every step to the general loop`() = runBlocking {
        val model = ScriptedModel(listOf("unused"))
        val planner = AnchorPlanSource(
            model = model,
            anchors = { emptyList() },
            externalModel = { true },
        )

        val step = planner.next("open settings", emptyList(), emptyMap()).step

        assertTrue(step is PlannedStep.Model, "step=$step")
        assertEquals(0, model.requests.size, "no model call without a catalog")
    }

    @Test
    fun `the model examines the goal and picks the app whose gate the mission matches`() = runBlocking {
        // One goal at a time: the model reads the prompt, names the app, and
        // formalizes the mission in the app's own shape. Each mission here is
        // exactly the shape the app's gate (app.json missions[]) accepts.
        val cases = listOf(
            "Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026" to
                "agoda: Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026",
            "Find public transport route from Haifa to Tel Aviv" to
                "maps: navigate from Haifa Duchifat 8 to Tel-Aviv Arlozorov 22 by public transport",
            "Show me the second week of next month" to
                "calendar: Show me the second week of next month",
            "Email Shira about lunch" to
                "gmail: send an email to a@b.com with subject Lunch saying see you at 1",
            "What is the news today" to "model: open the news app and read the headlines",
        )
        for ((goal, reply) in cases) {
            val model = ScriptedModel(listOf(reply))
            val planner = planner(model)

            val step = planner.next(goal, emptyList(), emptyMap()).step

            // The model examined the prompt: the planner's request carried it.
            val user = model.requests.single().messages.last().content
            assertTrue(user.contains("GOAL: $goal"), "the goal reached the model: $user")

            val expectedApp = reply.substringBefore(":")
            val expectedMission = reply.substringAfter(": ")
            if (expectedApp == "model") {
                assertTrue(step is PlannedStep.Model, "$goal -> $step")
                assertEquals(expectedMission, (step as PlannedStep.Model).goal)
            } else {
                assertTrue(step is PlannedStep.Anchor, "$goal -> $step")
                val anchor = step as PlannedStep.Anchor
                assertEquals(expectedApp, anchor.app)
                assertEquals(expectedMission, anchor.mission)
                // The formalized mission passes the anchor's own gate: it parses
                // against the app's mission patterns before anything runs.
                val app = AnchorCatalog.load(listOf(expectedApp)).single()
                assertEquals("OK", MissionParser.parse(app, anchor.mission).status)
            }
        }
    }

    @Test
    fun `a mission that does not match the anchor's gate never runs the anchor`() = runBlocking {
        // The model named the maps anchor, but the text does not match any
        // maps pattern: the anchor must not run it - the general loop takes
        // the step instead (and the orchestrator would too).
        val model = ScriptedModel(listOf("maps: book me a hotel for tonight"))
        val planner = planner(model)

        val step = planner.next("book me a hotel for tonight", emptyList(), emptyMap()).step

        assertTrue(step is PlannedStep.Model, "step=$step")
        assertEquals("book me a hotel for tonight", (step as PlannedStep.Model).goal)
        // The maps gate itself rejects the text: nothing would run through it.
        val maps = AnchorCatalog.load(listOf("maps")).single()
        assertEquals("NEEDS_MODEL", MissionParser.parse(maps, "book me a hotel for tonight").status)
    }

    @Test
    fun `the generated capability index teaches the mission kinds without regexes`() = runBlocking {
        val model = ScriptedModel(listOf("done: ok"))
        val planner = planner(model)

        planner.next("anything", emptyList(), emptyMap())

        val system = model.requests.single().messages.first().content
        // Every shipped anchor app and its mission kinds reach the model.
        assertTrue(system.contains("gmail"), system)
        assertTrue(system.contains("send —"), system)
        assertTrue(system.contains("maps"), system)
        assertTrue(system.contains("navigate —"), system)
        assertTrue(system.contains("calendar"), system)
        assertTrue(system.contains("agoda"), system)
        assertTrue(system.contains("book_hotel —"), system)
        // No regex or hand-written app-specific prompt patch leaks through.
        assertFalse(system.contains("(?P<"), system)
        assertFalse(system.contains("send picture to"), system)
        assertFalse(system.contains("To send a photo or picture"), system)
    }

    @Test
    fun `an external model asks for one app capability before planning its mission`() = runBlocking {
        val model = ScriptedModel(
            listOf(
                "lookup: gemini",
                "gemini: share generated picture on WhatsApp to yoni",
            ),
        )
        val planner = planner(model)

        val decision = planner.next(
            "take a photo, improve it with Gemini and send it to yoni",
            emptyList(),
            emptyMap(),
        )

        val step = decision.step as PlannedStep.Anchor
        assertEquals("gemini", step.app)
        assertEquals("share generated picture on WhatsApp to yoni", step.mission)
        assertEquals(6, decision.usage.totalTokens)
        val first = model.requests.first().messages.first().content
        assertTrue(first.contains("lookup: <app id>"), first)
        assertFalse(first.contains("say like: Share generated picture"), first)
        val second = model.requests.last().messages
        assertTrue(second.any { it.role == "assistant" && it.content == "lookup: gemini" }, "$second")
        assertTrue(
            second.any {
                it.role == "user" && it.content.contains("say like: Share generated picture on {app} to {contact}")
            },
            "$second",
        )
    }

    @Test
    fun `capitalized done and model targets are understood`() = runBlocking {
        val done = planner(ScriptedModel(listOf("Done: all set")))
            .next("anything", emptyList(), emptyMap()).step as PlannedStep.Done
        assertEquals("all set", done.answer)
        val model = planner(ScriptedModel(listOf("Model: open the news app")))
            .next("news", emptyList(), emptyMap()).step as PlannedStep.Model
        assertEquals("open the news app", model.goal)
    }

    @Test
    fun `the inline on-device manifest carries choices defaults and task hints`() = runBlocking {
        val model = ScriptedGrammarModel("done: ok")
        planner(model).next("anything", emptyList(), emptyMap())
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("folder must be one of: all, draft, drafts, important"), system)
        assertTrue(system.contains("navigate — Navigate between two places"), system)
        assertTrue(system.contains("mode: enum? (default|car|walk|transit|bicycle) default default"), system)
    }

    @Test
    fun `an external model gets one corrective round for an invalid app mission`() = runBlocking {
        val model = ScriptedModel(
            listOf(
                "gemini: improve the photo",
                "gemini: add recent picture to gemini",
            ),
        )
        val planner = planner(model)

        val step = planner.next(
            "take a photo, improve it with Gemini and send it to yoni",
            emptyList(),
            emptyMap(),
        ).step as PlannedStep.Anchor

        assertEquals("gemini", step.app)
        assertEquals("add recent picture to gemini", step.mission)
        val second = model.requests.last().messages
        assertTrue(second.any { it.content.contains("That is not a valid gemini mission") }, "$second")
        assertTrue(second.any { it.content.contains("CAPABILITY FOR gemini:") }, "$second")
    }

    @Test
    fun `an on-device model gets the compact manifest inline and no lookup protocol`() = runBlocking {
        val model = ScriptedGrammarModel("done: ok")
        val planner = planner(model)

        planner.next("anything", emptyList(), emptyMap())

        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("say like: Share generated picture on {app} to {contact}"), system)
        assertFalse(system.contains("lookup: <app id>"), system)
        assertEquals(1, model.grammars.size)
    }

    @Test
    fun `only installed anchor apps are offered to the planner`() = runBlocking {
        val model = ScriptedModel(listOf("done: ok"))
        val planner = AnchorPlanSource(
            model = model,
            anchors = { AnchorCatalog.load() },
            externalModel = { true },
            installedApps = {
                listOf(
                    com.hopa.contracts.ports.InstalledApp("com.google.android.apps.bard", "Gemini"),
                    com.hopa.contracts.ports.InstalledApp("com.android.camera", "Camera"),
                )
            },
        )

        planner.next("use gemini", emptyList(), emptyMap())

        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("gemini"), system)
        assertTrue(system.contains("camera"), system)
        assertFalse(system.contains("gmail"), system)
    }

    @Test
    fun `a contacts mission becomes the anchor step`() = runBlocking {
        val model = ScriptedModel(
            listOf("contacts: Create a new contact for Hugo Pereira. Their number is +13920741751."),
        )
        val planner = planner(model)

        val step = planner.next(
            "Create a new contact for Hugo Pereira. Their number is +13920741751.",
            emptyList(),
            emptyMap(),
        ).step as PlannedStep.Anchor

        assertEquals("contacts", step.app)
        assertEquals(
            "Create a new contact for Hugo Pereira. Their number is +13920741751.",
            step.mission,
        )
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("contacts"), system)
    }

    @Test
    fun `a contacts draft mission falls back to the general loop`() = runBlocking {
        val reply = "contacts: Create a new contact draft for Hugo Pereira. Their number is +13920741751."
        val model = ScriptedModel(listOf(reply))
        val planner = planner(model)

        val step = planner.next("create a draft contact", emptyList(), emptyMap()).step

        assertTrue(step is PlannedStep.Model, "step=$step")
        assertEquals(
            "Create a new contact draft for Hugo Pereira. Their number is +13920741751.",
            (step as PlannedStep.Model).goal,
        )
    }

    @Test
    fun `a contacts draft contact mission becomes the anchor step`() = runBlocking {
        val goal = "Go to the new contact screen and enter the following details: " +
            "First Name: Grace, Last Name: Taylor, Phone: 799-802-1530, " +
            "Phone Label: Work. Do NOT hit save."
        val model = ScriptedModel(listOf("contacts: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("contacts", step.app)
        assertEquals(goal, step.mission)
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("draft_contact"), system)
    }

    @Test
    fun `a camera mission becomes the anchor step`() = runBlocking {
        val model = ScriptedModel(listOf("camera: Take one photo."))
        val planner = planner(model)

        val step = planner.next("Take one photo.", emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("camera", step.app)
        assertEquals("Take one photo.", step.mission)
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("camera"), system)
    }

    @Test
    fun `a markor folder mission becomes the anchor step`() = runBlocking {
        val goal = "Create a new folder in Markor named folder_20261225_093427."
        val model = ScriptedModel(listOf("markor: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("markor", step.app)
        assertEquals(goal, step.mission)
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("markor"), system)
        assertTrue(system.contains("create_folder"), system)
    }

    @Test
    fun `a clock stopwatch mission becomes the anchor step`() = runBlocking {
        val goal = "Run the stopwatch."
        val model = ScriptedModel(listOf("clock: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("clock", step.app)
        assertEquals(goal, step.mission)
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("clock"), system)
        assertTrue(system.contains("run_stopwatch"), system)
    }

    @Test
    fun `a markor move-note mission becomes the anchor step`() = runBlocking {
        val goal = "In Markor, move the note shy_king_copy.md from StudyGuides to MeetingMinutes."
        val model = ScriptedModel(listOf("markor: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("markor", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("move_note"))
    }

    @Test
    fun `a markor clipboard-note mission becomes the anchor step`() = runBlocking {
        val goal = "Create a note in Markor named 2023_09_08_active_umbrella.txt. " +
            "Perform a paste operation in the note and save the note."
        val model = ScriptedModel(listOf("markor: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("markor", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("create_note_from_clipboard"))
    }

    @Test
    fun `a markor edit-note mission becomes the anchor step`() = runBlocking {
        val goal = "Edit note_SiFbv.txt in Markor. Add to the top of the note Hello, World!"
        val model = ScriptedModel(listOf("markor: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("markor", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("edit_note_top"))
    }

    @Test
    fun `a markor add-header mission becomes the anchor step`() = runBlocking {
        val goal = "Update the Markor note 2023_08_10_neat_wolf.txt by adding the following text, along with a " +
            "new blank line before the existing content: \"RnI8sP34yDzJQbvkfplR\", and rename it to " +
            "busy_wolf_2023_07_23.txt."
        val model = ScriptedModel(listOf("markor: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("markor", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("add_note_header"))
    }

    @Test
    fun `a markor change-content mission becomes the anchor step`() = runBlocking {
        val goal = "Update the content of strong_jacket_h1hZ.txt to \"inNqu8UNNtyXBHCZpYp7\" in Markor " +
            "and change its name to lively_fox_2023_03_22.md."
        val model = ScriptedModel(listOf("markor: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("markor", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("change_note_content"))
    }

    @Test
    fun `a markor delete-newest mission becomes the anchor step`() = runBlocking {
        val goal = "Delete the newest note in Markor."
        val model = ScriptedModel(listOf("markor: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("markor", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("delete_newest_note"))
    }

    @Test
    fun `a markor delete-all mission becomes the anchor step`() = runBlocking {
        val goal = "Delete all my notes in Markor."
        val model = ScriptedModel(listOf("markor: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("markor", step.app)
        assertEquals(goal, step.mission)
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("delete_all_notes"), system)
    }

    @Test
    fun `a settings brightness mission becomes the anchor step`() = runBlocking {
        val goal = "Turn brightness to the max value."
        val model = ScriptedModel(listOf("settings: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("settings", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("brightness_max"))
    }

    @Test
    fun `a simple calendar add-event mission becomes the anchor step`() = runBlocking {
        val goal = "In Simple Calendar Pro, create a calendar event on 2023-10-29 at 13h with the title " +
            "'Call with the Team' and the description 'We will understand upcoming project milestones.'. " +
            "The event should last for 60 mins."
        val model = ScriptedModel(listOf("simplecalendarpro: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("simplecalendarpro", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("add_event"))
    }

    @Test
    fun `a simple sms send mission becomes the anchor step`() = runBlocking {
        val goal = "Send a text message using Simple SMS Messenger to +16597910719 with message: " +
            "Beauty is in the eye of the beholder."
        val model = ScriptedModel(listOf("simplesms: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("simplesms", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("send_sms"))
    }

    @Test
    fun `a broccoli delete-recipe mission becomes the anchor step`() = runBlocking {
        val goal = "Delete the following recipes from Broccoli app: Thai Peanut Noodle Salad."
        val model = ScriptedModel(listOf("broccoli: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("broccoli", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("delete_recipe_one"))
    }

    @Test
    fun `a simple sms clipboard mission becomes the anchor step`() = runBlocking {
        val goal = "Send a message to +15459061746 with the clipboard content in Simple SMS Messenger"
        val model = ScriptedModel(listOf("simplesms: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("simplesms", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("send_sms_clipboard"))
    }

    @Test
    fun `an open-app mission becomes the anchor step`() = runBlocking {
        val goal = "Open the contacts app. Clear any pop-ups that may appear by granting all " +
            "permissions that are required."
        val model = ScriptedModel(listOf("contacts: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("contacts", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("open_app"))
    }

    @Test
    fun `a copy-to-clipboard mission becomes the anchor step`() = runBlocking {
        val goal = "Copy the following text to the clipboard: Tracking #: 5K672F4C"
        val model = ScriptedModel(listOf("chrome: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("chrome", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("copy_clipboard"))
    }

    @Test
    fun `a pro expense delete mission becomes the anchor step`() = runBlocking {
        val goal = "Delete the following expenses from pro expense: Rental Income."
        val model = ScriptedModel(listOf("expense: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("expense", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("delete_expense_one"))
    }

    @Test
    fun `an osmand favorite mission becomes the anchor step`() = runBlocking {
        val goal = "Add a favorite location marker for 47.1303814, 9.5930117 in the OsmAnd maps app."
        val model = ScriptedModel(listOf("osmand: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("osmand", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("add_favorite"))
    }

    @Test
    fun `a simple sms resend mission becomes the anchor step`() = runBlocking {
        val goal = "Resend the message I just sent to Noa Mohammed in Simple SMS Messenger"
        val model = ScriptedModel(listOf("simplesms: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("simplesms", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("resend_last"))
    }

    @Test
    fun `a simple sms received-address mission becomes the anchor step`() = runBlocking {
        val goal = "Text the address of the event to Gabriel Ibrahim that Oscar Mohamed just " +
            "sent me in Simple SMS Messenger"
        val model = ScriptedModel(listOf("simplesms: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("simplesms", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("send_received_address"))
    }

    @Test
    fun `a pro expense add mission becomes the anchor step`() = runBlocking {
        val goal = "Add the following expenses into the pro expense:\nExpense: Therapy Sessions\n" +
            " amount_dollars: $307.01\n category_name: Health Care\n note: I may repeat this\n"
        val model = ScriptedModel(listOf("expense: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("expense", step.app)
        assertEquals(goal.trim(), step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("add_expense_swipe"))
    }

    @Test
    fun `a clock timer mission becomes the anchor step`() = runBlocking {
        val goal = "Create a timer with 0 hours, 1 minutes, and 3 seconds. Do not start the timer."
        val model = ScriptedModel(listOf("clock: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("clock", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("set_timer"))
    }

    @Test
    fun `a pro expense multi-delete mission becomes the anchor step`() = runBlocking {
        val goal = "Delete the following expenses from pro expense: Ride-Sharing, Flight Tickets, Taxi Fare."
        val model = ScriptedModel(listOf("expense: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("expense", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("delete_expense_three"))
    }

    @Test
    fun `an osmand marker mission becomes the anchor step`() = runBlocking {
        val goal = "Add a location marker for Planken, Liechtenstein in the OsmAnd maps app."
        val model = ScriptedModel(listOf("osmand: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("osmand", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("add_marker"))
    }

    @Test
    fun `a broccoli multi-delete mission becomes the anchor step`() = runBlocking {
        val goal = "Delete the following recipes from Broccoli app: Thai Peanut Noodle Salad, " +
            "Lentil Soup, Greek Salad Pita Pockets."
        val model = ScriptedModel(listOf("broccoli: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("broccoli", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("delete_recipe_three"))
    }

    @Test
    fun `a calendar relative-day delete mission becomes the anchor step`() = runBlocking {
        val goal = "In Simple Calendar Pro, delete all events scheduled for this Monday."
        val model = ScriptedModel(listOf("simplecalendarpro: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("simplecalendarpro", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("delete_day_events"))
    }

    @Test
    fun `a calendar absolute-date delete mission becomes the anchor step`() = runBlocking {
        val goal = "In Simple Calendar Pro, delete all the calendar events on 2023-10-27"
        val model = ScriptedModel(listOf("simplecalendarpro: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("simplecalendarpro", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("delete_date_events"))
    }

    @Test
    fun `a broccoli add-recipe mission becomes the anchor step`() = runBlocking {
        val goal = "Add the following recipes into the Broccoli app:\nRecipe: Chicken Caesar Salad Wrap\n" +
            " description: An ideal recipe for experimenting.\n servings: 3-4 servings\n" +
            " preparationTime: 2 hrs\n ingredients: as desired\n directions: Mix and serve.\n"
        val model = ScriptedModel(listOf("broccoli: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("broccoli", step.app)
        assertEquals(goal.trim(), step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("add_recipe"))
    }

    @Test
    fun `a settings toggle mission becomes the anchor step`() = runBlocking {
        val goal = "Turn wifi on."
        val model = ScriptedModel(listOf("settings: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("settings", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("wifi_on"))
    }

    @Test
    fun `a simple gallery copy mission becomes the anchor step`() = runBlocking {
        val goal = "In Simple Gallery Pro, copy receipt_2023_01_22_sure_frog.jpg in DCIM and save a copy " +
            "with the same name in Download"
        val model = ScriptedModel(listOf("simplegallerypro: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("simplegallerypro", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("copy_receipt"))
    }

    @Test
    fun `a simple draw pro mission becomes the anchor step`() = runBlocking {
        val goal = "Create a new drawing in Simple Draw Pro. Name it sketch.svg. Save it in the " +
            "Pictures folder within the sdk_gphone_x86_64 storage area."
        val model = ScriptedModel(listOf("simpledrawpro: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("simpledrawpro", step.app)
        assertEquals(goal, step.mission)
        assertTrue(model.requests.single().messages.first().content.contains("create_drawing"))
    }

    @Test
    fun `a files move mission becomes the anchor step`() = runBlocking {
        val goal = "Move the file holiday_photos.jpg from Podcasts within the sdk_gphone_x86_64 storage area " +
            "to the DCIM within the same sdk_gphone_x86_64 storage area in the Android filesystem."
        val model = ScriptedModel(listOf("files: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("files", step.app)
        assertEquals(goal, step.mission)
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("files"), system)
        assertTrue(system.contains("move_file"), system)
    }

    @Test
    fun `an audio recorder mission becomes the anchor step`() = runBlocking {
        val goal = "Record an audio clip using Audio Recorder app and save it."
        val model = ScriptedModel(listOf("audiorecorder: $goal"))
        val planner = planner(model)

        val step = planner.next(goal, emptyList(), emptyMap()).step as PlannedStep.Anchor

        assertEquals("audiorecorder", step.app)
        assertEquals(goal, step.mission)
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("audiorecorder"), system)
        assertTrue(system.contains("record_audio"), system)
    }
}
