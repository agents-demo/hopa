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

class CalendarPayloadTest {

    private val now = LocalDateTime.of(2026, 12, 1, 10, 28)
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val goal = "Find a coffee shop near me in Google Maps, then add it to " +
        "my calendar tomorrow at 10"
    private val screen = "Baracchino Caffe\nHaGa'on Eliyahu St 4, Ramat Gan"

    private val createEvent = Action(
        kind = "app.function",
        app = "com.samsung.android.calendar",
        ref = "com.samsung.android.app.calendar.crossapp#CrossAppEvent_createEvent",
        text = """{"createEventParams":{"title":"Coffee at Baracchino Caffe",""" +
            """"description":"","location":"",""" +
            """"startDate":{"timeZone":"Asia/Jerusalem","date":{"year":2026,"month":12,""" +
            """"day":2},"timeOfDay":{"hours":10,"minutes":30,"seconds":0,"nanos":0}},""" +
            """"endDate":{"timeZone":"Asia/Jerusalem","date":{"year":2026,"month":12,"day":2},""" +
            """"timeOfDay":{"hours":11,"minutes":30,"seconds":0,"nanos":0}}}}""",
    )

    @Test
    fun `the goal time and the place address replace the model's payload`() {
        val rewritten = CalendarPayload.rewrite(createEvent, goal, screen, now, zone)
        val params = Json.parseToJsonElement(rewritten.text!!)
            .jsonObject["createEventParams"]!!.jsonObject
        val start = params["startDate"]!!.jsonObject["timeOfDay"]!!.jsonObject
        val end = params["endDate"]!!.jsonObject["timeOfDay"]!!.jsonObject

        assertEquals(10, start["hours"]!!.jsonPrimitive.int)
        assertEquals(0, start["minutes"]!!.jsonPrimitive.int)
        assertEquals(11, end["hours"]!!.jsonPrimitive.int)
        assertEquals(0, end["minutes"]!!.jsonPrimitive.int)
        assertEquals("HaGa'on Eliyahu St 4, Ramat Gan", params["description"]!!.jsonPrimitive.content)
        assertEquals("HaGa'on Eliyahu St 4, Ramat Gan", params["location"]!!.jsonPrimitive.content)
        assertEquals("Coffee at Baracchino Caffe", params["title"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an address the model already wrote is kept`() {
        val withAddress = createEvent.copy(
            text = createEvent.text!!.replace(
                """"location":""""",
                """"location":"My own place"""",
            ),
        )

        val rewritten = CalendarPayload.rewrite(withAddress, goal, screen, now, zone)
        val params = Json.parseToJsonElement(rewritten.text!!)
            .jsonObject["createEventParams"]!!.jsonObject

        assertEquals("My own place", params["location"]!!.jsonPrimitive.content)
    }

    @Test
    fun `another app is left alone`() {
        val action = Action(kind = "app.function", app = "com.example.clock", ref = "showStopwatch")

        assertSame(action, CalendarPayload.rewrite(action, goal, screen, now, zone))
    }

    @Test
    fun `a goal without maps does not borrow an address from the screen`() {
        val rewritten = CalendarPayload.rewrite(
            createEvent,
            "Add coffee to my calendar tomorrow at 10",
            screen,
            now,
            zone,
        )
        val params = Json.parseToJsonElement(rewritten.text!!)
            .jsonObject["createEventParams"]!!.jsonObject

        assertEquals("", params["description"]!!.jsonPrimitive.content)
        assertEquals(0, (params["startDate"]!!.jsonObject["timeOfDay"]!!.jsonObject)["minutes"]!!.jsonPrimitive.int)
    }
}
