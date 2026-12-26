package com.hopa.decision.anchor

import com.hopa.contracts.wire.ObservationNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The shared fixtures in `spec/anchors/gmail/`: the Kotlin port
 * must give the answers the Python prototype gives.
 */
class AnchorFixturesTest {
    private fun read(app: String, name: String): String =
        requireNotNull(javaClass.getResource("/anchors/$app/$name")) { "missing anchors/$app/$name" }.readText()

    private val app = AnchorCatalog.load(listOf("gmail")).single()

    @Test
    fun `every case gives the expected next state`() {
        for (name in AnchorCatalog.APPS) {
            val rules = AnchorCatalog.load(listOf(name)).single().rules
            val cases = Json.parseToJsonElement(read(name, "cases.json")).jsonObject.getValue("cases").jsonArray
            for (element in cases) {
                val case = element.jsonObject
                val calls = case.getValue("calls").jsonArray.map { it.jsonPrimitive.content }
                val options = case.getValue("options").jsonArray.map { it.jsonPrimitive.content }.toSet()
                val prediction = AnchorEngine.predict(
                    rules,
                    case.text("task"),
                    calls,
                    options,
                    question = case.text("question"),
                    kind = case.text("kind"),
                )
                val actual = if (prediction.askModel) "ask_model" else prediction.chosen
                assertEquals(case.text("expected"), actual, "$name ${case.text("id")}")
            }
        }
    }

    @Test
    fun `every shipped app loads`() {
        assertEquals(AnchorCatalog.APPS.size, AnchorCatalog.load().size)
    }

    @Test
    fun `every prompt parses as the fixture says`() {
        for (name in AnchorCatalog.APPS) {
            val stream = javaClass.getResourceAsStream("/anchors/$name/prompts.json") ?: continue
            val loaded = AnchorCatalog.load(listOf(name)).single()
            val prompts = Json.parseToJsonElement(stream.readBytes().decodeToString())
                .jsonObject.getValue("prompts").jsonArray
            for (element in prompts) {
                val case = element.jsonObject
                val parsed = MissionParser.parse(loaded, case.text("prompt"))
                assertEquals(case.text("status"), parsed.status, "$name ${case.text("prompt")}: ${parsed.reason}")
                if (parsed.status == "OK") {
                    assertEquals(case.text("kind"), parsed.kind, case.text("prompt"))
                    val vars = case.getValue("vars").jsonObject.mapValues { it.value.jsonPrimitive.content }
                    assertEquals(vars, parsed.variables, case.text("prompt"))
                }
            }
        }
    }

    @Test
    fun `whatsapp home variants beat the hidden updates landmarks`() {
        val whatsapp = AnchorCatalog.load(listOf("whatsapp")).single()
        assertEquals(setOf("s1", "s46"), whatsapp.homeStates)
        fun node(id: String, text: String = "", desc: String = "") =
            ObservationNode(id = "com.whatsapp:id/$id", text = text, description = desc)
        val activeChats = ObservationNode(
            id = "com.whatsapp:id/navigation_bar_item_large_label_view",
            text = "Chats",
        )
        // The Updates page stays in the accessibility tree as hidden children;
        // its landmarks must not outrank either home variant.
        val hiddenUpdates = listOf(
            node("my_status_row_container"),
            node("addon_button"),
            node("extended_mini_fab"),
        )
        val hiddenChats = listOf(
            node("search_bar_inner_layout"),
            node("fabText", text = "Send message"),
            node("conversations_row_contact_name", text = "Yoni"),
            node("fab", desc = "New chat"),
            node("menuitem_overflow"),
        )
        fun identify(children: List<ObservationNode>, variables: Map<String, String> = emptyMap()): String? =
            ScreenMatcher.identify(
                whatsapp.graph,
                ScreenMatcher.flatten(ObservationNode(ref = "root", type = "root", children = children)),
                variables,
            )
        assertEquals(
            "s1",
            identify(
                listOf(
                    node("search_bar_inner_layout"),
                    node("fabText", text = "Send message"),
                    node("menuitem_overflow"),
                    activeChats,
                ) + hiddenUpdates,
            ),
        )
        assertEquals(
            "s46",
            identify(
                listOf(
                    node("search_bar_inner_layout"),
                    node("conversations_row_contact_name", text = "Yoni"),
                    node("fab", desc = "New chat"),
                    node("menuitem_overflow"),
                    activeChats,
                ) + hiddenUpdates,
            ),
        )
        val activeUpdates = ObservationNode(
            id = "com.whatsapp:id/navigation_bar_item_large_label_view",
            text = "Updates",
        )
        assertEquals(
            "s6",
            identify(hiddenChats + hiddenUpdates + activeUpdates),
        )
        assertEquals(
            "s3",
            identify(
                listOf(
                    node("search_clear_btn"),
                    node("conversations_row_contact_name", text = "Yoni"),
                    ObservationNode(text = "PEOPLE"),
                    ObservationNode(text = "MESSAGES"),
                ),
            ),
        )
        assertEquals(
            "s47",
            identify(
                listOf(
                    node("search_clear_btn"),
                    node("conversations_row_contact_name", text = "Yoni"),
                    ObservationNode(text = "CHATS"),
                    ObservationNode(text = "MESSAGES"),
                    node("search_no_matches"),
                ),
            ),
        )
    }

