package com.hopa.embed.overlay

/**
 * Whether an overlay run is pinned to the app in front.
 *
 * The launcher, HOPA itself and a blank foreground mean "no app in front", so
 * the run behaves like chat. Anything else is an app the person is looking at,
 * and the run must stay inside it.
 */
object EntryTarget {
    fun isPinned(foreground: String, ownPackage: String, homePackage: String): Boolean {
        val app = foreground.trim()
        if (app.isEmpty()) return false
        if (app.equals(ownPackage.trim(), ignoreCase = true)) return false
        if (app.equals(homePackage.trim(), ignoreCase = true)) return false
        return true
    }
}
