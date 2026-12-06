# Overlay result card: open the conversation — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the floating result card one button that opens the conversation the run belongs to, so a question like "want me to…?" can be answered.

**Architecture:** The result state carries the id of the conversation the overlay run already wrote to. The card closes the overlay and hands the id through `EntryActions.openChat` to `OverlayRunner`, which persists it as the selected conversation and brings HOPA's chat forward through `OverlayDeps`. No new storage, no new conversation, no Android in `core/`.

**Tech Stack:** Kotlin, Kotlin coroutines/StateFlow, Android Views (capabilities module), JUnit 5 host tests, Gradle + ktlint.

**Spec:** `docs/superpowers/specs/2026-12-06-overlay-result-open-chat-design.md`

## Global Constraints

- The payment gate is untouched. Nothing here runs, approves or retries an action; this is a navigation control.
- `capabilities/*` keeps its current layering: `EntryController` and `EntryPanelView` take a callback, never an `Intent` or `Context.startActivity`.
- The launch lives in `app/` inside `OverlayDeps.from`, the existing host-testable seam.
- New user-visible text goes in `apps/android/capabilities/src/main/res/values/strings.xml` next to the other `overlay_*` strings; the label is exactly `Open chat`.
- No new permission, no new dependency.
- `EntryState.Result` gains a field with a default so existing `Result("Done.")` assertions keep compiling and passing.
- ktlint must stay clean; no wildcard imports.

## Review Focus

- **A result with no conversation** ("Stopped.", "You left X", "HOPA is busy", a failure before the turn started) must show only the X and must not call `openChat`. Tested in `EntryControllerTest`.
- **A late jump callback must not close a newer card.** The person can start another run between the tap and the launch result; the state guard must compare the exact `Result` instance. Tested in `EntryControllerTest`.
- **A refused launch must leave the card up** so the tap is not silently lost. Tested in `EntryControllerTest` with the callback returning `false`.
- **Cold start with the process dead** must still land on the same thread, so the id is persisted to settings before the activity starts. Not host-testable; covered by the device check in Task 2.
- **The card must not float over HOPA's own chat.** `FloatingEntryWindow.setOwnAppInFront` only tears down icon and fan, so the controller itself must move to `Icon`. Tested in `EntryControllerTest`, checked on device.

---

### Task 1: Carry the conversation and open it

**Files:**
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryState.kt:21`
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryActions.kt:9-16`
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryController.kt:125-133`
- Modify: `apps/android/app/src/main/kotlin/com/hopa/app/overlay/OverlayEntryActions.kt`
- Modify: `apps/android/app/src/main/kotlin/com/hopa/app/overlay/OverlayRunner.kt` (result calls at 131, 136, 199, 200, 203; new `openChat`)
- Modify: `apps/android/app/src/main/kotlin/com/hopa/app/overlay/OverlayDeps.kt` (new lambda + real wiring)
- Test: `apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/EntryControllerTest.kt`
- Test: `apps/android/app/src/test/kotlin/com/hopa/app/overlay/OverlayRunnerTest.kt`
- Test fakes to update: `GuideSessionTest.kt:436` (`RecordingActions`), `OverlayRunnerTest.kt:421` (`RecordingActions`), `EntryControllerTest.kt:190` (`FakeActions`)

**Interfaces:**
- Consumes: nothing new; `OverlayRunner.runAsk` already has `conversation.id` in scope (`OverlayRunner.kt:56`).
- Produces:
  - `data class Result(val text: String, val conversationId: String? = null) : EntryState`
  - `EntryActions.openChat(conversationId: String, onOpened: (Boolean) -> Unit)`
  - `EntryController.onResult(text: String, conversationId: String? = null)`
  - `EntryController.onOpenChat()`
  - `OverlayRunner.openChat(conversationId: String, onOpened: (Boolean) -> Unit)`
  - `OverlayDeps.openChat: suspend (conversationId: String) -> Boolean`

- [ ] **Step 1: Write the failing controller tests**

Add these tests to `EntryControllerTest`, and give `FakeActions` the new member below. Keep the existing `calls` list style.

```kotlin
    @Test
    fun `a finished result opens the conversation it belongs to`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onResult("I turned on dark theme. Want me to schedule it?", "conv-1")

        controller.onOpenChat()

        assertEquals(listOf("openChat:conv-1"), actions.calls)
        assertEquals(EntryState.Icon, controller.state.value)
    }

    @Test
    fun `a result with no conversation only closes`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onResult(EntryController.STOPPED_TEXT)

        controller.onOpenChat()

        assertTrue(actions.calls.isEmpty())
        assertEquals(EntryState.Result(EntryController.STOPPED_TEXT), controller.state.value)
    }

    @Test
    fun `a refused chat jump leaves the card up`() {
        val controller = controller()
        controller.onServiceConnected(true)
        actions.openResult = false
        controller.onResult("Done.", "conv-1")

        controller.onOpenChat()

        assertEquals(EntryState.Result("Done.", "conv-1"), controller.state.value)
    }

    @Test
    fun `a late chat jump does not close a newer card`() {
        val controller = controller()
        controller.onServiceConnected(true)
        actions.openResult = false
        actions.deferOpen = true
        controller.onResult("Done.", "conv-1")
        controller.onOpenChat()

        controller.onResult("Stopped.")
        actions.finishOpen(true)

        assertEquals(EntryState.Result("Stopped."), controller.state.value)
    }
