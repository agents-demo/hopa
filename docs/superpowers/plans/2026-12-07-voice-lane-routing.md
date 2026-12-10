# Voice Lane Routing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let the floating card's voice input pick its own lane, guide or act, from the spoken words, and add a long press on the mascot that opens voice directly.

**Architecture:** On-device phrase rules in `core/decision` classify guide phrasing first, then act phrasing; only unmatched text reaches an advisor, which is one capped model call that never runs on the on-device provider. The overlay capability owns the routing seam (`LaneAdvisor`, `VoiceLaneChooser`) and the panel glue; the app module implements the advisor over the existing model port and passes it down through `OverlayDeps`.

**Tech Stack:** Kotlin, Android views (no Compose) in the overlay, kotlinx.serialization for the phrase book, JUnit 5 host tests, Gradle.

**Spec:** `docs/superpowers/specs/2026-12-07-voice-lane-routing-design.md`

## Global Constraints

- Payment approval is never weakened and automated tests never approve: deny only. No task touches `ActionExecutor`, the gate or the approval card.
- `core/` stays UI-free and host-testable; a capability imports `core/` only, never a sibling capability.
- The mic language is mapped, not followed: any Chinese system locale gets `zh-CN`, every other phone gets `en-US`. No setting is added.
- Hebrew is out of scope: no Hebrew markers, and the Hebrew device keeps English recognition.
- Typed text never routes: the fan's Ask and Guide keep their lanes; only voice routes.
- The guide lane is checked before the act lane, always.
- Unmatched text is `ACT` whenever the advisor is unavailable, errors or times out.
- Run commands from `apps/android`; CI runs `:decision:test`, `:capabilities:testDebugUnitTest`, `:app:testDebugUnitTest` and ktlint.

## Review Focus

- A guide marker inside a longer act sentence ("open settings and show me how to turn on Wi-Fi") must be a guide, because guide markers win. Task 1 pins it.
- A third-language transcript (Hebrew on this phone, recognized as English) must not match anything and must fall to ACT. Task 1 and Task 6 pin it.
- A marker that is only a substring must not match ("opens", "reopen", "showcase"): Latin markers need word boundaries. Task 1 pins it.
- An extremely long transcript must not overflow the running card: it is truncated at 80 characters. Task 3 pins it.
- A second voice transcript, or a late advisor answer, must never start a second run. Task 3, Task 4 and Task 6 pin it.

---

### Task 1: Lane rules and the phrase book

**Files:**
- Create: `core/decision/src/main/kotlin/com/hopa/decision/classifier/VoiceLane.kt`
- Create: `core/decision/src/main/kotlin/com/hopa/decision/classifier/LanePhrases.kt`
- Create: `core/decision/src/main/kotlin/com/hopa/decision/classifier/VoiceLaneRules.kt`
- Create: `core/decision/src/main/resources/com/hopa/decision/classifier/lanes.json`
- Test: `core/decision/src/test/kotlin/com/hopa/decision/classifier/VoiceLaneRulesTest.kt`

**Interfaces:**
- Consumes: `CommandText.normalize(text)` from `com.hopa.decision.classifier`.
- Produces: `enum class VoiceLane { ACT, GUIDE }`; `LanePhrases.default` / `LanePhrases.english()`; `VoiceLaneRules(lanes: LanePhrases = LanePhrases.default).classify(text: String): VoiceLane?`, where `null` means "ask the advisor".

- [ ] **Step 1: Write the failing test**

```kotlin
package com.hopa.decision.classifier

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class VoiceLaneRulesTest {
    private val rules = VoiceLaneRules(LanePhrases.default)

    @Test
    fun `a guide phrase is a guide`() {
        assertEquals(VoiceLane.GUIDE, rules.classify("Show me how to turn on Wi-Fi"))
        assertEquals(VoiceLane.GUIDE, rules.classify("How do I change the wallpaper?"))
        assertEquals(VoiceLane.GUIDE, rules.classify("教我怎么做"))
    }

    @Test
    fun `an act phrase is an act`() {
        assertEquals(VoiceLane.ACT, rules.classify("Open Chrome"))
        assertEquals(VoiceLane.ACT, rules.classify("send it to my mom"))
        assertEquals(VoiceLane.ACT, rules.classify("打开设置"))
    }

    @Test
    fun `guide markers win inside a longer act sentence`() {
        assertEquals(
            VoiceLane.GUIDE,
            rules.classify("open settings and show me how to turn on Wi-Fi"),
        )
    }

    @Test
    fun `politeness is stripped before matching`() {
        assertEquals(
            VoiceLane.GUIDE,
            rules.classify("can you please show me how to share a photo"),
        )
    }

    @Test
    fun `latin markers need word boundaries`() {
        assertNull(rules.classify("reopen the browser"))
        assertNull(rules.classify("showcase mode"))
    }

    @Test
    fun `a third language matches nothing`() {
        assertNull(rules.classify("תראה לי איך מכבים את הווייפיי"))
        assertNull(rules.classify("mach es groesser"))
    }

    @Test
    fun `blank text matches nothing`() {
        assertNull(rules.classify(""))
        assertNull(rules.classify("   "))
    }

    @Test
    fun `the English fallback still classifies`() {
        val fallback = VoiceLaneRules(LanePhrases.english())
        assertEquals(VoiceLane.GUIDE, fallback.classify("teach me"))
        assertEquals(VoiceLane.ACT, fallback.classify("open"))
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `.\gradlew.bat :decision:test --tests "com.hopa.decision.classifier.VoiceLaneRulesTest" --no-daemon`
Expected: FAIL, unresolved reference `VoiceLane`, `LanePhrases`, `VoiceLaneRules`.

- [ ] **Step 3: Add the phrase book**

`core/decision/src/main/resources/com/hopa/decision/classifier/lanes.json`:

```json
{
  "version": 1,
  "guide": [
    "show me how",
    "how do i",
    "how to",
    "teach me",
    "walk me through",
    "guide me",
    "explain",
    "where do i",
    "help me understand",
    "教我",
    "怎么",
    "如何",
    "怎样",
    "带我"
  ],
  "act": [
    "open",
    "launch",
    "send",
    "find",
    "call",
    "buy",
    "play",
    "book",
    "install",
    "activate",
    "turn on",
    "search",
    "download",
    "order",
    "打开",
    "帮我",
    "发",
    "找",
    "买",
    "播放",
    "安装",
    "搜索"
  ]
}
```

- [ ] **Step 4: Implement the enum, the loader and the rules**

`VoiceLane.kt`:

```kotlin
package com.hopa.decision.classifier

