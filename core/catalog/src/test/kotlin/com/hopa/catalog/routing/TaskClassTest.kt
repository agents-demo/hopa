package com.hopa.catalog.routing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TaskClassTest {

    @Test
    fun a_taxi_goal_is_a_taxi() {
        assertEquals(TaskClass.TAXI, TaskClass.of("order a taxi to the station"))
        val nonEnglish = TaskClass.keywords(TaskClass.TAXI).first { word ->
            word.any { it.code > 127 }
        }
        assertEquals(TaskClass.TAXI, TaskClass.of("call $nonEnglish"))
    }

    @Test
    fun food_and_groceries_stay_apart() {
        assertEquals(TaskClass.FOOD, TaskClass.of("order dinner from the pizza place"))
        assertEquals(TaskClass.GROCERY, TaskClass.of("buy groceries for the week"))
    }

    @Test
    fun calendar_and_reminder_are_different() {
        assertEquals(TaskClass.CALENDAR, TaskClass.of("add a meeting on Tuesday"))
        assertEquals(TaskClass.REMINDER, TaskClass.of("remind me to call the plumber"))
    }

    @Test
    fun the_longest_keyword_wins() {
        assertEquals(TaskClass.NAVIGATION, TaskClass.of("navigate to the address"))
    }

    @Test
    fun an_unknown_goal_has_no_class() {
        assertNull(TaskClass.of("tell me a joke"))
        assertNull(TaskClass.of(""))
    }

    @Test
    fun the_shipped_book_covers_every_class() {
        val covered = TaskClass.entries.count { TaskClass.keywords(it).isNotEmpty() }
        assertEquals(TaskClass.entries.size, covered)
        assertTrue(
            TaskClass.keywords(TaskClass.TAXI).any { word -> word.any { it.code > 127 } },
        )
    }
}