    @Test
    fun `regex predicates and clickable row subtree selectors match`() {
        val title = ObservationNode(text = "Vendor Negotiation Meeting", bounds = listOf(39, 398, 1041, 455))
        val body = ObservationNode(text = "100 people were present", bounds = listOf(105, 782, 538, 835))
        val row = ObservationNode(
            type = "android.view.ViewGroup",
            clickable = true,
            bounds = listOf(0, 372, 1080, 484),
            children = listOf(title),
        )
        val flat = ScreenMatcher.flatten(
            ObservationNode(ref = "root", type = "root", children = listOf(row, body)),
        )
        val variables = mapOf("title" to "Vendor Negotiation Meeting")

        assertTrue(
            ScreenMatcher.holds(
                Condition(
                    kind = "text_regex",
                    values = listOf("""(?i)\d+\s+(?:people|attendees|individuals|participants)\s+were present"""),
                ),
                flat,
                variables,
            ),
        )
        val (rowHit, rowError) = ScreenMatcher.resolve(
            Selector(
                by = "class",
                value = "ViewGroup",
                match = "icontains",
                clickableOnly = true,
                subtreeText = "\${title}",
                tapPoint = 0.3f to 0.5f,
            ),
            flat,
            variables,
        )
        assertEquals(null, rowError)
        assertTrue(rowHit?.node?.clickable == true)
        val (bodyHit, bodyError) = ScreenMatcher.resolve(
            Selector(
                by = "text",
                value = """(?i)^\d+\s+(?:people|attendees|individuals|participants)\b.*$""",
                match = "regex",
            ),
            flat,
            variables,
        )
        assertEquals(null, bodyError)
        assertEquals("100 people were present", bodyHit?.node?.text)
        val taskRow = ObservationNode(
            type = "android.widget.RelativeLayout",
            clickable = true,
            bounds = listOf(0, 300, 1080, 450),
            children = listOf(
                ObservationNode(text = "Submit expense report", bounds = listOf(10, 300, 600, 350)),
                ObservationNode(id = "org.tasks:id/due_date", text = "Oct 24", bounds = listOf(800, 300, 1000, 350)),
                ObservationNode(text = "Today", bounds = listOf(10, 370, 200, 420)),
            ),
        )
        val taskNodes = ScreenMatcher.flatten(
            ObservationNode(ref = "root", type = "root", children = listOf(taskRow)),
        )
        val (taskTitle, taskError) = ScreenMatcher.resolve(
            Selector(
                by = "resource-id",
                value = "org.tasks:id/title",
                match = "exact",
                rowText = "Oct 24",
                rowTextId = "org.tasks:id/due_date",
            ),
            taskNodes.map { f ->
                if (f.node.text == "Submit expense report") f.copy(node = f.node.copy(id = "org.tasks:id/title")) else f
            },
            emptyMap(),
        )
        assertEquals(null, taskError)
        assertEquals("Submit expense report", taskTitle?.node?.text)
        assertEquals(
            null,
            ScreenMatcher.resolve(
                Selector(
                    by = "resource-id",
                    value = "org.tasks:id/title",
                    match = "exact",
                    rowText = "Today",
                    rowTextId = "org.tasks:id/due_date",
                ),
                taskNodes.map { f ->
                    if (f.node.text == "Submit expense report") f.copy(node = f.node.copy(id = "org.tasks:id/title")) else f
                },
                emptyMap(),
            ).first,
        )
    }

    @Test
    fun `duplicate row selector keeps only identical row signatures`() {
        fun row(name: String, amount: String) = ObservationNode(
            id = "com.example:id/cd_expense",
            type = "android.widget.RelativeLayout",
            clickable = true,
            bounds = listOf(0, 100, 1080, 250),
            children = listOf(
                ObservationNode(
                    id = "com.example:id/tv_name",
                    text = name,
                    bounds = listOf(10, 100, 500, 150),
                ),
                ObservationNode(text = amount, bounds = listOf(600, 100, 900, 150)),
            ),
        )
        val flat = ScreenMatcher.flatten(
            ObservationNode(
                ref = "root",
                type = "root",
                children = listOf(
                    row("Books", "10"),
                    row("Public Transit", "204.41"),
                    row("Public Transit", "204.41"),
                ),
            ),
        )
        val selector = Selector(
            by = "resource-id",
            value = "com.example:id/tv_name",
            match = "exact",
            duplicateRow = true,
            duplicateRowId = "com.example:id/cd_expense",
            childIndex = 1,
        )
        val (hit, error) = ScreenMatcher.resolve(selector, flat, emptyMap())
        assertEquals(null, error)
        assertEquals("Public Transit", hit?.node?.text)
        // A unique row has no duplicate signature and is filtered out.
        val uniqueSelector = selector.copy(childIndex = null)
        val uniqueRows = ScreenMatcher.flatten(
            ObservationNode(
                ref = "root",
                type = "root",
                children = listOf(row("Books", "10")),
            ),
        )
        assertEquals(null, ScreenMatcher.resolve(uniqueSelector, uniqueRows, emptyMap()).first)
    }