/** Which engine a spoken request belongs to. */
enum class VoiceLane { ACT, GUIDE }
```

`LanePhrases.kt` mirrors `CommandPhrases`: `@Serializable data class` with `version`, `guide`, `act`; `companion` with the resource path `/com/hopa/decision/classifier/lanes.json`, `val default: LanePhrases by lazy { load() }`, `fun load()` returning `english()` on a missing or unparsable resource, and `fun english()` carrying the same English markers as the JSON.

`VoiceLaneRules.kt`:

```kotlin
class VoiceLaneRules(private val lanes: LanePhrases = LanePhrases.default) {
    fun classify(text: String): VoiceLane?
}
```

Implementation notes: normalize with `CommandText.normalize(text)`; return `null` when normalized text is blank; check `lanes.guide` first, then `lanes.act`, returning `null` when neither matches. A marker made only of Latin letters, digits or spaces matches on word boundaries using `Regex("(?<![a-z0-9])" + Regex.escape(marker) + "(?![a-z0-9])")`; any marker containing a CJK character matches with `contains`. Build the boundary regexes once in the constructor, not per call.

- [ ] **Step 5: Run the test to verify it passes**

Run: `.\gradlew.bat :decision:test --tests "com.hopa.decision.classifier.VoiceLaneRulesTest" --no-daemon`
Expected: PASS, 8 tests.

- [ ] **Step 6: Run the module's whole suite and lint**

Run: `.\gradlew.bat :decision:test :decision:ktlintCheck --no-daemon`
Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add core/decision/src/main/kotlin/com/hopa/decision/classifier/VoiceLane.kt core/decision/src/main/kotlin/com/hopa/decision/classifier/LanePhrases.kt core/decision/src/main/kotlin/com/hopa/decision/classifier/VoiceLaneRules.kt core/decision/src/main/resources/com/hopa/decision/classifier/lanes.json core/decision/src/test/kotlin/com/hopa/decision/classifier/VoiceLaneRulesTest.kt
git commit -m "feat(decision): read guide versus act from a spoken phrase"
```

---

### Task 2: Long press on the mascot opens voice

**Files:**
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryGestures.kt`
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryController.kt`
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/FloatingEntryWindow.kt:354-369`
- Test: `apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/EntryGesturesTest.kt`
- Test: `apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/EntryControllerTest.kt`

**Interfaces:**
- Consumes: `EntryController` and `EntryState` as they exist today.
- Produces: `EntryGestures.isLongPress(dragging: Boolean, pressDurationMs: Long, longPressTimeoutMs: Long): Boolean`; `EntryController.onVoiceChosenFromIcon()`.

- [ ] **Step 1: Write the failing gesture tests**

Add to `EntryGesturesTest`:

```kotlin
@Test
fun `a stationary hold past the timeout is a long press`() {
    assertTrue(EntryGestures.isLongPress(dragging = false, pressDurationMs = 501, longPressTimeoutMs = 500))
}

@Test
fun `the timeout boundary is a long press`() {
    assertTrue(EntryGestures.isLongPress(dragging = false, pressDurationMs = 500, longPressTimeoutMs = 500))
}

@Test
fun `a hold just under the timeout is not a long press`() {
    assertFalse(EntryGestures.isLongPress(dragging = false, pressDurationMs = 499, longPressTimeoutMs = 500))
}

@Test
fun `a drag is never a long press`() {
    assertFalse(EntryGestures.isLongPress(dragging = true, pressDurationMs = 5_000, longPressTimeoutMs = 500))
}
```

Add to `EntryControllerTest`:

```kotlin
@Test
fun `a long press on the icon opens voice input`() {
    val controller = controller()
    controller.onServiceConnected(true)
    controller.onVoiceChosenFromIcon()
    assertEquals(EntryState.Input(InputMode.ASK, voice = true), controller.state.value)
}

@Test
fun `a long press while the fan is open does nothing`() {
    val controller = controller()
    controller.onServiceConnected(true)
    controller.onIconTapped()
    controller.onVoiceChosenFromIcon()
    assertEquals(EntryState.Menu, controller.state.value)
}
```

The file's existing `controller()` helper builds the controller; `onServiceConnected(true)` puts it on the icon.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest --tests "com.hopa.capabilities.accessibility.overlay.EntryGesturesTest" --tests "com.hopa.capabilities.accessibility.overlay.EntryControllerTest" --no-daemon`
Expected: FAIL, unresolved `isLongPress` and `onVoiceChosenFromIcon`.

