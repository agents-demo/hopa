# Voice that picks its own lane

## Intent

Voice is meant to be the fast way into the floating card, but today it is the
slow way: tap the mascot, tap **Voice** in the fan, speak, then tap send. A
request to be shown how to do something is worse: the person has to close the
card, reopen the fan and pick **Guide**, then say the same thing again.

Typing is currently cheaper than speaking, so people type. The goal is
adoption: speaking should be fewer steps than typing, and HOPA should
understand from the words whether the person wants the task done or wants to
be taught how to do it.

## Goals

- One gesture into voice: a long press on the mascot opens the voice card and
  starts listening. No fan, no send tap.
- The words choose the lane. Guide phrasing ("show me how to…", 教我) starts a
  guide. Everything else runs an act/chat turn.
- Recognition starts the turn: the person speaks, the run begins. No send tap.
- Works in English and Chinese, which are the target users' languages.
- The guide lane is checked first, so "show me how to delete my account" can
  never become a real act.

## Non-goals

- Hebrew. No Hebrew markers ship and the recognizer language mapping sits
  beside them, so adding Hebrew later is data plus one mapping entry, not a
  redesign.
- Routing typed text. Typing keeps the lane the person picked in the fan
  (Ask or Guide), because a typo is editable and a spoken word is not.
- Voice input in HOPA's own chat screen. The classifier is reusable, but chat
  keeps its current behaviour until asked otherwise.
- Any change to approvals, the payment gate, guard screens or the turn loop.

## Anti-goals

- A guide request that turns into taps on a real app. Guide markers beat act
  markers, and an unmatched phrase falls to act only because act is what the
  person meant in the overwhelming majority of commands.
- A model call on the common path. The clear phrases must resolve on device,
  instantly and offline.
- A silent misroute. The running card shows the recognized words, so a wrong
  lane is visible and **Stop** is next to it.

## Constraints

- `core/` stays UI-free and host-testable; the overlay capability stays
  independent of sibling capabilities.
- Speech recognition is single-shot and returns free text with punctuation,
  mixed script and occasional extra words. The card passes an explicit
  recognizer language: `zh-CN` when the phone's system locale is any Chinese
  one, `en-US` on every other phone. Hebrew is therefore not recognized on a
  Hebrew phone until this mapping changes.
- The accessible path must remain: the fan's **Voice** item stays, because a
  long press is hard for some hands.
- The payment gate is untouched; an auto-started act reaches it exactly like a
  typed ask.

## Approaches

| Approach | How | Trade-off |
| --- | --- | --- |
| A. Phrase rules only | A second vocabulary in the existing on-device classifier: guide markers versus act markers | Instant, offline, testable. Misses clever phrasing and any language not in the book. |
| B. Model decides | One small model call after recognition answers guide or act | Any phrasing, Hebrew for free later. Costs 0.5–2 s on every command, needs the network, adds a failure point where the person waits. |
| C. Rules first, model on leftovers | Clear phrases resolve instantly; only unmatched text gets one model call; failure falls to act | Best accuracy, one slow path only for vague words. Two paths to build and test. |

**Chosen: C.** "Show me how" is exactly what rules catch with certainty, so
the model only covers leftovers. A alone would feel dumb on clever phrasing;
B alone spends a second of the person's patience on cases we can answer free.

## Design

### 1. The lane decision (`core/decision`)

- `enum class VoiceLane { ACT, GUIDE }`.
- `VoiceLaneRules`, pure Kotlin, mirroring `IntentClassifier`: normalized text
  in, `VoiceLane?` out; `null` means "ask the advisor", never "guess".
- Phrase book in a new resource
  `core/decision/src/main/resources/com/hopa/decision/classifier/lanes.json`,
  versioned like `commands.json`, grouped by language:
  - guide: `show me how`, `how do i`, `how to`, `teach me`, `walk me through`,
    `guide me`, `explain`, `where do i`; `教我`, `怎么`, `如何`, `怎样`, `带我`
  - act: `open`, `send`, `find`, `call`, `buy`, `play`, `book`, `install`,
    `activate`, `turn on`, `search`; `打开`, `帮我`, `发`, `找`, `买`, `播放`
- Matching: normalize with the existing `CommandText` fold, then match guide
  markers first. Latin markers match on word boundaries; CJK markers match as
  substrings, which is how Chinese phrases compose.
- Every entry is data, so the list can be reviewed and grown without touching
  logic.

