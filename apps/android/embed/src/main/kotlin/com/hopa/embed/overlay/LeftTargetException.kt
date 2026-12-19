package com.hopa.embed.overlay

/**
 * Thrown when an action names or faces an app that is not the pinned target.
 * The runner turns it into the "you left the app" result instead of letting a
 * tap land in the wrong window.
 */
class LeftTargetException(val expected: String, val actual: String) :
    Exception("pinned to $expected, but got $actual")
