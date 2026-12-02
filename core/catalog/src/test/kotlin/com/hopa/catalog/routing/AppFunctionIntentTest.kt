package com.hopa.catalog.routing

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppFunctionIntentTest {

    @Test
    fun an_explicit_call_reaches_the_model() {
        assertTrue(AppFunctionIntent.asks("Call the app function getAlarms in the Clock app"))
        assertTrue(AppFunctionIntent.asks("Use the typed function createAlarm"))
        assertTrue(AppFunctionIntent.asks("Invoke the function getEvents"))
    }

    @Test
    fun a_plain_task_is_not_forced_through_the_model() {
        assertFalse(AppFunctionIntent.asks("Open Uber and show the ride options"))
        assertFalse(AppFunctionIntent.asks("Set an alarm for 7"))
        assertFalse(AppFunctionIntent.asks(""))
    }
}
