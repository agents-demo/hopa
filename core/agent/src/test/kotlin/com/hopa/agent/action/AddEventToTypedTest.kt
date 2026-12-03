package com.hopa.agent.action

import com.hopa.contracts.wire.Action
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId

class AddEventToTypedTest {

    private val now = LocalDateTime.of(2026, 12, 1, 10, 28)
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val goal = "Find a coffee shop near me in Google Maps, then add it to " +
        "my calendar tomorrow at 10"
    private val screen = "Baracchino Caffe\nHaGa'on Eliyahu St 4, Ramat Gan"
    private val installed = setOf("com.samsung.android.calendar")

    @Test
    fun `the manual editor becomes a typed createEvent`() {
        val action = Action(kind = "system.addEvent", text = "Coffee at Baracchino Caffe|tomorrow 10:00")

        val rewritten = AddEventToTyped.rewrite(action, goal, screen, installed, now, zone)
        val params = Json.parseToJsonElement(rewritten.text!!)
            .jsonObject["createEventParams"]!!.jsonObject
        val start = params["startDate"]!!.jsonObject["timeOfDay"]!!.jsonObject

        assertEquals("app.function", rewritten.kind)
        assertEquals("com.samsung.android.calendar", rewritten.app)
        assertEquals("createEvent", rewritten.ref)
        assertEquals("Coffee at Baracchino Caffe", params["title"]!!.jsonPrimitive.content)
        assertEquals("HaGa'on Eliyahu St 4, Ramat Gan", params["location"]!!.jsonPrimitive.content)
        assertEquals(10, start["hours"]!!.jsonPrimitive.int)
        assertEquals(0, start["minutes"]!!.jsonPrimitive.int)
    }

    @Test
    fun `a title without a time takes the time from the goal`() {
        val action = Action(
            kind = "system.addEvent",
            text = "Coffee at Baracchino Caffe, HaGa'on Eliyahu St 4, Ramat Gan",
        )

        val rewritten = AddEventToTyped.rewrite(action, goal, screen, installed, now, zone)
        val params = Json.parseToJsonElement(rewritten.text!!)
            .jsonObject["createEventParams"]!!.jsonObject
        val start = params["startDate"]!!.jsonObject["timeOfDay"]!!.jsonObject

        assertEquals("app.function", rewritten.kind)
        assertEquals(10, start["hours"]!!.jsonPrimitive.int)
        assertEquals(0, start["minutes"]!!.jsonPrimitive.int)
        assertEquals(
            "Coffee at Baracchino Caffe, HaGa'on Eliyahu St 4, Ramat Gan",
            params["title"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `a calendar goal without maps keeps the editor`() {
        val action = Action(kind = "system.addEvent", text = "Lunch|tomorrow 10:00")

        assertSame(
            action,
            AddEventToTyped.rewrite(action, "Add lunch to my calendar tomorrow at 10", screen, installed, now, zone),
        )
    }

    @Test
    fun `without the calendar app the editor stays`() {
        val action = Action(kind = "system.addEvent", text = "Coffee|tomorrow 10:00")

        assertSame(action, AddEventToTyped.rewrite(action, goal, screen, emptySet(), now, zone))
    }

    @Test
    fun `a bare title still gets the goal time`() {
        val action = Action(kind = "system.addEvent", text = "Coffee")

        val rewritten = AddEventToTyped.rewrite(action, goal, screen, installed, now, zone)

        assertEquals("app.function", rewritten.kind)
    }
}