### 2. The advisor fallback (one model call)

- `VoiceLane` and `VoiceLaneRules` live in `core/decision`, which capabilities
  may depend on (`core/` only, never a sibling capability). The small
  `LaneAdvisor { suspend fun choose(text: String): VoiceLane? }` interface sits
  in the overlay capability beside `EntryActions`, and the app module implements
  it with the same model client the turns already use. That keeps the UI-free
  rule and the capability rule intact without a contracts type depending on
  decision.
- Prompt: one line of instruction, the transcript, answer `GUIDE` or `ACT` as
  one token. The provider's default temperature is fine; the model port has no
  temperature field and this change does not add one.
- Budget 1200 ms, and the caller returns at 1200 ms whether or not the request
  has finished. The shared client is blocking OkHttp, so the advisor races the
  call in its own coroutine and abandons it; a plain `withTimeout` would leave
  "Thinking…" on screen for up to the client's 60 s read timeout. Timeout,
  transport error, empty or unparsable answer all return `null`, and the caller
  treats `null` as `ACT`.
- Never called when the configured provider is the on-device model, or when no
  key is configured: loading a local model only to abandon it at 1.2 s costs
  memory and battery and buys no accuracy. Those cases go straight to `ACT`.
- Called only when `VoiceLaneRules` returns `null` and the advisor is available.

### 3. The controller (`EntryController`)

- `onVoiceChosenFromIcon()`: from `EntryState.Icon` only, moves to
  `Input(ASK, voice = true)`, so the long press and the fan item share one
  path. A long press while the fan is open is ignored.
- `onVoiceText(text, lane)`: the single entry point for a finished transcript.
  Blank text returns to the icon. `GUIDE` enters the guide running text and
  calls `actions.guide`; `ACT` enters the ask running text and calls
  `actions.ask`. It uses the same guards as `onSubmitAsk`/`onSubmitGuide`, so
  one transcript can never start two runs.
- The controller stays pure and synchronous; the advisor lookup happens in the
  panel before this call, so the controller has no coroutine and no model.

### 4. The panel (`EntryPanelView`)

- In voice mode, the recognizer result is no longer appended to the field. The
  panel resolves the lane (rules first, advisor second) and calls
  `controller.onVoiceText(text, lane)`.
- While the card is listening or the advisor is thinking, the field is
  read-only: one input path at a time, so a draft cannot be silently replaced
  by a transcript and a second transcript cannot race the first. Once the card
  starts running, typing is gone with it; if recognition fails, the field
  becomes editable again with its caption explaining why.
- Every listen carries a token. The rule for whether an answer is still
  current is a pure class beside `EntryGestures` (`ListenTicket`), host-tested,
  because the panel itself has no host tests. A lane answer that arrives after
  the card was dismissed or reopened is dropped instead of starting a run on the
  new card, and dismissing the card cancels the advisor.
- The recognizer gets its language explicitly: `zh-CN` for any Chinese system
  locale, `en-US` otherwise.
- Typed input and the send button behave exactly as today.

### 5. The gesture (`FloatingEntryWindow` / `EntryGestures`)

- `EntryGestures.isLongPress(dragging, pressDurationMs, longPressTimeoutMs)`:
  stationary and at or past the platform hold timeout. Drag cancels it, just
  as it cancels a tap. Release-based: the card opens when the finger lifts, so
  no timer runs inside the touch handler.
- The window maps a long press to `controller.onVoiceChosenFromIcon()`;
  a quick tap still toggles the fan; a drag still saves the position.

### 6. What the person sees

- Long press → voice card opens, mic listening. They speak.
- While the words are being sorted (unmatched phrase only) the caption reads
  "Thinking…", so the short pause has a reason.
- Guide phrasing → the guide card opens with step 1. Its running line reads
  "Guiding: <the words>", so a guide misroute is just as visible as an act one.
- Anything else → the running card shows the recognized words
  ("Running: open Chrome in a new tab"), then progress as usual.
- A misread is visible on that first line, and **Stop** is in the same place
  as always.

## Tests

Host tests (no device):

- `VoiceLaneRulesTest`: English guide, English act, Chinese guide, Chinese act,
  unmatched, punctuation and casing, mixed script, "show me how to open…" is
  GUIDE, "open settings" is ACT, "打开" is ACT.
- `LaneAdvisorTest` with a fake: called only on unmatched text; error, timeout
  and garbage all end as ACT; never called for the on-device provider or when
  no key is configured.
