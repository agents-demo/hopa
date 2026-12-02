package com.hopa.agent.action

import com.hopa.agent.turn.Handoff
import com.hopa.contracts.wire.Action
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * A Maps -> Calendar goal must not depend on a manual Save. When the model
 * chooses the `system.addEvent` editor, this turns it into the Calendar
 * `createEvent` call with the same title and parsed time; the address comes
 * from the Maps card the person is looking at.
 */
object AddEventToTyped {
    private const val CALENDAR = "com.samsung.android.calendar"

    fun rewrite(
        action: Action,
        goal: String,
        screenText: String,
        installed: Set<String>,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Action {
        if (action.kind != "system.addEvent") {
            return action
        }
        val lower = goal.lowercase()
        if (!lower.contains("map") || !lower.contains("calendar")) {
            return action
        }
        if (installed.none { it.equals(CALENDAR, true) }) {
            return action
        }
        val draft = EventText.parse(action.text.orEmpty(), now, zone)
            ?: looseDraft(action.text.orEmpty(), goal, now, zone)
            ?: return action
        val address = Handoff.of(screenText).address
        val parameters = JsonObject(
            mapOf(
                "title" to JsonPrimitive(draft.title),
                "description" to JsonPrimitive(address),
                "location" to JsonPrimitive(address),
                "startDate" to dateTime(draft.startMillis, zone),
                "endDate" to dateTime(draft.endMillis, zone),
            ),
        )
        val wrapped = JsonObject(mapOf("createEventParams" to parameters))
        return Action(
            kind = "app.function",
            app = CALENDAR,
            ref = "createEvent",
            text = wrapped.toString(),
            timeoutMs = action.timeoutMs,
        )
    }

    /**
     * The model sometimes writes the title without `|time`. The goal still has
     * the time ("tomorrow at 10"), so keep the title and take the time from it.
     */
    private fun looseDraft(text: String, goal: String, now: LocalDateTime, zone: ZoneId): EventDraft? {
        val start = CalendarEventTime.parse(goal, now, zone) ?: return null
        val title = text.trim()
            .substringBefore("|")
            .replace(Regex("""(?i)\s+(?:tomorrow|today).*$"""), "")
            .trim()
            .ifBlank { "Event" }
        return EventDraft(title = title, startMillis = start, endMillis = start + 3_600_000L)
    }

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
