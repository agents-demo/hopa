package com.hopa.capabilities.accessibility.overlay

import android.content.Context
import android.content.SharedPreferences

/**
 * SharedPreferences-backed [EntryPersistence]: the button's resting place and
 * its hidden flag survive a process death.
 *
 * The file is `hopa_floating_entry`, with integer keys `x` and `y` and a boolean
 * key `hidden`. A missing `x`/`y` pair is reported as `null` so the window can
 * choose a default resting place instead of a stale coordinate.
 */
class SharedPrefsEntryPersistence(
    context: Context,
) : EntryPersistence {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun position(): Pair<Int, Int>? {
        if (!prefs.contains(KEY_X) || !prefs.contains(KEY_Y)) return null
        return prefs.getInt(KEY_X, 0) to prefs.getInt(KEY_Y, 0)
    }

    override fun savePosition(x: Int, y: Int) {
        prefs.edit().putInt(KEY_X, x).putInt(KEY_Y, y).apply()
    }

    override fun hidden(): Boolean = prefs.getBoolean(KEY_HIDDEN, false)

    override fun saveHidden(hidden: Boolean) {
        prefs.edit().putBoolean(KEY_HIDDEN, hidden).apply()
    }

    private companion object {
        const val PREFS_FILE = "hopa_floating_entry"
        const val KEY_X = "x"
        const val KEY_Y = "y"
        const val KEY_HIDDEN = "hidden"
    }
}
