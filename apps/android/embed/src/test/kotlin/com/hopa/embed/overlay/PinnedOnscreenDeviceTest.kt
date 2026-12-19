package com.hopa.embed.overlay

import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test

class PinnedOnscreenDeviceTest {
    private val target = "com.hopa.agent"

    /** Records mutating calls and reports whatever foreground the test sets. */
    private class FakeDevice(var foreground: String = "") : DevicePort {
        var taps = 0
        var types = 0
        val launches = mutableListOf<String>()

        override suspend fun observe(): Observation = Observation(
            id = "obs",
            timestamp = 0L,
            screenSize = ScreenSize(width = 0, height = 0),
            tree = ObservationNode(type = "root"),
        )

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps++
        }

        override suspend fun type(text: String, ref: String?) {
            types++
        }

        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit

        override suspend fun pressBack() = Unit

        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            launches += packageName
        }

        override suspend fun stop(packageName: String) = Unit

        override suspend fun foreground(): String = foreground

        override suspend fun screenshot(): ByteArray? = null

        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    @Test
    fun `a tap is refused once another app is in front`() = runTest {
        val fake = FakeDevice(foreground = "com.other.app")
        val pinned = PinnedOnscreenDevice(fake, target)
        try {
            pinned.tap()
            fail("expected LeftTargetException")
        } catch (expected: LeftTargetException) {
            assertEquals(target, expected.expected)
            assertEquals("com.other.app", expected.actual)
        }
        assertEquals(0, fake.taps)
    }

    @Test
    fun `a type is refused once another app is in front`() = runTest {
        val fake = FakeDevice(foreground = "com.other.app")
        val pinned = PinnedOnscreenDevice(fake, target)
        try {
            pinned.type("hello")
            fail("expected LeftTargetException")
        } catch (expected: LeftTargetException) {
            assertEquals(target, expected.expected)
            assertEquals("com.other.app", expected.actual)
        }
        assertEquals(0, fake.types)
    }

    @Test
    fun `a tap goes through when the target app is in front`() = runTest {
        val fake = FakeDevice(foreground = target)
        val pinned = PinnedOnscreenDevice(fake, target)
        pinned.tap()
        assertEquals(1, fake.taps)
    }

    @Test
    fun `a blank foreground refuses the tap, fail closed`() = runTest {
        val fake = FakeDevice(foreground = "")
        val pinned = PinnedOnscreenDevice(fake, target)
        try {
            pinned.tap()
            fail("expected LeftTargetException")
        } catch (expected: LeftTargetException) {
            assertEquals(target, expected.expected)
            assertEquals("", expected.actual)
        }
        assertEquals(0, fake.taps)
    }

    @Test
    fun `a launch of another package is refused`() = runTest {
        val fake = FakeDevice(foreground = target)
        val pinned = PinnedOnscreenDevice(fake, target)
        try {
            pinned.launch("com.other.app")
            fail("expected LeftTargetException")
        } catch (expected: LeftTargetException) {
            assertEquals(target, expected.expected)
            assertEquals("com.other.app", expected.actual)
        }
        assertEquals(emptyList<String>(), fake.launches)
    }

    @Test
    fun `a launch of the target passes through, case-insensitive`() = runTest {
        val fake = FakeDevice(foreground = target)
        val pinned = PinnedOnscreenDevice(fake, target)
        pinned.launch("COM.HOPA.AGENT")
        assertEquals(listOf("COM.HOPA.AGENT"), fake.launches)
    }

    @Test
    fun `the leave callback fires once on a foreground mismatch`() = runTest {
        val fake = FakeDevice(foreground = "com.other.app")
        var fires = 0
        val pinned = PinnedOnscreenDevice(fake, target, onLeftTarget = { fires++ })
        try {
            pinned.tap()
            fail("expected LeftTargetException")
        } catch (expected: LeftTargetException) {
            assertEquals(target, expected.expected)
        }
        assertEquals(1, fires)
        assertEquals(0, fake.taps)
    }

    @Test
    fun `the leave callback does not fire when the foreground matches`() = runTest {
        val fake = FakeDevice(foreground = target)
        var fires = 0
        val pinned = PinnedOnscreenDevice(fake, target, onLeftTarget = { fires++ })
        pinned.tap()
        assertEquals(0, fires)
        assertEquals(1, fake.taps)
    }
}
