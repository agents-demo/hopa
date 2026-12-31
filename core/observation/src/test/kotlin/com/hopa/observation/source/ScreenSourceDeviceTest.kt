package com.hopa.observation.source

import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScreenSourceDeviceTest {
    private fun observation(id: String) = Observation(
        id = id,
        timestamp = 0,
        screenSize = ScreenSize(width = 1, height = 1),
        text = id,
        tree = ObservationNode(type = "root"),
    )

    private open class FakeDevice(
        private val id: String? = null,
        private val delayMs: Long = 0,
        private val fail: Boolean = false,
    ) : DevicePort {
        var acted = mutableListOf<String>()
        var observed = 0
        var functions = mutableListOf<String>()
        var shot: ByteArray? = "frame".toByteArray()

        override suspend fun observe(): Observation {
            observed++
            if (delayMs > 0) delay(delayMs)
            if (fail) error("no tree")
            return Observation(
                id = id ?: "none",
                timestamp = 0,
                screenSize = ScreenSize(width = 1, height = 1),
                tree = ObservationNode(type = "root"),
            )
        }

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            acted += "tap"
        }

        override suspend fun type(text: String, ref: String?) {
            acted += "type"
        }

        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit

        override suspend fun pressBack() = Unit

        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) = Unit

        override suspend fun stop(packageName: String) = Unit

        override suspend fun foreground(): String = ""

        override suspend fun screenshot(): ByteArray? = shot

        override fun lastScreenshot(): ByteArray? = shot

        override suspend fun screenshotFresh(): ByteArray? = shot

        override suspend fun appFunction(packageName: String, function: String, parameters: String): String {
            functions += "$packageName#$function $parameters"
            return "ok"
        }

        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    @Test
    fun `the first source that answers wins`() = runBlocking {
        val bridge = FakeDevice("bridge")
        val accessibility = FakeDevice("accessibility")
        val fallback = FakeDevice("fallback")
        val device = ScreenSourceDevice(
            listOf(ScreenSource("bridge", bridge, 1_000), ScreenSource("accessibility", accessibility, 1_000)),
            fallback,
        )

        assertEquals("bridge", device.observe().id)
        assertEquals("bridge", device.sourceName)
        assertEquals(0, accessibility.observed)
    }

    @Test
    fun `a slow source is skipped after its budget`() = runBlocking {
        val bridge = FakeDevice("bridge", delayMs = 500)
        val accessibility = FakeDevice("accessibility")
        val device = ScreenSourceDevice(
            listOf(ScreenSource("bridge", bridge, 50), ScreenSource("accessibility", accessibility, 1_000)),
            FakeDevice(),
        )

        assertEquals("accessibility", device.observe().id)
        assertEquals("accessibility", device.sourceName)
    }

    @Test
    fun `a failing source does not end the turn`() = runBlocking {
        val bridge = FakeDevice(fail = true)
        val accessibility = FakeDevice("accessibility")
        val device = ScreenSourceDevice(
            listOf(ScreenSource("bridge", bridge, 1_000), ScreenSource("accessibility", accessibility, 1_000)),
            FakeDevice(),
        )

        assertEquals("accessibility", device.observe().id)
    }

    @Test
    fun `screenshot helpers go to the source that observed`() = runBlocking {
        val accessibility = FakeDevice("accessibility")
        val device = ScreenSourceDevice(
            listOf(ScreenSource("accessibility", accessibility, 1_000)),
            FakeDevice("fallback"),
        )

        device.observe()

        assertEquals("frame", device.lastScreenshot()?.decodeToString())
        assertEquals("frame", device.screenshotFresh()?.decodeToString())
    }

    @Test
    fun `actions go to the source that observed`() = runBlocking {
        val bridge = FakeDevice("bridge")
        val accessibility = FakeDevice("accessibility")
        val device = ScreenSourceDevice(
            listOf(ScreenSource("bridge", bridge, 1_000), ScreenSource("accessibility", accessibility, 1_000)),
            FakeDevice(),
        )

        device.observe()
        device.tap("e1")
        device.type("hi", "e1")

        assertEquals(listOf("tap", "type"), bridge.acted)
        assertTrue(accessibility.acted.isEmpty())
    }

    @Test
    fun `a typed call goes to the source that observed`() = runBlocking {
        val bridge = FakeDevice("bridge")
        val accessibility = FakeDevice("accessibility")
        val device = ScreenSourceDevice(
            listOf(ScreenSource("bridge", bridge, 1_000), ScreenSource("accessibility", accessibility, 1_000)),
            FakeDevice(),
        )

        device.observe()
        val result = device.appFunction("com.example.clock", "showStopwatch", "{}")

        assertEquals("ok", result)
        assertEquals(
            listOf("com.example.clock#showStopwatch {}"),
            bridge.functions,
        )
        assertTrue(accessibility.functions.isEmpty())
    }

    @Test
    fun `a typed call uses the helper even when the visible screen observed`() = runBlocking {
        val accessibility = FakeDevice("accessibility")
        val helper = FakeDevice("helper")
        val device = ScreenSourceDevice(
            listOf(ScreenSource("accessibility", accessibility, 1_000)),
            FakeDevice(),
            typedCalls = helper,
        )

        device.observe()
        val result = device.appFunction("com.example.calendar", "createEvent", "{}")

        assertEquals("ok", result)
        assertEquals(
            listOf("com.example.calendar#createEvent {}"),
            helper.functions,
        )
        assertTrue(accessibility.functions.isEmpty())
    }

    @Test
    fun `no source falls back and says so`() = runBlocking {
        val fallback = FakeDevice("fallback")
        val device = ScreenSourceDevice(
            listOf(ScreenSource("bridge", FakeDevice(fail = true), 100)),
            fallback,
        )

        assertEquals("fallback", device.observe().id)
        assertEquals("fallback", device.sourceName)
    }
}