- [ ] **Step 3: Implement both**

`EntryGestures`:

```kotlin
/** True only when the press was stationary and held at least the platform timeout. */
fun isLongPress(dragging: Boolean, pressDurationMs: Long, longPressTimeoutMs: Long): Boolean =
    !dragging && pressDurationMs >= longPressTimeoutMs
```

`EntryController`:

```kotlin
/** The mascot's long press: straight into voice, from the icon only. */
fun onVoiceChosenFromIcon() {
    if (_state.value == EntryState.Icon) {
        _state.value = EntryState.Input(InputMode.ASK, voice = true)
    }
}
```

`FloatingEntryWindow.onIconTouch`, `ACTION_UP`: replace the if/else chain so a tap toggles, a long press opens voice, and a drag saves the position, in that order:

```kotlin
val duration = event.eventTime - event.downTime
when {
    EntryGestures.isTap(dragging, duration, longPressTimeout.toLong()) -> controller.onIconTapped()
    EntryGestures.isLongPress(dragging, duration, longPressTimeout.toLong()) ->
        controller.onVoiceChosenFromIcon()
    dragging -> persistence.savePosition(iconParams.x, iconParams.y)
}
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest --tests "com.hopa.capabilities.accessibility.overlay.EntryGesturesTest" --tests "com.hopa.capabilities.accessibility.overlay.EntryControllerTest" --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryGestures.kt apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryController.kt apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/FloatingEntryWindow.kt apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/EntryGesturesTest.kt apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/EntryControllerTest.kt
git commit -m "feat(overlay): a long press on the mascot opens voice"
```

---

### Task 3: A transcript starts its lane

**Files:**
- Modify: `apps/android/capabilities/build.gradle.kts` (add `implementation(project(":decision"))` beside the other `implementation(project(...))` lines)
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryController.kt`
- Test: `apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/EntryControllerTest.kt`

**Interfaces:**
- Consumes: `VoiceLane` from Task 1; `EntryActions.ask(goal: String)` and `EntryActions.guide(goal: String)` as they exist.
- Produces: `EntryController.onVoiceText(text: String, lane: VoiceLane)`; the running line the card shows, `"Running: <goal>"` for ACT and `"Guiding: <goal>"` for GUIDE, with the goal truncated to 80 characters.

- [ ] **Step 1: Write the failing tests**

Add to `EntryControllerTest` (import `com.hopa.decision.classifier.VoiceLane` at the top of the file):

```kotlin
@Test
fun `a voice act starts one ask and shows the words`() {
    val controller = controller()
    controller.onServiceConnected(true)
    controller.onVoiceChosenFromIcon()
    controller.onVoiceText("open Chrome", VoiceLane.ACT)
    assertEquals(listOf("ask:open Chrome"), actions.calls)
    assertEquals(EntryState.Running("Running: open Chrome"), controller.state.value)
}

@Test
fun `a voice guide starts one guide and shows the words`() {
    val controller = controller()
    controller.onServiceConnected(true)
    controller.onVoiceChosenFromIcon()
    controller.onVoiceText("show me how to turn on Wi-Fi", VoiceLane.GUIDE)
    assertEquals(listOf("guide:show me how to turn on Wi-Fi"), actions.calls)
    assertEquals(
        EntryState.Running("Guiding: show me how to turn on Wi-Fi"),
        controller.state.value,
    )
}

@Test
fun `a second transcript while running is ignored`() {
    val controller = controller()
    controller.onServiceConnected(true)
    controller.onVoiceChosenFromIcon()
    controller.onVoiceText("open Chrome", VoiceLane.ACT)
    controller.onVoiceText("open Settings", VoiceLane.ACT)
    assertEquals(listOf("ask:open Chrome"), actions.calls)
}

@Test
fun `a blank transcript returns to the icon`() {
    val controller = controller()
    controller.onServiceConnected(true)
    controller.onVoiceChosenFromIcon()
    controller.onVoiceText("   ", VoiceLane.ACT)
    assertEquals(EntryState.Icon, controller.state.value)
    assertTrue(actions.calls.isEmpty())
}

@Test
fun `the running line keeps a long transcript to 80 characters`() {
    val controller = controller()
    controller.onServiceConnected(true)
    controller.onVoiceChosenFromIcon()
    val long = "a".repeat(200)
    controller.onVoiceText(long, VoiceLane.ACT)
    assertEquals(EntryState.Running("Running: " + "a".repeat(80)), controller.state.value)
}

@Test
fun `a transcript outside the voice card is ignored`() {
    val controller = controller()
    controller.onServiceConnected(true)
    controller.onVoiceText("open Chrome", VoiceLane.ACT)
    assertEquals(EntryState.Icon, controller.state.value)
    assertTrue(actions.calls.isEmpty())
}
```

The existing `FakeActions` records every call as `"ask:<goal>"` / `"guide:<goal>"` in `calls`; the tests above read that list.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest --tests "com.hopa.capabilities.accessibility.overlay.EntryControllerTest" --no-daemon`
Expected: FAIL, unresolved `onVoiceText` and `VoiceLane`.

