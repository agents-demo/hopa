package com.hopa.contracts.testing

import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize

/** A device that does nothing but count, with an observation the test controls. */
class FakeDevice(
    var observation: Observation = sample(),
    private val onTap: ((FakeDevice) -> Unit)? = null,
) : DevicePort {
    var launches = 0
    var taps = 0
    var doubleTaps = 0
    var longPresses = 0
    var launchError: Exception? = null
    var foregroundPackage: String = ""
    var foregroundAfterPressBack: String? = null
    var observationAfterPressBack: Observation? = null
    var observationAfterLaunch: Observation? = null
    val tappedRefs = mutableListOf<String?>()
    val typedTexts = mutableListOf<String?>()
    val swipes = mutableListOf<List<Int>>()

    override suspend fun observe(): Observation = observation

    override suspend fun tap(ref: String?, x: Int?, y: Int?) {
        taps += 1
        tappedRefs += ref
        onTap?.invoke(this)
    }

    override suspend fun doubleTap(ref: String?, x: Int?, y: Int?) {
        doubleTaps += 1
    }

    override suspend fun longPress(ref: String?, x: Int?, y: Int?) {
        longPresses += 1
    }

    override suspend fun type(text: String, ref: String?) {
        typedTexts += text
    }

    override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) {
        swipes += listOf(fromX, fromY, toX, toY)
    }

    override suspend fun pressBack() {
        foregroundAfterPressBack?.let { foregroundPackage = it }
        observationAfterPressBack?.let { observation = it }
    }

    override suspend fun pressHome() = Unit

    override suspend fun launch(packageName: String) {
        launches += 1
        launchError?.let { throw it }
        observationAfterLaunch?.let { observation = it }
    }

    override suspend fun stop(packageName: String) = Unit

    override suspend fun foreground(): String = foregroundPackage

    override suspend fun screenshot(): ByteArray? = null

    override suspend fun apps(): List<InstalledApp> = emptyList()

    companion object {
        fun sample(text: String = "Settings"): Observation = Observation(
            id = "obs-test",
            timestamp = 0,
            screenSize = ScreenSize(width = 1080, height = 2400),
            text = text,
            tree = ObservationNode(type = "root"),
        )
    }
}
