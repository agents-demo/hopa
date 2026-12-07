package com.hopa.capabilities.accessibility.state

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.hopa.capabilities.accessibility.overlay.FloatingEntryBridge

class HopaAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
        android.util.Log.i("HopaA11yState", "onServiceConnected")
        AccessibilityState.connected()
        FloatingEntryBridge.serviceConnected(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // The floating icon belongs over other apps; over HOPA's own screen it
        // only covers content the app already shows. Window changes are the
        // moment that answer changes, and they can arrive without a source, so
        // this runs before the source check below.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            FloatingEntryBridge.ownAppChanged(ownAppInFront())
        }
        // The loop reads the tree on demand, but a virtual display can be missing
        // from AccessibilityService.windows while its events still arrive; keep
        // the newest source so that case can be read.
        val source = event?.source ?: return
        val packageName = event.packageName?.toString().orEmpty()
        if (packageName.isEmpty()) {
            return
        }
        source.refresh()
        val children = source.childCount
        val now = System.currentTimeMillis()
        // A window-state event often carries a root with no children; a content
        // event for the same package carries the real subtree, so keep the better.
        val existing = sources[packageName]
        val fresh = existing != null && now - existing.at < SOURCE_TTL_MS
        if (!fresh || children > existing!!.children) {
            sources[packageName] = EventSource(AccessibilityNodeInfo.obtain(source), now, children)
            // Only when the cache changes: a content event fires on every keystroke.
            android.util.Log.d(
                "HopaA11y",
                "$packageName children=$children packages=${sources.size}",
            )
        }
        prune(now)
    }

    override fun onInterrupt() {
        // Nothing to interrupt: actions are short and atomic.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        // A rebind can connect the new instance before the old one unbinds; only
        // the instance that is still current may clear the handle.
        if (instance === this) {
            instance = null
            AccessibilityState.disconnected(this)
            FloatingEntryBridge.serviceDisconnected()
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            AccessibilityState.disconnected(this)
            FloatingEntryBridge.serviceDisconnected()
        }
        super.onDestroy()
    }

    /**
     * The page a person is looking at, not HOPA's own card or scrim. Focus can
     * land on the focusable panel, and an accessibility overlay reports an
     * almost empty tree; the application window behind it is the honest root.
     */
    fun activeRoot(): AccessibilityNodeInfo? {
        val focused = rootInActiveWindow
        if (focused != null && windowType(focused) != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
            return focused
        }
        val fromApp = runCatching {
            windows.firstOrNull {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive
            }?.root ?: windows.firstOrNull {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION
            }?.root
        }.getOrNull()
        return fromApp ?: focused
    }

    /** The window type behind [root], or APPLICATION when the list cannot tell. */
    private fun windowType(root: AccessibilityNodeInfo): Int = runCatching {
        windows.firstOrNull { it.id == root.windowId }?.type
    }.getOrNull() ?: AccessibilityWindowInfo.TYPE_APPLICATION

    /**
     * The application behind HOPA's overlay, not the overlay itself. Focus sits
     * on the focusable card while a run starts; the window list still knows
     * which app is behind it.
     */
    fun foregroundApp(): String {
        val own = packageName
        return ForegroundPick.choose(windowFacts(own)).ifEmpty {
            activeRoot()?.packageName?.toString().orEmpty()
        }
    }

    /**
     * True when HOPA's own activity is the app in front, so the floating icon
     * would only duplicate the app's own entry and cover its content.
     */
    fun ownAppInFront(): Boolean = ForegroundPick.ownAppActive(windowFacts(packageName))

    private fun windowFacts(own: String): List<ForegroundPick.Window> =
        windows.mapNotNull { window ->
            val pkg = runCatching { window.root?.packageName?.toString() }.getOrNull()
            if (pkg.isNullOrBlank()) {
                null
            } else {
                ForegroundPick.Window(
                    packageName = pkg,
                    application = window.type == AccessibilityWindowInfo.TYPE_APPLICATION,
                    active = window.isActive,
                    own = pkg == own,
                )
            }
        }

    companion object {
        @Volatile
        var instance: HopaAccessibilityService? = null
            private set

        /** The visible app, or empty when HOPA is all that is in front. */
        fun foregroundPackage(): String = instance?.foregroundApp().orEmpty()

        /**
         * The newest useful source per package. A virtual display is missing from
         * AccessibilityService.windows on some builds, but its events arrive; two
         * parallel runs need their own entry, so this is a small map, not one slot.
         */
        private class EventSource(
            val node: AccessibilityNodeInfo,
            val at: Long,
            val children: Int,
        )

        private val sources = java.util.concurrent.ConcurrentHashMap<String, EventSource>()

        /** Drop the cached screen for [packageName]; the next read waits for a new one. */
        fun forget(packageName: String) {
            if (packageName.isNotEmpty()) {
                sources.remove(packageName)
            }
        }

        /** The last source for [packageName], if it is fresh enough to trust. */
        fun sourceFor(packageName: String): AccessibilityNodeInfo? {
            val entry = sources[packageName] ?: return null
            return if (System.currentTimeMillis() - entry.at < SOURCE_TTL_MS) {
                entry.node
            } else {
                null
            }
        }

        private fun prune(now: Long) {
            sources.entries.removeIf { now - it.value.at > SOURCE_TTL_MS }
            if (sources.size > MAX_SOURCES) {
                val oldest = sources.entries.minByOrNull { it.value.at } ?: return
                sources.remove(oldest.key)
            }
        }

        private const val SOURCE_TTL_MS = 15_000L
        private const val MAX_SOURCES = 8
    }
}