- [ ] **Step 3: Implement routing**

In `EntryController`:

```kotlin
fun onVoiceText(text: String, lane: VoiceLane) {
    if (_state.value !is EntryState.Input) return
    if (text.isBlank()) {
        _state.value = EntryState.Icon
        return
    }
    when (lane) {
        VoiceLane.ACT -> {
            val line = askLine(text)
            enterRunning(line)
            actions.ask(text)
        }
        VoiceLane.GUIDE -> {
            val line = guideLine(text)
            enterRunning(line)
            actions.guide(text)
        }
    }
}
```

In the companion: `const val ASK_PREFIX = "Running: "`, `const val GUIDE_PREFIX = "Guiding: "`, `const val MAX_GOAL_CHARS = 80`, and

```kotlin
fun askLine(goal: String): String = ASK_PREFIX + goal.take(MAX_GOAL_CHARS)
fun guideLine(goal: String): String = GUIDE_PREFIX + goal.take(MAX_GOAL_CHARS)
```

Leave `onSubmitAsk` and `onSubmitGuide` exactly as they are: typed asks keep "Thinking…" and typed guides keep "Reading the screen…".

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest --tests "com.hopa.capabilities.accessibility.overlay.EntryControllerTest" --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add apps/android/capabilities/build.gradle.kts apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryController.kt apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/EntryControllerTest.kt
git commit -m "feat(overlay): start a run from the spoken words"
```

---

### Task 4: A listen ticket

**Files:**
- Create: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/ListenTicket.kt`
- Test: `apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/ListenTicketTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces: `class ListenTicket { fun begin(): Int; fun cancel(); fun isCurrent(ticket: Int): Boolean }`.

- [ ] **Step 1: Write the failing test**

```kotlin
package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ListenTicketTest {

    @Test
    fun `the newest listen is current`() {
        val tickets = ListenTicket()
        val first = tickets.begin()
        assertTrue(tickets.isCurrent(first))
    }

    @Test
    fun `a new listen makes the old one stale`() {
        val tickets = ListenTicket()
        val first = tickets.begin()
        val second = tickets.begin()
        assertFalse(tickets.isCurrent(first))
        assertTrue(tickets.isCurrent(second))
    }

    @Test
    fun `a dismissal makes every listen stale`() {
        val tickets = ListenTicket()
        val first = tickets.begin()
        tickets.cancel()
        assertFalse(tickets.isCurrent(first))
    }

    @Test
    fun `a ticket from before any listen is never current`() {
        val tickets = ListenTicket()
        assertFalse(tickets.isCurrent(0))
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest --tests "com.hopa.capabilities.accessibility.overlay.ListenTicketTest" --no-daemon`
Expected: FAIL, unresolved `ListenTicket`.

- [ ] **Step 3: Implement it**

```kotlin
package com.hopa.capabilities.accessibility.overlay

/**
 * Tells a late lane answer whether the card that asked for it still exists.
 * Pure so the rule is host-tested: the panel itself has no host tests.
 */
class ListenTicket {
    private var current = 0

    fun begin(): Int = ++current

    fun cancel() {
        current++
    }

    fun isCurrent(ticket: Int): Boolean = ticket == current
}
```

- [ ] **Step 4: Run the test to verify it passes**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest --tests "com.hopa.capabilities.accessibility.overlay.ListenTicketTest" --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/ListenTicket.kt apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/ListenTicketTest.kt
git commit -m "feat(overlay): drop a lane answer that belongs to a closed card"
```

---

### Task 5: The recognizer language

**Files:**
- Create: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/SpeechLanguages.kt`
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/SpeechInput.kt:61-122`
- Test: `apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/SpeechLanguagesTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces: `SpeechLanguages.recognizerLanguage(language: String?): String`; `SpeechInput.start(language: String, onText: (String) -> Unit, onError: (String) -> Unit): Boolean`.

- [ ] **Step 1: Write the failing test**

```kotlin
package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SpeechLanguagesTest {

    @Test
    fun `a Chinese phone listens in Chinese`() {
        assertEquals("zh-CN", SpeechLanguages.recognizerLanguage("zh"))
        assertEquals("zh-CN", SpeechLanguages.recognizerLanguage("ZH"))
        assertEquals("zh-CN", SpeechLanguages.recognizerLanguage("zh-Hant"))
    }

    @Test
    fun `every other phone listens in English`() {
        assertEquals("en-US", SpeechLanguages.recognizerLanguage("en"))
        assertEquals("en-US", SpeechLanguages.recognizerLanguage("he"))
        assertEquals("en-US", SpeechLanguages.recognizerLanguage("de"))
        assertEquals("en-US", SpeechLanguages.recognizerLanguage(null))
        assertEquals("en-US", SpeechLanguages.recognizerLanguage(""))
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest --tests "com.hopa.capabilities.accessibility.overlay.SpeechLanguagesTest" --no-daemon`
Expected: FAIL, unresolved `SpeechLanguages`.

- [ ] **Step 3: Implement the mapping and pass it to the intent**

```kotlin
package com.hopa.capabilities.accessibility.overlay

/**
 * The mic never follows the phone blindly: Chinese phones listen in Chinese,
 * every other phone listens in English. Simplified markers live in the lane
 * phrase book, so every Chinese variant is mapped to zh-CN rather than its own
 * script.
 */
object SpeechLanguages {
    fun recognizerLanguage(language: String?): String =
        if (language?.lowercase()?.startsWith("zh") == true) "zh-CN" else "en-US"
}
```

In `SpeechInput.start`, add a `language: String` first parameter and store it; in `beginListening`, add

```kotlin
putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
```

beside the existing `EXTRA_LANGUAGE_MODEL`. The on-device language-miss retry keeps its current behaviour.

Update the one caller in `EntryPanelView.startVoiceListen` so the module still builds:

```kotlin
val started = speech.start(
    language = SpeechLanguages.recognizerLanguage(Locale.getDefault().language),
    onText = { text -> listening = false; onSpeechText(text) },
    onError = { message -> listening = false; clearCaptionAction(); showCaption(message) },
)
```

Add `import java.util.Locale` to that file.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest --tests "com.hopa.capabilities.accessibility.overlay.SpeechLanguagesTest" --tests "com.hopa.capabilities.accessibility.overlay.SpeechInputTest" --no-daemon`
Expected: PASS; the module still compiles with the new signature.

- [ ] **Step 5: Commit**

```bash
git add apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/SpeechLanguages.kt apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/SpeechInput.kt apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryPanelView.kt apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/SpeechLanguagesTest.kt
git commit -m "feat(overlay): listen in Chinese on a Chinese phone, English elsewhere"
```

(If `SpeechInputTest` constructs a fake caller of `start`, update it in this step; the signature change is the only breakage.)

---

### Task 6: Rules first, advisor second

**Files:**
- Create: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/LaneAdvisor.kt`
- Create: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/VoiceLaneChooser.kt`
- Test: `apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/VoiceLaneChooserTest.kt`

**Interfaces:**
- Consumes: `VoiceLaneRules.classify(text): VoiceLane?` from Task 1.
- Produces: `fun interface LaneAdvisor { suspend fun choose(text: String): VoiceLane? }`; `class VoiceLaneChooser(rules: VoiceLaneRules, advisor: LaneAdvisor? = null) { suspend fun choose(text: String): VoiceLane }`, which never returns null: rules first, advisor second, `ACT` when the advisor is absent, errors or answers null.

- [ ] **Step 1: Write the failing test**

```kotlin
package com.hopa.capabilities.accessibility.overlay

import com.hopa.decision.classifier.LanePhrases
import com.hopa.decision.classifier.VoiceLane
import com.hopa.decision.classifier.VoiceLaneRules
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class VoiceLaneChooserTest {
    private val rules = VoiceLaneRules(LanePhrases.english())

    @Test
    fun `a matching phrase never asks the advisor`() = runTest {
        var asked = 0
        val chooser = VoiceLaneChooser(rules) { asked++; VoiceLane.GUIDE }
        assertEquals(VoiceLane.ACT, chooser.choose("open Chrome"))
        assertEquals(0, asked)
    }

    @Test
    fun `an unmatched phrase asks the advisor`() = runTest {
        val chooser = VoiceLaneChooser(rules) { VoiceLane.GUIDE }
        assertEquals(VoiceLane.GUIDE, chooser.choose("make it bigger"))
    }

    @Test
    fun `no advisor falls to act`() = runTest {
        val chooser = VoiceLaneChooser(rules, advisor = null)
        assertEquals(VoiceLane.ACT, chooser.choose("make it bigger"))
    }

    @Test
    fun `an advisor that answers nothing falls to act`() = runTest {
        val chooser = VoiceLaneChooser(rules) { null }
        assertEquals(VoiceLane.ACT, chooser.choose("make it bigger"))
    }

    @Test
    fun `an advisor that throws falls to act`() = runTest {
        val chooser = VoiceLaneChooser(rules) { error("no network") }
        assertEquals(VoiceLane.ACT, chooser.choose("make it bigger"))
    }

    @Test
    fun `a third language falls to act`() = runTest {
        val chooser = VoiceLaneChooser(rules) { null }
        assertEquals(VoiceLane.ACT, chooser.choose("תראה לי איך"))
    }
}
```

`LaneAdvisor` is a `fun interface`, so the lambda syntax above works; a lambda that suspends is allowed inside `runTest`.

- [ ] **Step 2: Run the test to verify it fails**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest --tests "com.hopa.capabilities.accessibility.overlay.VoiceLaneChooserTest" --no-daemon`
Expected: FAIL, unresolved `VoiceLaneChooser` and `LaneAdvisor`.

- [ ] **Step 3: Implement both types**

```kotlin
package com.hopa.capabilities.accessibility.overlay

import com.hopa.decision.classifier.VoiceLane

/**
 * The one question the overlay asks a model: guide or act? Null means "no
 * answer", never "guess"; the caller owns the fallback.
 */
fun interface LaneAdvisor {
    suspend fun choose(text: String): VoiceLane?
}
```

```kotlin
package com.hopa.capabilities.accessibility.overlay

import com.hopa.decision.classifier.VoiceLane
import com.hopa.decision.classifier.VoiceLaneRules

/**
 * The lane decision the card makes: the phrase book answers what it can, the
 * advisor covers the rest, and anything unresolved is an act.
 */
class VoiceLaneChooser(
    private val rules: VoiceLaneRules,
    private val advisor: LaneAdvisor? = null,
) {
    suspend fun choose(text: String): VoiceLane {
        rules.classify(text)?.let { return it }
        return advisor?.let { runCatching { it.choose(text) }.getOrNull() } ?: VoiceLane.ACT
    }
}
```

Note: `runCatching` also catches `CancellationException`. Replace it with an explicit try/catch that rethrows `kotlinx.coroutines.CancellationException` and returns null for anything else.

- [ ] **Step 4: Run the test to verify it passes**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest --tests "com.hopa.capabilities.accessibility.overlay.VoiceLaneChooserTest" --no-daemon`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/LaneAdvisor.kt apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/VoiceLaneChooser.kt apps/android/capabilities/src/test/kotlin/com/hopa/capabilities/accessibility/overlay/VoiceLaneChooserTest.kt
git commit -m "feat(overlay): let the phrase book answer first and the model second"
```

---

### Task 7: The panel speaks, routes and starts

**Files:**
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryPanelView.kt`
- Modify: `apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/FloatingEntryWindow.kt:34-38,195-197`
- Modify: `apps/android/capabilities/src/main/res/values/strings.xml`
- Test: none new; this is the Android glue. The rules it uses are host-tested in Tasks 1, 4 and 6.

**Interfaces:**
- Consumes: `VoiceLaneChooser` (Task 6), `ListenTicket` (Task 4), `SpeechLanguages` + `SpeechInput.start(language, ...)` (Task 5), `EntryController.onVoiceText` (Task 3).
- Produces: `EntryPanelView(context, controller, laneAdvisor: LaneAdvisor?)`; `FloatingEntryWindow(service, controller, persistence, laneAdvisor: LaneAdvisor?)`.

- [ ] **Step 1: Add the caption string**

In `apps/android/capabilities/src/main/res/values/strings.xml` add:

```xml
<string name="overlay_mic_thinking">Thinking…</string>
```

- [ ] **Step 2: Rework the panel's voice path**

In `EntryPanelView`:

- Constructor gains `private val laneAdvisor: LaneAdvisor? = null`.
- Add `private val rules = VoiceLaneRules()`, `private val chooser = VoiceLaneChooser(rules, laneAdvisor)`, `private val tickets = ListenTicket()`, `private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)`, and `private var resolving: Job? = null`.
- `render(state)`: when the state is not `EntryState.Input`, call `resolving?.cancel()`, `tickets.cancel()`, and `speech.stop()` if listening (the existing block already stops speech).
- In `renderInput`, after the field is built, set the input path for the state: `input?.isEnabled = !state.voice` and disable the send button in voice mode. The field is editable again only when a listen fails.
- `startVoiceListen()` calls `speech.start(language = SpeechLanguages.recognizerLanguage(Locale.getDefault().language), onText = ..., onError = ...)` and begins a ticket before starting: `val ticket = tickets.begin()`, captured by both callbacks.
- `onSpeechText(text)` is replaced by `resolveLane(text, ticket)`:

```kotlin
private fun resolveLane(text: String, ticket: Int) {
    if (!tickets.isCurrent(ticket)) return
    val known = rules.classify(text)
    if (known != null) {
        controller.onVoiceText(text, known)
        return
    }
    showCaption(context.getString(R.string.overlay_mic_thinking))
    resolving = scope.launch {
        val lane = chooser.choose(text)
        if (tickets.isCurrent(ticket)) controller.onVoiceText(text, lane)
    }
}
```

- `onError` keeps its caption and re-enables the field, so typing works after a miss: `input?.isEnabled = true`.
- A blank transcript is left to the controller, which returns to the icon.

- [ ] **Step 3: Thread the advisor through the window**

`FloatingEntryWindow` constructor gains `private val laneAdvisor: LaneAdvisor? = null`, and `showPanel` passes it:

```kotlin
val view = panelView ?: EntryPanelView(service, controller, laneAdvisor).also { panelView = it }
```

- [ ] **Step 4: Compile and run the capability suite**

Run: `.\gradlew.bat :capabilities:testDebugUnitTest :capabilities:ktlintCheck --no-daemon`
Expected: PASS, including the existing overlay tests. The installer still builds without an advisor, because the parameter defaults to null.

- [ ] **Step 5: Commit**

```bash
git add apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/EntryPanelView.kt apps/android/capabilities/src/main/kotlin/com/hopa/capabilities/accessibility/overlay/FloatingEntryWindow.kt apps/android/capabilities/src/main/res/values/strings.xml
git commit -m "feat(overlay): the voice card starts the lane its words chose"
```

---

### Task 8: The advisor in the app

**Files:**
- Create: `apps/android/app/src/main/kotlin/com/hopa/app/overlay/OverlayLaneAdvisor.kt`
- Modify: `apps/android/app/src/main/kotlin/com/hopa/app/overlay/OverlayDeps.kt:27-75,75-...` (constructor field and `from(container)`)
- Modify: `apps/android/app/src/main/kotlin/com/hopa/app/overlay/FloatingEntryInstaller.kt:75-90`
- Test: `apps/android/app/src/test/kotlin/com/hopa/app/overlay/OverlayLaneAdvisorTest.kt`

**Interfaces:**
- Consumes: `LaneAdvisor` (Task 6); `ModelPort.complete(request: ModelRequest): ModelReply`; `ProviderChoiceRules.choose(provider, endpoint, apiKey): ProviderChoice`; `SettingsRepository.settings` and `modelKey()`.
- Produces: `OverlayLaneAdvisor(model, settings, modelKey, rules, budgetMs, abandonScope)`; `OverlayDeps.laneAdvisor: LaneAdvisor`.

- [ ] **Step 1: Write the failing test**

```kotlin
package com.hopa.app.overlay

import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.decision.classifier.VoiceLane
import com.hopa.stores.AppSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OverlayLaneAdvisorTest {

    private fun advisor(
        reply: String = "ACT",
        provider: String = "deepseek",
        key: String = "sk-test",
        budgetMs: Long = 1_200,
        model: ModelPort? = null,
    ) = OverlayLaneAdvisor(
        model = model ?: object : ModelPort {
            override suspend fun complete(request: ModelRequest) = ModelReply(reply)
        },
        settings = { AppSettings(provider = provider, endpoint = "https://api.deepseek.com/v1") },
        modelKey = { key },
        budgetMs = budgetMs,
    )

    @Test
    fun `a one-word reply becomes a lane`() = runBlocking {
        assertEquals(VoiceLane.GUIDE, advisor(reply = " GUIDE\n").choose("hmm"))
        assertEquals(VoiceLane.ACT, advisor(reply = "act").choose("hmm"))
    }

    @Test
    fun `an unparsable reply is no answer`() = runBlocking {
        assertNull(advisor(reply = "I am not sure").choose("hmm"))
    }

    @Test
    fun `the on-device provider never calls the model`() = runBlocking {
        var calls = 0
        val counting = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply {
                calls++
                return ModelReply("GUIDE")
            }
        }
        assertNull(advisor(provider = "on-device", model = counting).choose("hmm"))
        assertEquals(0, calls)
    }

    @Test
    fun `no key never calls the model`() = runBlocking {
        var calls = 0
        val counting = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply {
                calls++
                return ModelReply("GUIDE")
            }
        }
        assertNull(advisor(key = "", model = counting).choose("hmm"))
        assertEquals(0, calls)
    }

    @Test
    fun `a slow model returns at the budget`() = runBlocking {
        val slow = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply {
                Thread.sleep(5_000)
                return ModelReply("GUIDE")
            }
        }
        val started = System.currentTimeMillis()
        assertNull(advisor(budgetMs = 50, model = slow).choose("hmm"))
        assertTrue(System.currentTimeMillis() - started < 1_000)
    }

    @Test
    fun `the prompt asks for one token`() = runBlocking {
        var seen: ModelRequest? = null
        val capture = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply {
                seen = request
                return ModelReply("GUIDE")
            }
        }
        advisor(reply = "GUIDE", model = capture).choose("teach me")
        val messages = seen!!.messages
        assertTrue(messages.size >= 2)
        assertTrue(messages.last().content.contains("teach me"))
        assertEquals(8, seen!!.maxTokens)
    }
}
```

Replace `Thread.sleep` with `delay(5_000)` if the blocking call proves unreliable inside `runBlocking`; the assertion is on elapsed time, not the mechanism. Remove the unused `ModelMessage` import if the capture test does not use it.

- [ ] **Step 2: Run the test to verify it fails**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.hopa.app.overlay.OverlayLaneAdvisorTest" --no-daemon`
Expected: FAIL, unresolved `OverlayLaneAdvisor`.

- [ ] **Step 3: Implement the advisor**

```kotlin
package com.hopa.app.overlay

import com.hopa.capabilities.accessibility.overlay.LaneAdvisor
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelRequest
import com.hopa.decision.classifier.VoiceLane
import com.hopa.inference.choice.ProviderChoice
import com.hopa.inference.choice.ProviderChoiceRules
import com.hopa.stores.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

class OverlayLaneAdvisor(
    private val model: ModelPort,
    private val settings: suspend () -> AppSettings,
    private val modelKey: suspend () -> String,
    private val rules: ProviderChoiceRules = ProviderChoiceRules(),
    private val budgetMs: Long = 1_200,
    private val abandonScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : LaneAdvisor {

    override suspend fun choose(text: String): VoiceLane? {
        val current = settings()
        val key = modelKey()
        when (rules.choose(current.provider, current.endpoint, key)) {
            ProviderChoice.ON_DEVICE -> return null
            ProviderChoice.CLOUD -> if (key.isBlank()) return null
            else -> Unit
        }
        val request = ModelRequest(
            messages = listOf(
                ModelMessage(role = "system", content = INSTRUCTION),
                ModelMessage(role = "user", content = text),
            ),
            maxTokens = 8,
        )
        val reply = withTimeoutOrNull(budgetMs) {
            abandonScope.async { model.complete(request) }.await()
        } ?: return null
        return parse(reply.text)
    }

    private fun parse(text: String): VoiceLane? = when (text.trim().uppercase()) {
        "GUIDE" -> VoiceLane.GUIDE
        "ACT" -> VoiceLane.ACT
        else -> null
    }

    private companion object {
        const val INSTRUCTION =
            "Classify the user's spoken request. Answer with exactly one word: " +
                "GUIDE if they ask to be shown or taught how to do something, " +
                "ACT if they ask for something to be done. No punctuation."
    }
}
```

The detached `abandonScope` is deliberate: the shared client blocks, so a structured `withTimeout` would wait for it. Build that scope with `Dispatchers.IO`.

- [ ] **Step 4: Wire it through the overlay**

`OverlayDeps`: add `val laneAdvisor: LaneAdvisor` to the constructor, and in `from(container)`:

```kotlin
laneAdvisor = OverlayLaneAdvisor(
    model = SettingsModelPort(
        settings = container.settings,
        factory = container.modelFactory,
        readTimeoutSeconds = 2,
    ),
    settings = { container.settings.settings.first() },
    modelKey = { container.settings.modelKey() },
),
```

Add the imports the file now needs (`SettingsModelPort` lives in `com.hopa.app.di`).

`FloatingEntryInstaller`:

```kotlin
val overlay = deps()
val runner = OverlayRunner(scope, overlay)
...
val window = FloatingEntryWindow(service, controller, persistence, overlay.laneAdvisor)
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "com.hopa.app.overlay.OverlayLaneAdvisorTest" :capabilities:testDebugUnitTest --no-daemon`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add apps/android/app/src/main/kotlin/com/hopa/app/overlay/OverlayLaneAdvisor.kt apps/android/app/src/main/kotlin/com/hopa/app/overlay/OverlayDeps.kt apps/android/app/src/main/kotlin/com/hopa/app/overlay/FloatingEntryInstaller.kt apps/android/app/src/test/kotlin/com/hopa/app/overlay/OverlayLaneAdvisorTest.kt
git commit -m "feat(overlay): ask a capped model call only when the words are unclear"
```

---

### Task 9: Device checks, changelog and the pull request

**Files:**
- Modify: `CHANGELOG.md` (the `## Unreleased - app` section)

**Interfaces:**
- Consumes: the built app from Tasks 1–8.
- Produces: a device-verified build and the changelog entry.

- [ ] **Step 1: Build and install**

From `apps/android`:

```bat
.\gradlew.bat :app:assembleDebug --no-daemon
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Re-enable accessibility after the install (the service must be bound):

```bash
adb shell settings put secure enabled_accessibility_services com.hopa.android/com.hopa.capabilities.accessibility.state.HopaAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

- [ ] **Step 2: Run the nine device checks from the spec**

Deny only; never tick the payment checkbox and never press Allow.

1. Long press the mascot, say "show me how to turn on Wi-Fi": a guide starts, its running line reads "Guiding: …".
2. Long press, say "open Chrome": an act run starts, the card shows "Running: open Chrome".
3. Long press, say something vague ("make it bigger"): act.
4. Speak both requests through the fan's **Voice** item: same lanes.
5. Trigger a payment step and deny it: the gate blocks and stops.
6. Long press and drag: the icon moves, no voice card.
7. Stop the mic mid-listen, then tap the field: typing works.
8. Say a vague phrase, dismiss the card while "Thinking…" is up, reopen voice and speak: the first transcript starts nothing.
9. Chinese is deferred unless a Chinese-locale phone is available; record that in the changelog as unverified.

If check 7 fails, fix the panel's window flags in this task before going further.

- [ ] **Step 3: Add the changelog entry**

Under `## Unreleased - app`, first item:

```markdown
- Voice picks its own lane. A long press on the mascot opens the voice card, and
  the words decide: "show me how" starts a guide, everything else runs an act,
  so speaking costs one gesture instead of three taps. The clear phrases are
  matched on device in English and Chinese; anything vague gets one model call
  capped at 1.2 s, and an unmatched phrase is an act. The card shows the words
  it ran with, so a misheard phrase is visible and **Stop** is beside it.
  Phones listen in Chinese only when the system locale is Chinese, and in
  English everywhere else.
```

- [ ] **Step 4: Run the full local gate**

From `apps/android`:

```bat
.\gradlew.bat :decision:test :capabilities:testDebugUnitTest :app:testDebugUnitTest :decision:ktlintCheck :capabilities:ktlintCheck :app:ktlintCheck --no-daemon
```

Expected: PASS.

- [ ] **Step 5: Commit and open the PR**

```bash
git add CHANGELOG.md
git commit -m "docs(changelog): voice picks its own lane"
git push -u origin HEAD
gh pr create --repo agents-demo/hopa --base main --title "Voice picks its own lane, and a long press opens it" --body "A long press on the mascot opens the voice card; the words choose guide or act. On-device phrase rules first, one 1.2 s capped model call for leftovers, skipped on the on-device provider. The card shows the words it ran with. No change to approvals or the payment gate. Design: docs/superpowers/specs/2026-12-07-voice-lane-routing-design.md"
```

- [ ] **Step 6: Wait for CI**, then report the PR number and the device results.

---

## Self-Review Notes

- Spec coverage: phrase rules and the book (Task 1), long press and gesture (Task 2), routing and running line (Task 3), late answers (Task 4), mic language (Task 5), advisor fallback (Tasks 6 and 8), panel and card copy (Tasks 7), device checks and changelog (Task 9). The spec's "field is read-only while listening" is Task 7; "no temperature" is satisfied by not adding one.
- Type consistency: `VoiceLane` is imported from `com.hopa.decision.classifier` everywhere; `LaneAdvisor.choose` is `suspend` and returns `VoiceLane?`; `VoiceLaneChooser.choose` returns non-null `VoiceLane`; `ListenTicket.begin()` returns `Int` and `isCurrent` takes that `Int`.
- Untested glue is confined to `EntryPanelView` and `FloatingEntryWindow`, which the repo does not host-test; every decision those files make is owned by a pure class with tests.
- The 1.2 s budget and the detached scope are the one place the plan deliberately leaves a thread running past the answer; the app wires a 2 s read timeout so the abandoned call dies quickly.
