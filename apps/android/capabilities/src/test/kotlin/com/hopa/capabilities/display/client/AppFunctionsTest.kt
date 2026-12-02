package com.hopa.capabilities.display.client

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppFunctionsTest {
    @Test
    fun `schema names are collected once`() {
        val json = """
            {
              "com.example.app": [
                {
                  "AppFunctionStaticMetadata-1": {
                    "schemaName": ["openSettings", "readList"],
                    "serviceName": ["com.example.Service"]
                  }
                },
                {
                  "AppFunctionStaticMetadata-2": {
                    "schemaName": ["openSettings"]
                  }
                }
              ]
            }
        """.trimIndent()
        assertEquals(listOf("openSettings", "readList"), AppFunctions.names(json))
    }

    @Test
    fun `a helper error has no names`() {
        assertTrue(AppFunctions.names("err app functions are not supported").isEmpty())
    }

    @Test
    fun `a short function name resolves to the published id`() {
        val functions = listOf(
            DeclaredFunction(
                "com.example.clock",
                "showStopwatch",
                "com.example.clock#StopwatchCrossAppFunctions_showStopwatch",
            ),
            DeclaredFunction("com.example.clock", "getAlarms", "com.example.clock#Alarm_getAlarms"),
        )

        assertEquals(
            "com.example.clock#StopwatchCrossAppFunctions_showStopwatch",
            AppFunctions.resolve(functions, "showStopwatch"),
        )
        assertEquals(
            "com.example.clock#StopwatchCrossAppFunctions_showStopwatch",
            AppFunctions.resolve(functions, "com.example.clock#showStopwatch"),
        )
        assertEquals(
            "com.example.clock#Alarm_getAlarms",
            AppFunctions.resolve(functions, "getAlarms"),
        )
    }

    @Test
    fun `a full id and an unknown id are left alone`() {
        val functions = listOf(
            DeclaredFunction("com.example.clock", "getAlarms", "com.example.clock#Alarm_getAlarms"),
        )

        assertEquals(
            "com.example.clock#Alarm_getAlarms",
            AppFunctions.resolve(functions, "com.example.clock#Alarm_getAlarms"),
        )
        assertEquals("noSuchFunction", AppFunctions.resolve(functions, "noSuchFunction"))
    }

    @Test
    fun `a function keeps its callable id and schema version`() {
        val json = """
            {
              "com.example.app": [
                {
                  "AppFunctionStaticMetadata-com.example.app": {
                    "schemaName": ["getEvents"],
                    "schemaCategory": ["calendar"],
                    "schemaVersion": [3],
                    "functionId": ["com.example.app#getEvents"],
                    "packageName": ["com.example.app"]
                  }
                }
              ]
            }
        """.trimIndent()

        val function = AppFunctions.functions(json).single()
        assertEquals("com.example.app", function.packageName)
        assertEquals("getEvents", function.name)
        assertEquals("com.example.app#getEvents", function.functionId)
        assertEquals("calendar", function.category)
        assertEquals(3L, function.version)
    }

    @Test
    fun `a function the goal names survives the limit`() {
        val functions = listOf(
            DeclaredFunction("com.example.clock", "getAlarms", "com.example.clock#getAlarms", "alarm"),
            DeclaredFunction("com.example.clock", "createAlarm", "com.example.clock#createAlarm", "alarm"),
            DeclaredFunction("com.example.clock", "startStopwatch", "com.example.clock#startStopwatch"),
            DeclaredFunction("com.example.clock", "setTimer", "com.example.clock#setTimer"),
            DeclaredFunction("com.example.clock", "deleteAlarm", "com.example.clock#deleteAlarm", "alarm"),
            DeclaredFunction("com.example.clock", "getWorldClock", "com.example.clock#getWorldClock"),
        )

        val ranked = AppFunctions.ranked(functions, "call the app function startStopwatch", 2)

        assertEquals("startStopwatch", ranked.first().name)
        assertEquals(2, ranked.size)
    }

    @Test
    fun `goal words still pick an alarm function without naming it exactly`() {
        val functions = listOf(
            DeclaredFunction("com.example.clock", "startStopwatch", "com.example.clock#startStopwatch"),
            DeclaredFunction("com.example.clock", "getAlarms", "com.example.clock#getAlarms", "alarm"),
            DeclaredFunction("com.example.clock", "setTimer", "com.example.clock#setTimer"),
        )

        val ranked = AppFunctions.ranked(functions, "show my alarms", 1)

        assertEquals("getAlarms", ranked.single().name)
    }

    @Test
    fun `a short goal keeps the platform order`() {
        val functions = listOf(
            DeclaredFunction("com.example.clock", "getAlarms", "com.example.clock#getAlarms"),
            DeclaredFunction("com.example.clock", "setTimer", "com.example.clock#setTimer"),
        )

        assertEquals(
            listOf("getAlarms", "setTimer"),
            AppFunctions.ranked(functions, "go", 2).map { it.name },
        )
    }
}
