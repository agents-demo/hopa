package com.hopa.decision.anchor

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
        val prompts = Json.parseToJsonElement(read("gmail", "prompts.json")).jsonObject.getValue("prompts").jsonArray
        for (element in prompts) {
            val case = element.jsonObject
            val parsed = MissionParser.parse(app, case.text("prompt"))
            assertEquals(case.text("status"), parsed.status, "${case.text("prompt")}: ${parsed.reason}")
            if (parsed.status == "OK") {
                assertEquals(case.text("kind"), parsed.kind)
                val vars = case.getValue("vars").jsonObject.mapValues { it.value.jsonPrimitive.content }
                assertEquals(vars, parsed.variables, case.text("prompt"))
            }
        }
    }

    @Test
    fun `graph transitions point at existing states`() {
        for (state in app.graph.states.values) {
            for (tr in state.transitions) {
                assertEquals(true, tr.to in app.graph.states, "${state.id} -> ${tr.to}")
            }
        }
    }

    private fun JsonObject.text(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
}
