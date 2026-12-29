package com.hopa.decision.anchor

import com.hopa.contracts.wire.ObservationNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The shared fixtures in `spec/anchors/gmail/`: the Kotlin port
 * must give the answers the Python prototype gives.
 */
class AnchorFixturesTest {
    private fun read(app: String, name: String): String =
        requireNotNull(javaClass.getResource("/anchors/$app/$name")) { "missing anchors/$app/$name" }.readText()

    private val app = AnchorCatalog.load(listOf("gmail")).single()

    private data class CaseVariant(val deviceModel: String?, val casesFile: String)

    private fun caseVariants(name: String): List<CaseVariant> {
        val graph = Json.parseToJsonElement(read(name, "graph.json")).jsonObject
        val models = (graph["models"] as? JsonObject) ?: JsonObject(emptyMap())
        val variants = mutableListOf(CaseVariant(null, "cases.json"))
        for ((model, element) in models) {
            val entry = element as? JsonObject ?: continue
            val cases = entry["cases"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "cases.json"
            variants += CaseVariant(model, cases)
        }
        return variants
    }

    @Test
    fun `every case gives the expected next state`() {
        for (name in AnchorCatalog.APPS) {
            for (variant in caseVariants(name)) {
                val rules = AnchorCatalog.load(listOf(name), variant.deviceModel).single().rules
                val cases = Json.parseToJsonElement(read(name, variant.casesFile))
                    .jsonObject.getValue("cases").jsonArray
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
                    assertEquals(case.text("expected"), actual, "$name ${variant.deviceModel} ${case.text("id")}")
                }
            }
        }
    }

    @Test
    fun `a graph variant selects its phone model package and states`() {
        val pixel = AnchorCatalog.load(listOf("camera"), "sdk_gphone64_x86_64").single()
        assertEquals("com.android.camera2", pixel.packageName)
        assertEquals("sdk_gphone64_x86_64", pixel.model)
        assertEquals(setOf("s1", "s2", "s3", "s4", "s5", "s6"), pixel.graph.states.keys)

        val miui = AnchorCatalog.load(listOf("camera"), "M2102J20SG").single()
        assertEquals("com.android.camera", miui.packageName)
        assertEquals("M2102J20SG", miui.model)
        assertEquals(setOf("s1", "s2", "s3", "s4", "s5"), miui.graph.states.keys)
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
    fun `graph transitions point at existing states`() {
        val models = AnchorCatalog.APPS.flatMap { name ->
            caseVariants(name).map { variant -> name to variant.deviceModel }
        }.distinct()
        for ((name, model) in models) {
            val loaded = AnchorCatalog.load(listOf(name), model).single()
            for (state in loaded.graph.states.values) {
                for (tr in state.transitions) {
                    assertEquals(
                        true,
                        tr.to in loaded.graph.states,
                        "${loaded.name} ${loaded.model} ${state.id} -> ${tr.to}",
                    )
                }
            }
        }
    }

    private fun JsonObject.text(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
}
