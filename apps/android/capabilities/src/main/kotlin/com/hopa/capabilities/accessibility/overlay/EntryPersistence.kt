package com.hopa.capabilities.accessibility.overlay

/**
 * Where the floating button remembers its resting place and its hidden flag.
 *
 * This task ships only the contract; a SharedPreferences-backed implementation
 * lands in a later task. The controller treats it as opaque.
 */
interface EntryPersistence {
    fun position(): Pair<Int, Int>?
    fun savePosition(x: Int, y: Int)
    fun hidden(): Boolean
    fun saveHidden(hidden: Boolean)
}