    @Test
    fun `limit keeps the first matches after a header`() {
        fun title(text: String) = ObservationNode(id = "org.tasks:id/title", text = text)
        val header = ObservationNode(id = "org.tasks:id/header", text = "Completed")
        val flat = ScreenMatcher.flatten(
            ObservationNode(
                ref = "root",
                type = "root",
                children = listOf(title("Before"), header, title("One"), title("Two"), title("Three"), title("Four")),
            ),
        )
        val selector = Selector(
            by = "resource-id",
            value = "org.tasks:id/title",
            match = "exact",
            precedingId = "org.tasks:id/header",
            precedingTextRegex = "^Completed$",
            all = true,
            limit = 3,
        )
        assertEquals(listOf("One", "Two", "Three"), ScreenMatcher.resolveAll(selector, flat, emptyMap()))
    }

    @Test
    fun `nearest colour selector picks the closest palette swatch`() {
        val flat = ScreenMatcher.flatten(
            ObservationNode(
                ref = "root",
                type = "root",
                children = listOf(
                    ObservationNode(description = "color #e40000", clickable = true),
                    ObservationNode(description = "color #007473", clickable = true),
                    ObservationNode(description = "color #000072", clickable = true),
                ),
            ),
        )
        val (hit, error) = ScreenMatcher.resolve(
            Selector(
                by = "desc",
                value = "color ",
                match = "icontains",
                nearestColorTarget = "${'$'}{target}",
            ),
            flat,
            mapOf("target" to "#007472"),
        )
        assertEquals(null, error)
        assertEquals("color #007473", hit?.node?.description)
    }

    @Test
    fun `mission kinds keep overlapping screen states apart`() {
        val app = AnchorCatalog.load(listOf("simplecalendarpro")).single()
        val flat = ScreenMatcher.flatten(
            ObservationNode(
                ref = "root",
                type = "root",
                children = listOf(
                    ObservationNode(id = "com.simplemobiletools.calendar.pro:id/event_coordinator"),
                    ObservationNode(id = "com.simplemobiletools.calendar.pro:id/save"),
                    ObservationNode(
                        id = "com.simplemobiletools.calendar.pro:id/event_title",
                        text = "Call with the Team",
                    ),
                    ObservationNode(
                        id = "com.simplemobiletools.calendar.pro:id/event_description",
                        text = "We will understand upcoming project milestones.",
                    ),
                    ObservationNode(id = "com.simplemobiletools.calendar.pro:id/event_location"),
                ),
            ),
        )
        val vars = mapOf(
            "title" to "Call with the Team",
            "description" to "We will understand upcoming project milestones.",
        )
        assertEquals("s1", ScreenMatcher.identify(app.graph, flat, vars, kind = "add_event"))
        assertEquals("sLoc", ScreenMatcher.identify(app.graph, flat, vars, kind = "event_location"))
    }

    @Test
    fun `a row text regex with a missing variable does not throw`() {
        val flat = ScreenMatcher.flatten(
            ObservationNode(
                ref = "root",
                type = "root",
                children = listOf(
                    ObservationNode(
                        id = "de.dennisguse.opentracks:id/track_list_item_time_distance",
                        text = "30:00",
                    ),
                ),
            ),
        )
        val (hit, error) = ScreenMatcher.resolve(
            Selector(
                by = "resource-id",
                value = "de.dennisguse.opentracks:id/track_list_item_time_distance",
                match = "exact",
                rowTextRegex = "^(?:\${range_regex})$",
            ),
            flat,
            emptyMap(),
        )
        assertEquals(null, hit)
        assertEquals("selector matched 0 nodes", error)
    }

    @Test
    fun `graph transitions point at existing states`() {
        for (loaded in AnchorCatalog.load()) {
            for (state in loaded.graph.states.values) {
                for (tr in state.transitions) {
                    assertEquals(true, tr.to in loaded.graph.states, "${loaded.name} ${state.id} -> ${tr.to}")
                }
            }
        }
    }

    private fun JsonObject.text(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
}
