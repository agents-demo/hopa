package com.hopa.capabilities.accessibility.tree

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.hopa.capabilities.accessibility.state.AccessibilityState
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService
import com.hopa.capabilities.display.client.MediaProjectionCapture
import com.hopa.contracts.json.ObservationHasher
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.privacy.SensitiveScreens
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

class AccessibilityDevice(
    private val context: Context,
    /** OCR captures pixels; the person opts in before the first sparse screen. */
    private val ocrEnabled: suspend () -> Boolean = { false },
) : DevicePort {
    private var refs: Map<String, AccessibilityNodeInfo> = emptyMap()

    /**
     * Benchmark-only opt-out from private-value redaction, toggled by the
     * debug evaluation driver. The product keeps redaction on.
     */
    @Volatile
    var revealPrivateValues: Boolean = false

    private fun producer() = com.hopa.observation.produce.ObservationProducer(
        redactPrivateValues = !revealPrivateValues,
    )

    private var lastShot = 0L

    /** The just-computed video-frame OCR, reused by the immediate settled read. */
    private var lastVideoOcrAt = 0L
    private var lastVideoOcrText = ""

    /** Set when the system refused the last capture; cleared per observation. */
    @Volatile
    private var captureBlocked = false

    /** The last real frame, reused inside the system's one-per-second window. */
    @Volatile
    private var lastFrame: ByteArray? = null

    override suspend fun observe(): Observation {
        // A rebind after an update can leave a short window where access is on
        // but the new instance has not connected yet. Waiting a moment is
        // honest; failing the turn there is not.
        val service = awaitService()
        val reader = NodeTreeReader(service)
        val raw = reader.read()
        refs = reader.refs
        val produced = producer().produce(raw)
        // Banking, password and one-time-code screens are never read or
        // captured, even with accessibility on. A normal package's sign-in
        // form may expose only its control roles (no labels/values) so the
        // explicit-credential policy can fill it without a screenshot or model
        // seeing the screen; sensitive packages keep no controls or refs.
        if (SensitiveScreens.isBlocked(produced.app, produced.text)) {
            val form = if (SensitiveScreens.isSensitivePackage(produced.app)) {
                null
            } else {
                // ObservationProducer drops password fields from the model's
                // tree. Build the redacted form from the raw tree so the local
                // credential policy can still see that control's role/ref.
                SensitiveLoginForm.of(raw)
            }
            if (form != null) {
                refs = reader.refs.filterKeys { it in form.refs }
                return form.observation.copy(hash = ObservationHasher.hash(form.observation))
            }
            refs = emptyMap()
            return blocked(produced)
        }
        val observed = MediaHints.enrich(context, withSparseOcr(produced))
        val wantsColor = ColorHints.wants(observed)
        val wantsMaze = MazeHints.wants(observed)
        if (!wantsColor && !wantsMaze) return observed
        // The system allows one frame a second; a cached frame from before the
        // last action would misreport a canvas/colour change, so wait for a
        // fresh one on these screens.
        val since = System.currentTimeMillis() - lastShot
        if (since in 0 until 1_000) delay(1_000 - since)
        val frame = runCatching { screenshot() }.getOrNull()
        var enriched = if (wantsColor) ColorHints.enrich(observed, frame) else observed
        if (wantsMaze) enriched = MazeHints.enrich(enriched, frame)
        return if (enriched === observed) observed else enriched.copy(hash = ObservationHasher.hash(enriched))
    }

    /** Replace a sensitive screen with a marker the model can explain. */
    private fun blocked(observation: Observation): Observation {
        val safe = observation.copy(
            focus = "",
            text = SensitiveScreens.blockedText(),
            tree = ObservationNode(type = "blocked"),
            screenshotRef = "",
            truncated = false,
            hash = "",
        )
        return safe.copy(hash = ObservationHasher.hash(safe))
    }

    /**
     * A canvas, a game or a Compose surface can expose almost no text in the
     * tree. When the tree says less than a line, read the pixels on-device and
     * append the text under the same redaction rules. The screenshot never
     * leaves the phone here, and a screen with a normal tree pays nothing.
     */
    private suspend fun withSparseOcr(observation: Observation): Observation {
        if (!runCatching { ocrEnabled() }.getOrDefault(false)) {
            return observation
        }
        val largeImage = hasLargeImage(observation)
        if (!SparseOcrPolicy.shouldRead(observation.text, largeImage)) {
            return observation
        }
        captureBlocked = false
        // The system allows one frame a second; a cached frame from before the
        // last action would hide the image or note the action just opened.
        val since = System.currentTimeMillis() - lastShot
        if (since in 0 until 1_000) delay(1_000 - since)
        // Large image viewers decode after the window appears; give the image
        // a moment to draw before reading its pixels.
        if (largeImage) delay(350)
        val shot = runCatching { screenshot() }.getOrNull()
        if (shot == null) {
            // A normal app cannot read the FLAG_SECURE bit; the system only
            // refuses the capture. Say that instead of showing a black frame.
            return if (captureBlocked) {
                observation.copy(text = SparseOcrPolicy.blocked(observation.text))
            } else {
                observation
            }
        }
        val video = hasVideoSurface(observation)
        val now = System.currentTimeMillis()
        val cachedVideo = video &&
            now - lastVideoOcrAt in 0..2_100 &&
            lastVideoOcrText.isNotEmpty()
        val recognised = if (video) {
            if (cachedVideo) {
                lastVideoOcrText
            } else {
                val frames = mutableListOf(shot)
                repeat(2) {
                    delay(1_100)
                    runCatching { screenshot() }.getOrNull()?.let { frames += it }
                }
                ScreenOcr.recognizeVideo(frames, SparseOcrPolicy.MAX_OCR_CHARS)
            }
        } else {
            ScreenOcr.recognize(shot, SparseOcrPolicy.MAX_OCR_CHARS)
        }
        if (recognised.isBlank()) {
            return observation
        }
        // A sparse screen can hide a password or a code from the tree; the
        // pixels are the second chance for the wording. If they say it, drop
        // the frame instead of merging it into the prompt.
        if (SensitiveScreens.isSensitiveText(recognised)) {
            refs = emptyMap()
            return blocked(observation)
        }
        val redacted = producer().redactText(recognised).take(SparseOcrPolicy.MAX_OCR_CHARS)
        if (video && !cachedVideo) {
            lastVideoOcrAt = System.currentTimeMillis()
            lastVideoOcrText = redacted
        }
        val merged = SparseOcrPolicy.merge(observation.text, redacted)
        val updated = observation.copy(
            text = merged,
            truncated = observation.truncated ||
                merged.length >= SparseOcrPolicy.MAX_OBSERVATION_CHARS,
        )
        // Keep the tree-only hash: OCR is nondeterministic, and a changing hash
        // would make a no-op action look "verified". The model still reads the
        // merged text; change detection does not.
        return updated
    }

    private fun hasVideoSurface(observation: Observation): Boolean {
        fun walk(node: ObservationNode): Boolean =
            node.id.orEmpty().endsWith("surface_video") || node.children.any(::walk)
        return walk(observation.tree)
    }

    /**
     * A large image node with no text of its own (the gallery viewer, a saved
     * photo, a custom-drawn canvas) hides its content from the tree even when
     * the surrounding toolbar gives the screen plenty of labels.
     */
    private fun hasLargeImage(observation: Observation): Boolean {
        val width = observation.screenSize.width
        val height = observation.screenSize.height
        if (width <= 0 || height <= 0) return false
        val screenArea = width.toLong() * height.toLong()
        val minArea = screenArea * 2 / 5
        fun hasText(node: ObservationNode): Boolean =
            node.text.isNotBlank() || node.description.isNotBlank() || node.children.any(::hasText)
        fun walk(node: ObservationNode): Boolean {
            val bounds = node.bounds
            if (bounds != null && bounds.size == 4) {
                val type = node.type.lowercase()
                val imageLike = type.contains("imageview") ||
                    type.contains("surface") ||
                    type.contains("texture") ||
                    type.contains("canvas")
                if (imageLike && node.visible && !hasText(node)) {
                    val area = (bounds[2] - bounds[0]).coerceAtLeast(0).toLong() *
                        (bounds[3] - bounds[1]).coerceAtLeast(0).toLong()
                    if (area >= minArea) return true
                }
            }
            return node.children.any(::walk)
        }
        return walk(observation.tree)
    }

    override suspend fun tap(ref: String?, x: Int?, y: Int?) {
        val service = awaitService(ACTION_WAIT_MS)
        val dispatcher = GestureDispatcher(service)
        if (ref != null) {
            val node = refs[ref] ?: throw IllegalArgumentException("stale ref $ref")
            // The tree can move under a control while a route recomputes; the
            // pinned node must report its current bounds before a coordinate
            // tap, or the tap lands on whatever moved into the old rectangle.
            runCatching { node.refresh() }
            // Some custom buttons report isClickable=false while still handling
            // ACTION_CLICK; try the action first and fall back to coordinates.
            if (runCatching {
                    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }.getOrDefault(false)
            ) {
                delay(250)
                return
            }
            // A non-clickable label often sits inside a clickable list row.
            // Clicking the nearest clickable ancestor matches what a finger
            // tap on the label would do and avoids text views that consume
            // the touch without invoking the row handler.
            var ancestor = runCatching { node.parent }.getOrNull()
            var depth = 0
            while (ancestor != null && depth < 4) {
                val current = ancestor
                if (runCatching {
                        current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }.getOrDefault(false)
                ) {
                    delay(250)
                    return
                }
                ancestor = runCatching { current.parent }.getOrNull()
                depth += 1
            }
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            dispatcher.tap(bounds.centerX(), bounds.centerY())
            delay(250)
            return
        }
        if (x == null || y == null) {
            throw IllegalArgumentException("tap needs a ref or coordinates")
        }
        dispatcher.tap(x, y)
        delay(250)
    }

    override suspend fun doubleTap(ref: String?, x: Int?, y: Int?) {
        val point = pointFor(ref, x, y)
        GestureDispatcher(awaitService(ACTION_WAIT_MS)).doubleTap(point.first, point.second)
        delay(250)
    }

    override suspend fun longPress(ref: String?, x: Int?, y: Int?) {
        if (ref != null) {
            // Some list items (DocumentsUI file cards, for example) handle a
            // long press on a clickable ancestor rather than on the text node
            // and do not advertise themselves as long-clickable. Try the
            // accessibility long-click action up the ancestor chain first; it
            // also works in views that ignore injected touch gestures.
            var node = refs[ref] ?: throw IllegalArgumentException("stale ref $ref")
            var depth = 0
            while (depth < 6) {
                runCatching { node.refresh() }
                if (node.isVisibleToUser && node.isEnabled &&
                    (node.isLongClickable || node.isClickable)
                ) {
                    val ok = runCatching {
                        node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
                    }.getOrDefault(false)
                    if (ok) {
                        delay(500)
                        return
                    }
                }
                node = runCatching { node.parent }.getOrNull() ?: break
                depth += 1
            }
        }
        val point = pointFor(ref, x, y)
        val dispatched = GestureDispatcher(awaitService(ACTION_WAIT_MS))
            .longPress(point.first, point.second)
        if (!dispatched) {
            throw IllegalStateException("the long-press gesture was refused")
        }
        // dispatchGesture returns before the hold finishes; wait for the
        // long-press to land before the after-observation reads the screen.
        delay(1_200)
    }

    override suspend fun type(text: String, ref: String?) {
        // A search box that was just tapped usually owns the input focus, and the
        // model often sends the text without a ref. Use the focused field, then
        // the first editable node, instead of failing and letting the loop repeat.
        val target = typingTarget(ref)
        // ACTION_SET_TEXT replaces the whole value. Notes often end with a
        // newline that is invisible in the rendered text; keep it when the
        // model supplies the replacement text without one.
        var value = text
        if (!target.isPassword && value.isNotEmpty() && !value.endsWith("\n")) {
            val existing = target.text?.toString().orEmpty()
            if (existing.endsWith("\n")) value += "\n"
        }
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        // Gmail's PeopleKit recipient field (and some custom editors) report
        // ACTION_SET_TEXT as done while ignoring it. The inverse also happens:
        // Maps' search field applies it while the pinned AccessibilityNodeInfo
        // still returns the old hint, and apps commit the value asynchronously.
        // So poll for the value instead of trusting one look, and retry once
        // after re-focusing (a tap can land while the field is still settling).
        if (setTextAndWait(target, value)) {
            delay(150)
            return
        }
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        delay(150)
        if (setTextAndWait(target, value)) {
            delay(150)
            return
        }
        // Fallback for fields that ignore ACTION_SET_TEXT: clear, then paste
        // from the clipboard and verify the field actually carries the text.
        val clear = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        }
        target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clear)
        delay(100)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val previous = clipboard.primaryClip
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("HOPA", value))
            val pasted = runCatching {
                target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }.getOrDefault(false)
            if (target.isPassword) {
                // Secure fields report bullets or empty, not the typed value.
                if (pasted) {
                    delay(150)
                    return
                }
            } else {
                val carried = waitForCarry(target, value)
                if (carried) {
                    delay(150)
                    return
                }
            }
        } finally {
            restoreClipboard(clipboard, previous)
        }
        throw IllegalStateException("the field refused the text")
    }

    /** ACTION_SET_TEXT, then wait for the field to actually show the value. */
    private suspend fun setTextAndWait(target: AccessibilityNodeInfo, text: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setText = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setText) return false
        // Secure password fields report their value as bullets or empty; the
        // app has accepted the text once ACTION_SET_TEXT returns true.
        if (target.isPassword) {
            delay(150)
            return true
        }
        return waitForCarry(target, text)
    }

    /** Leave no typed text on the system clipboard when there was none before. */
    private fun restoreClipboard(clipboard: ClipboardManager, previous: ClipData?) {
        runCatching {
            if (previous != null) {
                clipboard.setPrimaryClip(previous)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                clipboard.clearPrimaryClip()
            }
        }
    }

    /**
     * Poll until the field carries [text] (the IME and the app commit the value
     * asynchronously). The pinned node is refreshed first; if its text is stale,
     * the focused node is read from a fresh active root.
     */
    private suspend fun fieldCarries(target: AccessibilityNodeInfo, text: String): Boolean {
        target.refresh()
        if (carries(target, text)) return true
        val root = runCatching { awaitService(ACTION_WAIT_MS).activeRoot() }.getOrNull()
        val focused = runCatching { root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        // The focused node may be a different field (for example the name
        // field still owns focus while the phone field was the target). Only
        // trust it when its bounds and window identify the same control.
        if (focused == null || !sameField(focused, target)) return false
        return carries(focused, text)
    }

    private fun sameField(a: AccessibilityNodeInfo, b: AccessibilityNodeInfo): Boolean {
        if (a == b) return true
        if (a.windowId != b.windowId) return false
        val first = android.graphics.Rect()
        val second = android.graphics.Rect()
        a.getBoundsInScreen(first)
        b.getBoundsInScreen(second)
        return first == second
    }

    private suspend fun waitForCarry(target: AccessibilityNodeInfo, text: String): Boolean {
        repeat(CARRY_POLLS) {
            if (fieldCarries(target, text)) return true
            delay(CARRY_POLL_MS)
        }
        return false
    }

    /**
     * An empty value (clearing a field) must be empty, not merely contain "".
     * Some apps (WhatsApp's caption editor) expose the hint as the field's
     * text while empty, so a visible hint counts as cleared.
     */
    private fun carries(node: AccessibilityNodeInfo?, text: String): Boolean {
        if (node == null) return false
        val value = node.text?.toString()
        if (text.isEmpty()) {
            if (value.isNullOrEmpty()) return true
            val hint = node.hintText?.toString()
            return hint != null && value == hint
        }
        if (value == null) return false
        if (value.contains(text)) return true
        // Phone/date fields often reformat on commit, for example
        // 799-802-1530 -> (799) 802-1530. Compare the readable characters too.
        val wanted = text.filter { it.isLetterOrDigit() }
        return wanted.length >= 3 && value.filter { it.isLetterOrDigit() } == wanted
    }

    private suspend fun typingTarget(ref: String?): AccessibilityNodeInfo {
        if (ref != null) {
            // An explicit ref names a field the model saw; falling back to
            // whatever happens to be focused would type into the wrong field
            // without the model knowing.
            return refs[ref] ?: throw IllegalArgumentException("stale ref $ref")
        }
        val root = awaitService(ACTION_WAIT_MS).activeRoot() ?: throw IllegalStateException("no window to type into")
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { return it }
        firstEditable(root)?.let { return it }
        throw IllegalStateException("no text field is focused")
    }

    private fun firstEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable) {
            return node
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            firstEditable(child)?.let { return it }
        }
        return null
    }

    override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) {
        GestureDispatcher(awaitService(ACTION_WAIT_MS)).swipe(fromX, fromY, toX, toY)
        delay(350)
    }

    override suspend fun pressBack() {
        awaitService(ACTION_WAIT_MS).performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        delay(250)
    }

    override suspend fun pressHome() {
        awaitService(ACTION_WAIT_MS).performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        delay(250)
    }

    override suspend fun launch(packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: throw IllegalArgumentException("no launch intent for $packageName")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        delay(1_500)
    }

    override suspend fun stop(packageName: String) {
        throw UnsupportedOperationException("Android does not allow an app to force-stop another app")
    }

    override suspend fun foreground(): String = HopaAccessibilityService.foregroundPackage()

    /**
     * AppFunctions are executed through the hidden-screen helper. The visible
     * accessibility path cannot call them; say so instead of a generic failure.
     */
    override suspend fun appFunction(
        packageName: String,
        function: String,
        parameters: String,
    ): String = throw UnsupportedOperationException(
        "App functions need the hidden screen. Start it in Act > Setup & test, then ask again.",
    )

    override suspend fun screenshot(): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            // takeScreenshot() is API 30+. On Android 10 use MediaProjection when
            // the user has granted screen capture; otherwise the agent works from
            // the accessibility tree and no image is attached.
            return MediaProjectionCapture.capture()
        }
        val now = System.currentTimeMillis()
        if (now - lastShot < 1_000) {
            // Android allows about one frame a second. A second caller in the
            // same turn gets the frame the first one already paid for, instead
            // of an unexplained null.
            return lastFrame
        }
        val service = runCatching { awaitService(ACTION_WAIT_MS) }.getOrNull() ?: return null
        lastShot = now
        val frame = try {
            withTimeoutOrNull(4_000) {
                suspendCancellableCoroutine<ByteArray?> { continuation ->
                    service.takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        context.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                                val bitmap = Bitmap.wrapHardwareBuffer(
                                    result.hardwareBuffer,
                                    result.colorSpace,
                                )
                                val stream = ByteArrayOutputStream()
                                bitmap?.compress(Bitmap.CompressFormat.JPEG, 95, stream)
                                result.hardwareBuffer.close()
                                if (continuation.isActive) continuation.resume(stream.toByteArray())
                            }

                            override fun onFailure(errorCode: Int) {
                                // FLAG_SECURE lands here; say nothing rather than
                                // capture something the app asked to hide.
                                captureBlocked = true
                                if (continuation.isActive) continuation.resume(null)
                            }
                        },
                    )
                }
            }
        } catch (error: Exception) {
            null
        }
        // Some devices answer a secure window with a black bitmap instead of an
        // error. That frame says nothing and must not look like an empty screen.
        lastFrame = frame?.takeUnless { ScreenOcr.isBlank(it) }
        if (frame != null && lastFrame == null) {
            captureBlocked = true
        }
        return lastFrame
    }

    /**
     * A frame for the vision model, with every recognised card/OTP/phone block
     * blacked out first. Null means "do not send the image": an unredacted
     * frame is never a fallback.
     */
    override suspend fun screenshotForVision(): ByteArray? {
        val shot = screenshot() ?: return null
        return ScreenOcr.redact(shot, producer()::redactText)
    }

    override suspend fun apps(): List<InstalledApp> =
        com.hopa.capabilities.system.AndroidPackageCatalog(context).installed()

    /** The connected service, waiting up to [waitMillis] for a rebind to finish. */
    private suspend fun awaitService(waitMillis: Long = READ_WAIT_MS): HopaAccessibilityService {
        if (!AccessibilityState.isEnabled(context)) {
            throw IllegalStateException("accessibility is disabled in Android settings")
        }
        HopaAccessibilityService.instance?.let { return it }
        if (AccessibilityState.awaitConnected(waitMillis)) {
            HopaAccessibilityService.instance?.let { return it }
        }
        throw IllegalStateException("accessibility is enabled but not connected yet")
    }

    private fun pointFor(ref: String?, x: Int?, y: Int?): Pair<Int, Int> {
        if (ref != null) {
            val node = refs[ref] ?: throw IllegalArgumentException("stale ref $ref")
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            return bounds.centerX() to bounds.centerY()
        }
        if (x == null || y == null) {
            throw IllegalArgumentException("a gesture needs a ref or coordinates")
        }
        return x to y
    }

    private companion object {
        const val READ_WAIT_MS = 2_500L
        const val ACTION_WAIT_MS = 1_000L

        /** How long a typed value may take to show in the field (poll × delay). */
        const val CARRY_POLLS = 8
        const val CARRY_POLL_MS = 150L
    }
}