```

```kotlin
    private class FakeActions : EntryActions {
        val calls = mutableListOf<String>()
        var openResult = true
        var deferOpen = false
        private var pendingOpen: ((Boolean) -> Unit)? = null

        override fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) {
            calls += "openChat:$conversationId"
            if (deferOpen) pendingOpen = onOpened else onOpened(openResult)
        }

        fun finishOpen(opened: Boolean) {
            val callback = pendingOpen ?: return
            pendingOpen = null
            callback(opened)
        }
        // existing ask/guide/guideNext/guideSkip/resolveApproval/stop bodies unchanged
    }
```

- [ ] **Step 2: Run the controller tests to verify they fail**

Run: `./gradlew :capabilities:testDebugUnitTest --tests "*EntryControllerTest*" --console=plain` from `apps/android`
Expected: FAIL to compile, `onOpenChat` / `openChat` unresolved.

- [ ] **Step 3: Implement the state, the callback and the controller**

`EntryState.kt`:

```kotlin
/**
 * What the run answered. [conversationId] is the thread the run wrote its goal
 * and answer into, so the card can offer a way back into it; results with no
 * conversation (a stop, a leave, a busy gate) leave it null.
 */
data class Result(val text: String, val conversationId: String? = null) : EntryState
```

`EntryActions.kt` — add:

```kotlin
    /**
     * Bring HOPA's chat forward on [conversationId]. [onOpened] reports whether
     * the app accepted the jump; a false answer leaves the card on screen.
     */
    fun openChat(conversationId: String, onOpened: (Boolean) -> Unit)
```

`EntryController.kt` — change `onResult` and add `onOpenChat`:

```kotlin
    fun onResult(text: String, conversationId: String? = null) {
        _state.value = EntryState.Result(text, conversationId)
    }

    /**
     * The result card's "Open chat": only a result that carries a conversation
     * can open one, and the card closes only once the app has accepted the jump
     * for that same result (a newer card must survive a late answer).
     */
    fun onOpenChat() {
        val current = _state.value as? EntryState.Result ?: return
        val id = current.conversationId ?: return
        actions.openChat(id) { opened ->
            if (opened && _state.value == current) {
                _state.value = EntryState.Icon
            }
        }
    }
```

- [ ] **Step 4: Run the controller tests to verify they pass**

Run: `./gradlew :capabilities:testDebugUnitTest --tests "*EntryControllerTest*" --console=plain`
Expected: PASS. `GuideSessionTest` also compiles because `Result("Done.")` still matches the defaulted field.

- [ ] **Step 5: Implement the runner, the deps seam and the app wiring**

`OverlayRunner.kt` — add next to `ask`/`stop`:

```kotlin
    /**
     * The result card's way back into the chat. The id is persisted before the
     * activity starts, so a cold start still lands on the same thread.
     */
    fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) {
        scope.launch { onOpened(deps.openChat(conversationId)) }
    }
```

Pass the conversation only where one exists: at line 203 `controller.onResult(answer, conversation.id)`; leave the leave/stop/failure calls at 131, 136, 199, 200 as they are.

`OverlayDeps.kt` — add the parameter after `recordHistory`:

```kotlin
    val openChat: suspend (conversationId: String) -> Boolean,
```

and the real wiring in `from`:

```kotlin
                openChat = { id ->
                    // ChatViewModel.load prefers the saved id, so persist first:
                    // a cold start then opens the same thread.
                    container.settings.update { it.copy(selectedConversation = id) }
                    container.selectedConversation.value = id
                    // "Open chat" means the chat, not whatever screen HOPA was
                    // left on, so the task restarts at its start destination.
                    val intent = Intent(container.context, MainActivity::class.java)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TASK,
                        )
                    runCatching { container.context.startActivity(intent) }.isSuccess
                },
```

`OverlayEntryActions.kt` — add:

```kotlin
    override fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) =
        runner.openChat(conversationId, onOpened)
```

Update the two other `EntryActions` fakes (`GuideSessionTest.RecordingActions`, `OverlayRunnerTest.RecordingActions`) with a no-op body:

```kotlin
        override fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) = Unit
