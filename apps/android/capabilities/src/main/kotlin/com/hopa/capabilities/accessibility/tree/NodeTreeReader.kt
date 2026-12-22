package com.hopa.capabilities.accessibility.tree

import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.contracts.json.ObservationHasher
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize

class NodeTreeReader(
    private val service: HopaAccessibilityService,
    private val maxNodes: Int = 400,
    private val maxText: Int = 6_000,
    /** Read the window on this display instead of the one the person sees. */
    private val displayId: Int = -1,
    /** A root resolved by the caller, when the window's own ids are unreliable. */
    private val rootOverride: AccessibilityNodeInfo? = null,
) {
    val refs: MutableMap<String, AccessibilityNodeInfo> = mutableMapOf()
    private var counter = 0
    private var visited = 0
    private var truncated = false
    private var focusedRef = ""
    private var screenWidth = 0
    private var screenHeight = 0
    private val texts = mutableListOf<String>()

    fun read(): Observation {
        refs.clear()
        counter = 0
        visited = 0
        truncated = false
        focusedRef = ""
        texts.clear()
        val display = runCatching {
            val manager = service.getSystemService(DisplayManager::class.java)
            val target = if (displayId >= 0) displayId else Display.DEFAULT_DISPLAY
            manager?.getDisplay(target)
        }.getOrNull()
        val metrics = android.util.DisplayMetrics().also {
            if (display != null) display.getRealMetrics(it) else it.setTo(service.resources.displayMetrics)
        }
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        val roots = when {
            rootOverride != null -> listOf(rootOverride)
            displayId >= 0 -> runCatching {
                service.windows.filter { it.displayId == displayId }
            }.getOrDefault(emptyList()).let { windows ->
                // A display can hold HOPA's own scrim and card as well; the app
                // window is the page a person is looking at, so prefer it.
                val application = windows
                    .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                    .mapNotNull { window -> window.root }
                application.ifEmpty { windows.mapNotNull { window -> window.root } }
            }
            else -> applicationRoots()
        }
        // A screen can span several application windows: Gmail's PeopleKit
        // recipient suggestions live in a popup window of their own, and an
        // app dialog is a second window too. The uiautomator dump merges them,
        // so the accessibility tree must as well or the anchor sees an empty
        // editor and repeats the same type step. Higher layers come first, so
        // a popup's control wins over the window underneath.
        val tree = ObservationNode(
            type = "root",
            children = roots.mapNotNull { convert(it) },
        )
        val root = roots.firstOrNull()
        android.util.Log.i(
            "HopaTree",
            "display=$displayId root=${root?.packageName} window=${root?.windowId} " +
                "nodes=$counter texts=${texts.size}",
        )
        val observation = Observation(
            id = "obs-${System.currentTimeMillis()}",
            timestamp = System.currentTimeMillis(),
            windowId = root?.windowId?.toString() ?: "active",
            displayId = if (displayId >= 0) displayId else display?.displayId ?: Display.DEFAULT_DISPLAY,
            rotation = display?.rotation ?: 0,
            density = metrics.density,
            screenSize = ScreenSize(metrics.widthPixels, metrics.heightPixels),
            focus = focusedRef,
            text = texts.joinToString("\n").take(maxText),
            tree = tree,
            app = root?.packageName?.toString() ?: "",
            truncated = truncated,
        )
        return observation.copy(hash = ObservationHasher.hash(observation))
    }

    /**
     * Every visible application window except HOPA's own overlay and the
     * input method: the main app, its popups/dialogs, and the launcher when
     * the app is behind it. Ordered by layer, top first.
     */
    private fun applicationRoots(): List<AccessibilityNodeInfo> {
        val own = service.packageName
        val roots = service.windows
            .asSequence()
            .filter { it.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .sortedByDescending { it.layer }
            .mapNotNull { window ->
                val root = window.root ?: return@mapNotNull null
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg == own || pkg == "com.android.systemui" || pkg.isEmpty()) {
                    null
                } else {
                    root
                }
            }
            .toMutableList()
        // Some Android builds temporarily return a null root for a popup or
        // action-mode window in service.windows even though the focused root
        // is accessible. Add it when its window is not already in the list.
        val active = runCatching { service.activeRoot() }.getOrNull()
        if (active != null) {
            val pkg = active.packageName?.toString().orEmpty()
            if (pkg != own && pkg != "com.android.systemui" && pkg.isNotEmpty()) {
                val activeWindow = runCatching { active.windowId }.getOrDefault(-1)
                val known = roots.any { root ->
                    runCatching { root.windowId }.getOrDefault(-2) == activeWindow
                }
                if (!known) roots.add(0, active)
            }
        }
        // A selection action mode can arrive as its own short-lived window
        // whose root is temporarily missing from windows; the event cache
        // still carries the latest source for the foreground package.
        val foreground = runCatching { HopaAccessibilityService.foregroundPackage() }.getOrDefault("")
        val cached = if (foreground.isNotEmpty()) {
            runCatching { HopaAccessibilityService.sourceFor(foreground) }.getOrNull()
        } else {
            null
        }
        if (cached != null) {
            val pkg = cached.packageName?.toString().orEmpty()
            if (pkg != own && pkg != "com.android.systemui" && pkg.isNotEmpty()) {
                val cachedWindow = runCatching { cached.windowId }.getOrDefault(-1)
                val known = roots.any { root ->
                    runCatching { root.windowId }.getOrDefault(-2) == cachedWindow
                }
                if (!known) roots.add(0, cached)
            }
        }
        return roots.ifEmpty { listOfNotNull(active ?: cached) }
    }

    private fun convert(info: AccessibilityNodeInfo): ObservationNode? {
        if (counter >= maxNodes) {
            truncated = true
            return null
        }
        if (++visited > MAX_VISITED) {
            truncated = true
            return null
        }
        val bounds = android.graphics.Rect()
        info.getBoundsInScreen(bounds)
        val zeroBounds = bounds.left == 0 && bounds.top == 0 &&
            bounds.right == 0 && bounds.bottom == 0
        val filtering = screenWidth > 0 && screenHeight > 0
        val intersectsScreen = bounds.right > 0 && bounds.bottom > 0 &&
            bounds.left < screenWidth && bounds.top < screenHeight &&
            bounds.right > bounds.left && bounds.bottom > bounds.top
        // WebView pages can expose the whole feed, including cards thousands
        // of pixels below the fold, ahead of the dialog that is actually on
        // screen. Dropping off-screen subtrees keeps the node budget for the
        // visible controls instead of filling it with invisible list rows.
        if (filtering && !zeroBounds && !intersectsScreen) {
            return null
        }
        if (zeroBounds && info.childCount == 0) {
            if (!(info.isVisibleToUser && (info.isClickable || info.isFocused))) {
                return null
            }
        }
        val ref = "e${++counter}"
        refs[ref] = info
        if (counter <= 20) {
            android.util.Log.i(
                "HopaTreeDump",
                "$ref type=${info.className} text='${info.text}' desc='${info.contentDescription}' " +
                    "id='${info.viewIdResourceName}' click=${info.isClickable} bounds=$bounds",
            )
        }
        val text = info.text?.toString().orEmpty()
        // Empty form fields expose their label as a hint, not as text or a
        // content description. Carry it so the model knows which field it is
        // about to fill.
        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { info.hintText?.toString().orEmpty() }.getOrDefault("")
        } else {
            ""
        }
        val description = info.contentDescription?.toString().orEmpty()
            .ifEmpty { hint.takeIf { it != text }.orEmpty() }
        val children = mutableListOf<ObservationNode>()
        for (index in 0 until info.childCount) {
            if (counter >= maxNodes) {
                truncated = true
                break
            }
            val child = info.getChild(index) ?: continue
            convert(child)?.let { children += it }
        }
        if (zeroBounds && children.isEmpty()) {
            refs.remove(ref)
            counter -= 1
            return null
        }
        if (text.isNotEmpty()) {
            texts += text
        }
        if (description.isNotEmpty() && description != text) {
            texts += description
        }
        if (info.isFocused && ref.isNotEmpty()) {
            focusedRef = ref
        }
        return ObservationNode(
            ref = ref,
            type = info.className?.toString()?.substringAfterLast('.') ?: "node",
            text = text,
            description = description,
            id = info.viewIdResourceName.orEmpty(),
            bounds = listOf(bounds.left, bounds.top, bounds.right, bounds.bottom),
            clickable = info.isClickable,
            enabled = info.isEnabled,
            checked = info.isChecked,
            scrollable = info.isScrollable,
            visible = info.isVisibleToUser,
            focused = info.isFocused,
            children = children,
        )
    }

    private companion object {
        /** Safety cap for traversing hidden/offscreen nodes WebView keeps in its DOM. */
        const val MAX_VISITED = 8_000
    }
}