- `ListenTicketTest`: a ticket is current only for the listen that owns it; a
  new listen, a dismissal and a reopened card all make an older answer stale.
- `EntryControllerTest`: voice ACT calls `ask` once and enters running; voice
  GUIDE calls `guide` once; blank transcript returns to the icon; a second
  transcript while running is ignored; long press from `Menu` is ignored; a
  stale transcript that reaches the controller starts nothing.
- `EntryGesturesTest`: hold past the timeout without drag is a long press;
  drag cancels; a quick tap is not a long press; the boundary at exactly the
  timeout is a long press.
- Existing `GuideSessionTest` still proves a guide never mutates the device.

Device checks (one person, one phone; checks 1–4 are English, which any phone
now recognizes):

1. Long press the mascot, say "show me how to turn on Wi-Fi": guide starts.
2. Long press, say "open Chrome": act run, card shows the words, Chrome opens.
3. Long press, say something vague ("make it bigger"): act, as the fallback
   promises.
4. Speak the same two requests through the fan's **Voice** item: same lanes.
5. Trigger a payment step and deny it: the gate still blocks and stops.
6. Long press with a drag first: the icon moves, no voice card.
7. Stop the mic mid-listen, then tap the field: typing must work. If the
   keyboard does not open, treat it as a defect of this card, not a missing
   feature.
8. Say a vague phrase, dismiss the card while "Thinking…" is up, reopen voice
   and speak again: the first transcript must never start a run on the new
   card.
9. Chinese: a phone set to Chinese hears Chinese and routes the same two ways.
   On this Hebrew phone that check needs the system language switched, so it
   may be deferred to a Chinese-locale device.

## Calls left to the builder

- Exact marker list inside each language, and whether English needs the
  infinitive forms ("to open") as well as the imperative.
- Which existing timeout constant the 1200 ms budget reuses, or whether it
  becomes its own named constant beside the other overlay timings.
- Whether the running card shows the transcript for typed asks too, or only
  for voice. The design assumes voice only.
- Where `VoiceLaneRules` is constructed: a singleton beside
  `AppContainer.commands`, or loaded lazily by the panel. The design assumes a
  singleton for one parse per process.

## Decisions settled in review

- **The mic language is mapped, not followed.** Any Chinese system locale gets
  `zh-CN`; every other phone gets `en-US`. Mapping every `zh` variant to
  `zh-CN` (rather than `zh-TW` or `zh-HK`) is deliberate: the marker book is
  simplified, so a traditional-output recognizer would match nothing. The
  system locale (`Locale.getDefault()`) is the contract, since the app has no
  per-app locale override.
- **The field is read-only while listening.** One input path at a time, so a
  draft cannot be replaced by a transcript.
- **A late lane answer is dropped.** The rule lives in `ListenTicket` beside
  `EntryGestures` and is host-tested; dismissing the card cancels the advisor,
  and an answer for a closed card starts nothing.
- **The 1.2 s cap is hard.** The advisor races the blocking client in its own
  coroutine and abandons the request, rather than waiting up to the 60 s read
  timeout.
- **The guide lane shows the words too.** Its running line reads
  "Guiding: <the words>", so a guide misroute is visible, matching the act
  card.
- **No temperature field is added.** The advisor takes the provider default.
- **The advisor is skipped on device.** With the on-device provider or no
  configured key, an unmatched phrase goes straight to ACT instead of loading a
  model that would be abandoned at the 1.2 s cap.
- **The lanes live in `core/decision`, the advisor port in the capability.**
  This is the only placement that satisfies both the UI-free rule and the
  no-contracts-type-depends-on-decision rule; capabilities gains a dependency
  on `core/decision`, which the repo allows.

## Risks

- **Misroute into act.** A wrong guess reaches the screen without a send tap.
  Mitigation: guide markers win, act is the deliberate default, the words are
  on the card, **Stop** is present, and every existing guard and the payment
  gate still apply.
- **Advisor latency.** A vague phrase now costs up to 1.2 s before the run
  starts. Mitigation: the caption says "Thinking…" so the pause has a reason,
  the wait is capped at 1.2 s even when the request has to be abandoned, and
  the common phrases never take this path.
- **Phrase drift.** A guide phrased outside the book becomes an act. Mitigation:
  markers are data, reviewed, and cover the common forms in both languages.