```

- [ ] **Step 6: Write the failing runner test, then make it pass**

Add to `OverlayRunnerTest`:

```kotlin
    @Test
    fun `a finished ask carries the conversation it wrote to`() = runTest {
        val fixture = Fixture(this)

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        val state = fixture.controller.state.value
        assertTrue(state is EntryState.Result, "expected a result, got $state")
        assertEquals("conv-1", (state as EntryState.Result).conversationId)
    }

    @Test
    fun `the chat jump asks the app to open that conversation`() = runTest {
        val fixture = Fixture(this)
        var opened: Boolean? = null

        fixture.runner.openChat("conv-1") { opened = it }
        advanceUntilIdle()

        assertEquals(listOf("conv-1"), fixture.openedChats)
        assertEquals(true, opened)
    }
```

In the `Fixture`, add `val openedChats = mutableListOf<String>()`, `var chatOpenResult = true`, and wire the new lambda:

```kotlin
            openChat = { id -> openedChats += id; chatOpenResult },
```

Run: `./gradlew :app:testDebugUnitTest --tests "*OverlayRunnerTest*" --console=plain`
Expected: FAIL first (unresolved `openedChats` / `conversationId`), then PASS after the wiring above.

- [ ] **Step 7: Run both suites and lint, then commit**

```bash
./gradlew :capabilities:testDebugUnitTest :app:testDebugUnitTest :agent:test :capabilities:ktlintCheck :app:ktlintCheck --console=plain
python tools/checks/check-android-structure.py
git add apps/android/capabilities/src apps/android/app/src
git commit -m "feat(overlay): carry the run's conversation into the result card"
```

Expected: BUILD SUCCESSFUL, `0 Android structure problem(s)`.

---

### Task 2: The card's button

**Files:**
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryPanelView.kt:57-59, 297-303`
- Modify: `apps/android/capabilities/src/main/res/values/strings.xml`
- Modify: `CHANGELOG.md`
- Test: device check below (the card is a View; the repo has no Robolectric test for `EntryPanelView`)

**Interfaces:**
- Consumes: `EntryState.Result.conversationId`, `EntryController.onOpenChat()`, `button(label, primary, onClick)` helper at `EntryPanelView.kt:354`.
- Produces: nothing other tasks use.

- [ ] **Step 1: Add the string**

In `strings.xml`, next to `overlay_close_label`:

```xml
    <string name="overlay_open_chat">Open chat</string>
```

- [ ] **Step 2: Draw the button**

Change the dispatch at line 59 to `is EntryState.Result -> renderResult(state)` and replace `renderResult`:

```kotlin
    /**
     * What the run answered, and one way forward: the close X as before, and,
     * when the answer belongs to a conversation, a button that opens that chat
     * so a question in the answer can be answered.
     */
    private fun renderResult(state: EntryState.Result) {
        addView(
            closeAffordance { controller.onResultDismissed() },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END },
        )
        addView(body(state.text))
        if (state.conversationId != null) {
            addView(
                button(context.getString(R.string.overlay_open_chat), primary = true) {
                    controller.onOpenChat()
                },
                matchWrap().apply { topMargin = context.dp(12) },
            )
        }
    }
```

(Use whatever width helper the neighbouring cards use for a full-width button; `matchWrap()` is the existing one at line 71.)

- [ ] **Step 3: Run the host suites and lint**

```bash
./gradlew :capabilities:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug --console=plain
./gradlew :capabilities:ktlintCheck :app:ktlintCheck --console=plain
```
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Build, install and check on the phone**

```powershell
adb devices
adb install -r apps/android/app/build/outputs/apk/debug/app-debug.apk
adb shell settings put secure enabled_accessibility_services com.hopa.android/com.hopa.capabilities.accessibility.state.HopaAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

Then, by hand on the phone (no goal that can reach a checkout, and never press Allow):

1. Open a neutral app, tap the mascot, Ask, and run a harmless goal (for example "what time is it").
2. The result card shows the answer plus `Open chat` above the X. Tap `Open chat`.
3. HOPA opens on the chat, on that run's thread: the goal and the answer are both there and the composer is ready.
4. The overlay card is gone and no card floats over HOPA's own chat; the mascot is hidden while HOPA is in front and returns after going Home.
5. Tap Stop during a run: the "Stopped." card shows only the X, no `Open chat`.
6. Leave-app result ("You left …"): only the X.

Record the outcome in `.superpowers/next-steps.md` item 11 and blank the item.

- [ ] **Step 5: Update the changelog and commit**

Add under the app's Unreleased entry:

```
- The floating result card now offers **Open chat** next to the close X: it opens
  the conversation the run belongs to, so a question in the answer ("want me to…?")
  can be answered. Results with no conversation (a stop, a leave, a busy gate)
  still show only the X.
```

```bash
git add apps/android/capabilities/src CHANGELOG.md
git commit -m "feat(overlay): offer a way into the chat from the result card"
```

- [ ] **Step 6: Open the PR**

Target `agents-demo/hopa` main, from `feat/overlay-result-open-chat`. Body: what the device showed (item 11 dead end), the two-commit shape, the `CLEAR_TASK` trade-off (HOPA restarts at the chat instead of returning to Settings), and the device checks above, including that no payment path was exercised.
