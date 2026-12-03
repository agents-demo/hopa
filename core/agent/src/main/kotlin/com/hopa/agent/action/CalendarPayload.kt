package com.hopa.agent.action

import com.hopa.agent.turn.Handoff
import com.hopa.contracts.wire.Action
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Rebuilds a Calendar `createEvent` payload from the goal and the screen the
 * person is looking at. The model still chooses the function and the title, but
 * the time and the place address come from code, so "at 10" cannot become
 * 10:30 and a Maps place cannot lose its street.
 */
object CalendarPayload {
    private const val CALENDAR = "com.samsung.android.calendar"
    private const val ONE_HOUR_MS = 3_600_000L

    fun rewrite(
        action: Action,
        goal: String,
        screenText: String,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Action {
        if (action.kind != "app.function") {
            return action
        }
        if (!isCreateEvent(action)) {
            return action
        }
        val root = runCatching { Json.parseToJsonElement(action.text.orEmpty()) }
            .getOrNull() as? JsonObject ?: return action
        val parameters = (root["createEventParams"] as? JsonObject) ?: root
        val start = CalendarEventTime.parse(goal, now, zone)
        val address = Handoff.of(screenText).address
            .takeIf { it.isNotBlank() && goal.contains("map", ignoreCase = true) }
        if (start == null && address == null) {
            return action
        }
        val updated = parameters.toMutableMap()
        if (start != null) {
            updated["startDate"] = dateTime(start, zone)
            updated["endDate"] = dateTime(start + ONE_HOUR_MS, zone)
        }
        if (address != null) {
            if (updated["description"].string().isBlank()) {
                updated["description"] = JsonPrimitive(address)
            }
            if (updated["location"].string().isBlank()) {
                updated["location"] = JsonPrimitive(address)
            }
        }
        val wrapped = JsonObject(mapOf("createEventParams" to JsonObject(updated)))
        return action.copy(text = wrapped.toString())
    }

    private fun isCreateEvent(action: Action): Boolean {
        val app = action.app.orEmpty().trim().lowercase()
        val ref = action.ref.orEmpty()
        return app == CALENDAR || ref.contains("createEvent", ignoreCase = true)
    }

    private fun JsonElement?.string(): String = (this as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun dateTime(millis: Long, zone: ZoneId): JsonObject {
        val value = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone)
        return JsonObject(
            mapOf(
                "timeZone" to JsonPrimitive(zone.id),
                "date" to JsonObject(
                    mapOf(
                        "year" to JsonPrimitive(value.year),
                        "month" to JsonPrimitive(value.monthValue),
                        "day" to JsonPrimitive(value.dayOfMonth),
                    ),
                ),
                "timeOfDay" to JsonObject(
                    mapOf(
                        "hours" to JsonPrimitive(value.hour),
                        "minutes" to JsonPrimitive(value.minute),
                        "seconds" to JsonPrimitive(0),
                        "nanos" to JsonPrimitive(0),
                    ),
                ),
            ),
        )
    }
}
