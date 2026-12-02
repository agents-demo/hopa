package com.hopa.app.overlay

import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.wire.Observation

/** Thrown when an action names or faces an app that is not the pinned target. */
class LeftTargetException(val expected: String, val actual: String) :
    Exception("pinned to $expected, but got $actual")

/**
 * A [DevicePort] that only lets a run touch one app. Every mutating call first
 * checks that the pinned target is in the foreground; a blank foreground is a
 * mismatch too, so a lost tree or a secure window never gets a blind tap.
 * [launch]/[stop]/[appFunction] act on a named app, so they pass through only
 * when that name is the target. Read-only calls pass straight through.
 */
class PinnedOnscreenDevice(
    private val inner: DevicePort,
    private val targetPackage: String,
    private val onLeftTarget: () -> Unit = {},
) : DevicePort {
    override suspend fun observe(): Observation = inner.observe()

    override suspend fun tap(ref: String?, x: Int?, y: Int?) {
        guard()
        inner.tap(ref, x, y)
    }

    override suspend fun doubleTap(ref: String?, x: Int?, y: Int?) {
        guard()
        inner.doubleTap(ref, x, y)
    }

    override suspend fun longPress(ref: String?, x: Int?, y: Int?) {
        guard()
        inner.longPress(ref, x, y)
    }

    override suspend fun type(text: String, ref: String?) {
        guard()
        inner.type(text, ref)
    }

    override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) {
        guard()
        inner.swipe(fromX, fromY, toX, toY, velocity)
    }

    override suspend fun pressBack() {
        guard()
        inner.pressBack()
    }

    override suspend fun pressHome() {
        guard()
        inner.pressHome()
    }

    override suspend fun launch(packageName: String) {
        guardPackage(packageName)
        inner.launch(packageName)
    }

    override suspend fun stop(packageName: String) {
        guardPackage(packageName)
        inner.stop(packageName)
    }

    override suspend fun foreground(): String = inner.foreground()

    override suspend fun screenshot(): ByteArray? = inner.screenshot()

    override suspend fun screenshotForVision(): ByteArray? = inner.screenshotForVision()

    override suspend fun appFunction(packageName: String, function: String, parameters: String): String {
        guardPackage(packageName)
        return inner.appFunction(packageName, function, parameters)
    }

    override suspend fun apps(): List<InstalledApp> = inner.apps()

    private suspend fun guard() {
        val actual = inner.foreground()
        if (!targetPackage.equals(actual, ignoreCase = true)) {
            onLeftTarget()
            throw LeftTargetException(targetPackage, actual)
        }
    }

    private fun guardPackage(packageName: String) {
        if (!targetPackage.equals(packageName, ignoreCase = true)) {
            onLeftTarget()
            throw LeftTargetException(targetPackage, packageName)
        }
    }
}
