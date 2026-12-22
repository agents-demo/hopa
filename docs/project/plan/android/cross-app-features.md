# Cross-app features: coded, partial, not started

Snapshot: **2026-11-30**. Scope: the Android client. Windows parity is noted
only where it changes the answer. This page is the single place that says what
a person can actually do today, what has a foundation, and what is still a
design.

Status words used below:

- **done** - in `main`, with tests.
- **wip** - coded in an open branch or PR, not merged yet.
- **partial** - a real foundation exists in `main`, but the user-facing feature
  is not complete.
- **not started** - design only.

The rule for every feature: HOPA never reports success it did not observe. A
deep link is navigation; a typed action returns a result; screen context is
read-only; a payment always asks. Every scenario runs through apps installed on
the phone; a web page is a fallback when no app handles the task.

A user-facing picture set for all fourteen plan items, plus an architecture card
and two worked examples (a payslip and a repair under warranty), is in
[`features/`](features/): one scrollable page and one PNG per card, with the
same plain wording. Every scenario runs through installed apps.

## 0. Review findings (P0) - do not merge as-is

An external review of this page and the code found six issues that outrank the
feature work. They are shipping today, not future risk.

- [x] **Inbound intents can start a turn without a tap.** Fixed: `pendingGoals`
      now only prefills; the person presses send. A warm link cannot start a
      turn on its own.
- [x] **Any intent can rewrite bridge/backend settings.** Fixed: the automation
      extras are accepted only from `ACTION_MAIN` in a debug build; a share or
      link intent cannot rewrite the bridge or the account.
- [x] **"A payment always asks" is false for trusted apps and links.** Fixed:
      the payment classifier runs before package trust, `app.function` is no
      longer trusted, and `bit:`, `paybox:`, `market:`, `sms:`, `mailto:`,
      `tel:`, `uber:` and `lyft:` are SENSITIVE. Tests cover the matrix.
- [x] **The typed-action helper is shell-injectable and reports failure as
      success.** Fixed: parameters travel base64-encoded, `ShellMain` decodes
      them and starts `cmd` with an argument list (no `sh -c`), validates the
      function id, and replies `err` with the exit code on failure. List calls
      still use the validated package name.
- [ ] **Typed actions still need a schema and a product contract.** The helper
      is now safe to call, but it is not available on a stock phone and the
      parameter schemas are still discarded.
- [x] **OCR consent.** Fixed: opt-in switch, default off; OCR runs only when
      enabled. The instrumented ML Kit test passed on the SM-S926B.
- [x] **OCR text feeds the change hash.** Fixed: the tree-only hash is kept
      after the merge, so OCR cannot flip a no-op action to "verified".
      `FLAG_SECURE` is still not detected explicitly (see the remaining item).
- [x] **"Run records keep the final screen" was false.** The status page now
      says per-step hashes and action metadata; persisting a screen is an
      explicit state/resume task (8.8), not a claim about today.

Until these are closed, the statuses below are **not** a release claim. In
particular, do not merge OCR or call deep links "safe".

## 0.1 One-line index

| Feature | In one line | Status |
|---|---|---|
| Deep links | Open another app on a specific screen with a real URI; navigation, not a result. | done |
| Screen context | Read the current screen on-device (tree + OCR) and answer; read-only. | wip |
| Typed actions | Call a function an app declares and receive a structured result. | partial |
| Cross-app orchestration | One goal across several apps, with per-app state and checkpoints. | partial |
| App routing | Pick the best installed app for the task and explain the choice. | partial |
| Share / clipboard | Hand a selection or file to another app through the share sheet; no background clipboard. | partial |
| Scenarios and macros | A saved or worked-out scenario runs several steps; a step may be a versioned per-app macro. | partial |
| App state / resume | Return to the cart, form or screen where the person stopped. | partial |
| Notifications | Today's notifications from chosen apps in one list; act with the app's own buttons. | partial |
| Capability registry | One schema of app actions, parameters, versions and auth. | partial |
| Cross-app auth | Scoped, revocable grants to act for the person in an app. | partial |
| Provider API | Call an app's documented HTTP API with a scoped, revocable token; structured results. | not started |
| Diagnostics and data lifecycle | See why the app misbehaved, block sensitive screens, clear personal state and cap cost. | not started |
| Comparison | Collect options from several sources into one table and choose. | partial |
| Fallback web / install | Open web/PWA or store when the app is missing; never silent install. | partial |
| Usage memory | Remember which app the person uses for a task and route there. | partial |

## 0.2 Ways to operate another app

Every action reaches a target app or a service account through one of these
channels. A deep link is not a separate channel: it is `system.openLink` with a
named screen. A web link is one URI type of the same intent channel. Only
`app.function` and the OAuth API return a structured result by contract; the
rest either drive the UI or hand off to the OS.

| Channel | Exactly what it does | Needs | Status |
|---|---|---|---|
| **Accessibility UI** (`ui.tap/type/swipe/scroll/back/home/launch/stop`) | Taps, types and scrolls inside any target app through the accessibility tree; real UI operation, not an API. | Accessibility service; foreground or the hidden display | shipped |
| **Android intents** (`system.*`) | Hands one request to the OS, which routes it to the target app that handles it. HOPA fetches no page and reads no target data back. | A handler for the URI or action | shipped |
| `system.openLink` | `ACTION_VIEW` with an allowlisted URI: `https://`/`http://` (web page), `mailto:`, `sms:`, `tel:`, `geo:`, `market:`, `ms-settings:`, or a known app scheme (`wa.me`, `t.me`, `waze:`, `uber:`). This is also what "deep link" means: it opens a named screen; the result is "opened", not "done". | The target browser or app that claims that host/scheme | shipped |
| `system.share` | `ACTION_SEND` text or a `content://` file through the chooser, with a temporary read grant. | A share target | shipped |
| `system.sendMessage` | `ACTION_SENDTO` with `smsto:<number>` and the message body. | Target SMS app | shipped |
| `system.call` | `ACTION_DIAL` with `tel:<number>`; opens the dialer, does not place the call. | Dialer | shipped |
| `system.setAlarm` | `ACTION_SET_ALARM` with hour and minute. | Target clock app | shipped |
| `system.uninstall` | `ACTION_DELETE` with `package:<id>`; the system asks the person. | Package installer | shipped |
| `system.insert` | `ACTION_INSERT` with `CalendarContract.Events` or the contacts URI; fields are prefilled by HOPA. | Target calendar or contacts app | planned |
| `system.openDocument` | `ACTION_OPEN_DOCUMENT`; the person picks a document and HOPA gets a temporary read grant. | A document provider | planned |
| `system.createDocument` | `ACTION_CREATE_DOCUMENT`; the person picks where to save, HOPA writes one file. | A document provider | planned |
| `system.capturePhoto` | `ACTION_IMAGE_CAPTURE`; the camera app returns the photo through a `content://` URI. | Target camera app | planned |
| `system.pick` | `ACTION_PICK` / `ACTION_GET_CONTENT`; the person picks one photo or contact, HOPA gets it back. | Target gallery or contacts | planned |
| `system.shareMultiple` | `ACTION_SEND_MULTIPLE` with several `content://` URIs and one temporary grant each. | A share target | planned |
| `system.setTimer` | `ACTION_SET_TIMER` with the duration and a label. | Target clock app | shipped |
| `system.mediaPlay` | `ACTION_MEDIA_PLAY_FROM_SEARCH` with a query; the media app chooses the track. | Target media app | planned |
| `system.insertOrEdit` | `ACTION_INSERT_OR_EDIT` for a contact, prefilled by HOPA. | Target contacts app | planned |
| `system.settings` | `ACTION_APPLICATION_DETAILS_SETTINGS` or `ACTION_APP_NOTIFICATION_SETTINGS`; opens the exact settings screen. | Settings | planned |
| **App-declared function** (`app.function`) | Calls an action the target app itself declares (AppFunctions) with JSON parameters and returns a structured result; no taps. | The hidden helper today; a stock phone gets "not available" | helper only |
| **Notification action** | Invokes the notification's own `Notification.Action` / `RemoteInput` through its `PendingIntent`; the target app acts as itself. | `NotificationListenerService` and per-app opt-in | planned |
| **OAuth-scoped API** (service) | Acts through the provider's official API with a token and a scope, e.g. Google Calendar `calendar.events` to create or cancel an event. The app only shows the result. `api.call` names a declared operation; the host injects the token at the HTTP boundary. | The provider's OAuth consent and a declared operation | shipped (device test pending) |
| **Web fallback** (`web.navigate/read/click/type`) | Drives a website in an off-screen WebView; not an installed app, used only when no target app handles the task. | Internet; `https` only | shipped |

**Not an installed-app channel:** MCP is a service endpoint (a tool server), not an app; it is not part of this table.

**Results:** ordinary intents return no result; HOPA only knows the target screen started. Only `ACTION_OPEN_DOCUMENT`, `ACTION_CREATE_DOCUMENT`, `ACTION_IMAGE_CAPTURE`, `ACTION_PICK` and `ACTION_GET_CONTENT` return data. A structured answer comes from `app.function` or OAuth.

**Not operation channels:**

- **Screen reading** - accessibility tree plus OCR; read-only, opt-in,
  `FLAG_SECURE` refused.
- **Entry** - bubble, share/process text, press-to-talk voice; they start a
  task, they do not act.
- **Macros / scenarios** - replay accessibility or app-declared steps; no
  separate mechanism.
- **Helper / shell** - privileged path for the hidden display and AppFunction
  listing; not a normal-phone channel.

Status words in this table: **shipped** = in `main` or the open branch;
**helper only** = works only with the hidden helper; **planned** = design only.

---

## 1. Foundations shipped in this batch

### 1.1 Safe deep links (done)

What the person can do: ask HOPA to open another app on a specific screen, e.g.
a WhatsApp chat, a Telegram user, a Maps route, a web fallback.

What is in code:

- `core/catalog/.../routing/AppLinks.kt`: an allowlist of `http`, `https`,
  `tel`, `mailto`, `sms`, `geo`, `market`, `ms-settings` and a small set of real
  app schemes (`whatsapp`, `tg`, `waze`, `uber`, `lyft`, `bit`, `paybox`).
- `ActionKindRules` rejects `system.openLink` and `web.navigate` whose URL has
  another scheme, or whitespace tricks. `intent://`, `file://`, `content://`
  and `javascript:` cannot reach the executor.
- `SystemPromptBuilder` carries the real templates: `wa.me`, `t.me`,
  `google.com/maps/dir`, and the rule that a link is navigation, not a result.
- Tests: `AppLinksTest` covers allowed and refused schemes.

What is still missing: a wider device matrix. The link catalogue, target
resolution, callback, receipt and the "opened, not confirmed" wording are in
place.

### 1.2 Screen context OCR (done)

What the person can do: turn on **Screen text (OCR)** in How HOPA acts, then ask
about a screen whose accessibility tree carries no text - a canvas, a game, some
Flutter/Compose surfaces. The text is recognised on-device and added to the
observation the model already reads.

What is in code:

- `ScreenOcr.kt` in `capabilities`: bundled ML Kit text recognition (Latin),
  runs locally, no pixels leave the phone.
- `AccessibilityDevice.observe()` calls it only when the person opted in **and**
  the tree text is under 80 characters, so a normal screen pays nothing and a
  fresh install captures nothing.
- `SparseOcrPolicy` holds the threshold, the caps and the merge; JVM tests cover
  them.
- `ObservationProducer.redactText()` reuses the same email/card/phone/OTP rules
  for OCR text.
- An instrumented test (`ScreenOcrTest`) draws text on a bitmap and reads it
  back through ML Kit on the SM-S926B: passed.

What is still missing: a VLM rung and pixel redaction, tracked separately in
8.2.1. The OCR path, the blocked-capture message and the language note are in
place.

### 1.3 Typed actions (partial)

What is in code: `app.function` action, `typedFunctions` in the prompt, and the
hidden helper's `cmd app_function list-app-functions` /
`execute-app-function` (`ShellDisplayDevice.appFunction`).

What is missing: on a stock phone without the helper, `AccessibilityDevice`
does not implement `appFunction`; there is no schema validation or result card;
and most apps do not publish AppFunctions or an MCP endpoint. This is a
contract problem with apps, not an Android API problem.

### 1.4 Android browser port (wip)

What the person can do: ask HOPA to open a page and answer from it, or check a
site without tapping through it.

What is in code:

- `AndroidBrowser` implements `BrowserPort` with one off-screen `WebView`; every
  call runs on the main thread and two runs cannot drive the same page.
- `BrowserUrl` allows only `https`, refuses a login in the address and control
  characters; `BrowserUrlTest` covers the refusals.
- A failed load, a certificate error or a missing selector is an exception, so
  the model cannot read an empty page as success.
- `AppContainer` gives every executor the port and `RunCoordinator` marks
  `webAvailable`, so the prompt offers `web.*`.

What is still missing: a visible hand-off for a page the person must finish, a
settle step for JavaScript-heavy pages, and the structured comparison table.

---

## 2. Status of the eleven cross-app features

| # | Feature | Status | What exists now | Missing | Next step |
|---|---|---|---|---|---|
| 1 | Cross-app orchestration | partial | The loop can launch another app mid-turn (`ui.launch`) and continue; recipes and graphs hold one app's steps; a scenario chain (ADR-0037, generated `spec/anchors/capabilities.v1.json`) plans one app at a time - the configured planner formalizes anchor missions from the capability manifest, anchors execute and hand results back, apps without an anchor run in the general loop, and a suspended question resumes with the person's answer (`ScenarioOrchestrator`) | Model-planned chains still fail closed at an anchor step's first miss (no re-plan on failure); no cross-app checkpoints beyond collected values | Add bounded re-planning on step failure; record per-step checkpoints |
| 2 | App routing | partial | `AppRouter`, `CatalogRoutes`, `RouterHint`, installed-app list, app/site catalogue | No ranking by task, habit or availability; one app/wesite at a time | Score candidates, add usage memory, show why |
| 3 | Share / clipboard bridge | partial | Inbound `ACTION_SEND` and `ACTION_PROCESS_TEXT` into the composer; outbound `system.share` chooser, copy buttons; `system.sendMessage` for SMS | No generic "send selection to another app" action, no clipboard read action (on purpose) | Add outbound share of the current answer/selection with an explicit tap |
| 4 | Scenarios and macros | partial | Recipes (`RecipeStore`), known-app graphs, `ModelPlanSource` | No scenario record with steps and per-step results; no per-app macro package | Add a scenario object; bundle each step as a versioned macro |
| 5 | App state and resume | partial | Per-step hashes and action metadata; recipes replay steps | No screen snapshot, no cart/form state, no return-to-screen contract | Needs a callback/deep link and a small state store |
| 6 | Notifications and digest | not started | Nothing; no `NotificationListenerService` in the manifest | Permission, per-app opt-in, a today-only digest, reply/confirm actions, privacy model | After registry and auth; needs a privacy review |
| 7 | App capability registry | partial | App catalogue, AppFunctions listing through the helper, model catalogue | No unified action/parameter/version/auth schema per app | Define one registry, share it with the prompt and the router |
| 8 | Cross-app auth and consent | not started | HOPA account, pairing keys, approval signing | No OAuth, scoped third-party permissions, account linking, revoke | Required before any "act as me" scenario |
| 9 | Comparison and aggregation | partial | The Android `BrowserPort` is wired (`AndroidBrowser`, off-screen WebView) | No structured comparison table or choose card | Build the table on top of `BrowserPort` |
| 10 | Fallback web / install | partial | Web capability, `market:` scheme allowed, browser fallback | No "app not installed" flow, no install suggestion, no PWA preference | Add a fallback card and a store link, never silent install |
| 11 | App usage memory | partial | Memory facts, skills, recipes | No per-app preference, no "you usually use X" ranking | Record chosen app per task class with consent |

---

## 3. What each feature means for a person

### Cross-app orchestration

"Find a restaurant in Maps, book it, put it in the calendar." Today the loop
can move from one app to another, but it has no plan object that survives the
switch. The result is a sequence of launches and taps, not one verifiable task.
The first honest version needs a plan with per-app steps and a checkpoint after
each app.

### App routing

"Order a taxi" should pick Yandex Go, Uber or the local app depending on what is
installed, the city and what the person used last. Today the catalog can name a
route, but it does not rank alternatives or explain the choice. Routing is the
cheapest feature to make visibly better: it needs installed apps plus a small
preference memory, not new permissions.

### Share / clipboard bridge

Selecting text in one app and sending it to HOPA already works through
`ACTION_PROCESS_TEXT`; sharing a file or text works through `ACTION_SEND`. The
reverse direction exists for a final answer (`system.share`). What is missing is
a single "send this to ..." action that a person can trigger on a selection and
that names the target app, plus an audit line. Clipboard *reads* are not added:
they are invisible and too easy to abuse.

### Scenarios and per-app macros

A scenario is the list of steps a task needs; the person may save it, or HOPA
may work it out once. Each step can be a saved macro owned by one app, with its
version and preconditions, or a step the model plans. The value is the list: a
person who does not know what to do sees the steps before anything runs.

### App state and resume

"Finish the form you started", "the item is still in the cart", "return to the
selected flight". Today only the final screen is recorded; there is no state
snapshot or a contract that returns the person to the exact screen. This is a
deep-link/callback feature before it is an AI feature.

### Notifications and the daily digest

Reply, confirm a delivery, pay, snooze. HOPA keeps today's notifications from
chosen apps in one on-device list, so the person sees what they missed and can
act with the app's own buttons. The content stays in that visible digest for the
day, is cleared on demand, and is not sent to a model unless the person asks.
Payments from a notification still ask. This is the most privacy-sensitive
feature on the list; it comes after registry and auth, not first.

### App capability registry

The model should know that app X supports "book" with fields A, B, C, version
2, and needs a signed-in account. Today the pieces are scattered: catalog
entries, AppFunctions names, the model catalogue. A registry unblocks routing,
typed actions, macros and honest fallbacks.

### Cross-app auth and consent

"Act as me" needs OAuth or account linking with scopes, a revoke path and an
audit log. HOPA's own account and approval keys do not authorize third-party
apps. Until this exists, HOPA can open an app and let the person finish there,
but it cannot claim to act on their behalf.

### Comparison and aggregation

"Compare three hotels", "find the cheapest delivery". The model can read pages
and compare text, but a person needs a stable table with source, price, time and
a choose button. This is a read-only feature and a good early win: no auth, no
irreversible action.

### Fallback web / install

If the app is missing or the action is unsupported, open the web/PWA or the store
page. Never install silently. The `market:` scheme is now allowed in links; the
UX still needs a card that says what is missing and why.

### App usage memory

"Use the app I usually use." A small, consented memory of app choices per task
class; it feeds routing. Do not infer from clipboard or notifications.

---

## 4. Recommended order

The user-facing order proposed for DigitalMate is right, with two foundations in
front:

0. **Finish the foundations**: merge deep links and OCR; decide the typed-action
   contract (MCP, AppFunctions or a HOPA SDK).
1. **Share / clipboard bridge** - lowest permission, immediate value, no auth.
2. **App routing + usage memory** - installed apps, task class, preference.
3. **Capability registry** - one schema for actions, parameters, version, auth.
4. **Notifications** - only after a privacy review and per-app opt-in.
5. **Cross-app orchestration** - needs 2, 3, 5 (state) and 8 (auth).
6. **Comparison / aggregation** - parallel early win; read-only.
7. **Per-app skills / macros** - after registry and recipes.
8. **App state / resume** - after a callback contract.
9. **Cross-app auth / consent** - parallel, but a gate for "act as me".
10. **Fallback web / install** - continuous, every step of the way.

Reasoning: share and routing need no new permission and make the assistant feel
smarter immediately. The registry is the contract that stops the model from
inventing capabilities. Notifications and orchestration are the expensive,
sensitive top of the pyramid; auth is a prerequisite for anything that claims
to act for the person.

---

## 5. Consent and audit rules

- **Per-action approval** stays: read, change, dangerous; payments always ask,
  even from a notification or a typed action.
- **Deep links**: no secrets in the URI; a request id for callbacks; validate
  the scheme and the target package; never `intent://`.
- **Typed actions**: validate the JSON schema before the call; show the
  parameters and the result; a denial is a result, not a failure to hide.
- **Screen context**: consent per capture session; `FLAG_SECURE` means "cannot
  see"; redact text and pixels; do not store screenshots.
- **Notifications**: per-app opt-in; a today-only on-device digest; clear on
  demand; no model call with the body unless the person asked.
- **Auth**: scoped tokens in the phone keystore; revoke per app; an audit line
  per action in the run record.
- **Clipboard**: write only with an explicit tap; no background reads.

---

## 6. How to test it without inventing apps

Use real apps that exist on a Galaxy S24:

- **Deep links**: Google Maps directions, WhatsApp `wa.me`, Telegram `t.me`,
  Chrome web fallback.
- **Share/clipboard**: select text in Chrome -> HOPA; share a screenshot from
  Gallery -> HOPA.
- **Typed actions**: Google Calendar `ACTION_INSERT`; a partner app that exposes
  AppFunctions/MCP (helper mode).
- **Screen context**: a canvas/game screen for OCR; a bank screen for
  `FLAG_SECURE`; a Gmail flight confirmation for the answer.
- **Fallback**: a restaurant with no app -> Chrome; a missing app -> `market:`.

Metrics: link opened, typed action result, OCR text found, answer correctness,
false completion, consent prompts, time per step. Record the device and the app
version; no emulator-only claims.

---

## 7. Open decisions

1. Typed actions: MCP, AppFunctions, or a HOPA SDK? The helper path is a pilot,
   not a product.
2. Is HOPA the default assistant on the phone? AppFunctions access may depend on
   it.
3. Is notification access acceptable for this product, and under which visible
   consent?
4. Which apps are partners for the registry and auth? Without at least a few,
   orchestration stays a demo.
5. Do we ship a VLM rung for screen context, and where does it run (PC/cloud vs
   phone)? OCR is local; a VLM is not.

---

## 8. Detailed checklist

`[x]` means the behaviour exists and has an artifact behind it (code, test,
fixture, screenshot or transcript). `[ ]` means it is still to do. A feature is
only "done" when its **Definition of done** block is fully checked and the
evidence is on a real phone.

### 8.1 Deep links
- [x] Allowlist: `http`, `https`, `tel`, `mailto`, `sms`, `geo`, `market`,
      `ms-settings`, and the known app schemes in `AppLinks`.
- [x] Refuse `intent://`, `file://`, `content://`, `javascript:` and whitespace
      tricks before the executor sees them.
- [x] Prompt carries the real templates (`wa.me`, `t.me`, Google Maps).
- [x] Unit tests for allowed and refused schemes.
- [x] Per-app link catalogue with typed parameter builders (Maps, WhatsApp,
      Telegram, Uber, OpenTable web) in `AppLinkCatalogue`, with tests.
- [x] Target package resolution: known hosts/schemes (`wa.me`, `t.me`, `waze`,
      `uber`, `lyft`, `market`) set the package when it is installed, with a
      fallback to the implicit handler.
- [x] `resolveActivity` before opening for `https` and the known packages; other
      schemes rely on the `startActivity` result.
- [x] `hopa://callback?requestId=...&status=...` receiver and an in-memory
      pending-request store; persisting a callback is a later step.
- [x] Receipt line that distinguishes `opened` from `returned a result`: the
      result text is `opened, not confirmed`; a callback is shown separately.
- [x] UI copy for "opened, finish there" versus "confirmed": the narrator says
      "Open … (finish in the app)"; a callback is a separate result.
- [x] Device test: Maps route, WhatsApp chat, Telegram user, Chrome fallback and
      the callback pass on the SM-S926B (5 of 5). See
      [evidence/8.1.md](evidence/8.1.md).

**Definition of done:** one real app opened with prefilled parameters, one
callback received and shown, one refused scheme with a clear message, and a
transcript from the S24.

### 8.2 Screen context OCR
- [x] Bundled ML Kit text recognition, on-device, no network.
- [x] Opt-in switch, default off; trigger only when enabled and the tree text is
      under 80 characters.
- [x] Reuse `ObservationProducer` redaction for email/card/phone/OTP.
- [x] The observation hash stays tree-only; OCR cannot flip a no-op action to
      "verified".
- [x] Unit tests for the 80-character trigger, the merge split and the blocked
      note.
- [x] Instrumented ML Kit test on the SM-S926B (`ScreenOcrTest`, drawn canvas).
- [x] Explicit entry: the share sheet and `ACTION_PROCESS_TEXT` carry text into
      the composer; a bubble stays optional.
- [x] A refused capture says "screen capture blocked" in the observation and no
      black frame is sent. A normal app cannot read the `FLAG_SECURE` bit itself;
      the refusal is the observable signal.
- [x] Language note under the switch: Latin script only; Hebrew and Cyrillic are
      not recognized yet.
- [x] Green build: `:capabilities:test :app:assembleDebug ktlintCheck`.

**Definition of done:** OCR text is produced and redacted on the device, a normal
tree pays nothing, and a blocked capture is stated instead of guessed. The
end-to-end answer on a real canvas, pixel redaction and a VLM rung are in 8.2.1.

### 8.2.1 VLM rung
- [x] The model from settings sees the screen: `vision` attaches a frame and
      `deepseek-v4-flash` answers about a canvas page on the SM-S926B.
- [x] Pixel redaction: every ML Kit block whose text the observation redactor
      would change is blacked out before the frame leaves the phone.
- [x] Fail closed: `DevicePort.screenshotForVision` returns no frame by default;
      an adapter that cannot redact sends nothing. The hidden-screen port runs
      the same redaction.
- [x] A secure window that answers with a black bitmap instead of an error is
      treated as no frame; the observation says "blocked or unavailable".
- [x] Instrumented `PixelRedactionTest` on the phone: a card number is blacked
      out, a normal line stays readable, a black frame is recognised.
- [x] Device turn: Chrome opens a canvas page and HOPA reads
      `TRAIN TL 2048 / 14:32 / Platform 3 / 4 minutes`.
- [x] Device turn on a payment page: the model sees blacked-out bars where the
      card number and code were and says nothing is readable.
- [x] Protected window (`FLAG_SECURE`): no frame and a blocked note, checked
      with the debug-only secure window and the in-process probe
      (`vision=null blocked=true`).
- [x] Evidence: [evidence/8.2.1.md](evidence/8.2.1.md).

**Definition of done:** a person asks about a canvas screen, gets a correct
answer, and a protected screen is refused, not guessed.

### 8.3 Typed actions
- [x] `app.function` action, `typedFunctions` prompt block.
- [x] Helper path: `cmd app_function list-app-functions` and
      `execute-app-function`.
- [x] Public contract chosen: **AppFunctions** for installed apps (the phone
      publishes 119 functions across 17 apps) and **MCP** for service endpoints.
      No HOPA-specific SDK.
- [x] `AccessibilityDevice.appFunction` returns an explicit "App functions need
      the hidden screen" error instead of a generic failure.
- [x] Parameters are validated before the call: `app` and `ref` must be present,
      and `text` must be a JSON object. Deep parameter schemas are validated only
      where the app publishes them; the platform does not expose them for most.
- [x] The prompt only lists a few functions per app, but a function named in the
      goal (or matched by its words) is ranked first, so a truncated list cannot
      hide the function the person asked for.
- [x] Result card in the receipt: app id, function, status (`ok`/`failed`) and
      the payload the function returned.
- [x] Two real apps on the phone are in the typed catalogue (Samsung Clock and
      Calendar); the helper executes `appfn-call` for them. No partner programs
      exist, so these are installed apps, not invented partners.
- [x] Denial shown honestly in the chat: the code maps an error to `failed` plus
      the app's message. On the S24, Calendar `getEvents` with empty parameters
      produced a red `failed` card naming `eventIds` and code 1001. The model's
      own sentence timed out after a second attempt; a note now tells it not to
      retry when the missing value is not in the conversation.
- [x] Routing: an explicit "app function" request reaches the model instead of
      the instant-command/anchors layer (`AppFunctionIntent`). On the S24 an
      explicit Clock `showStopwatch` call reached `app.function` and opened the
      stopwatch page; before the fix the same kind of request was answered with
      "Opened Alarms." at 0 tokens.
- [x] Device test with a real function and a refused function, with the hidden
      screen selected: Clock `showStopwatch` returned `ok` and `{}`, the answer
      was plain language, and the receipt showed the app/function/status/payload;
      Calendar `getEvents` returned `failed` with the app's message.
      Evidence: [evidence/8.3.md](evidence/8.3.md).
- [x] Typed calls work through the hidden screen: `ScreenSourceDevice` now
      forwards `appFunction` to the chosen source, so the helper is used instead
      of the wrapper's "this device does not offer app functions".
- [x] A model-written short name (`showStopwatch`) or guessed id is resolved
      against the catalogue to the published `functionId` before the call.
- [x] The helper socket survives a broken screenshot: an out-of-sync reply
      closes the stream, and the next command reconnects once.
- [x] A typed turn gets 180 seconds and, after a failed call, a note that says
      not to repeat it. A refused call still keeps its receipt even though no
      step executed.

**Definition of done:** one real app returns a typed result without UI tapping,
one returns a denial, and both are visible in the chat and the receipt.

### 8.4 Cross-app orchestration
- [x] The loop can launch another app mid-turn (`ui.launch`).
- [x] Per-step run records and receipts exist.
- [x] The receipt groups the turn's records by app (`AppRunSummary`: app, steps,
      failed) and shows one line per app above the detailed steps, so a multi-app
      turn has one result per app instead of an unlabelled pile. Device proof:
      Maps 1 step + Calendar 1 step in one receipt. See
      [evidence/8.4.md](evidence/8.4.md).
- [x] Recipes/graphs can hold one app's steps.
- [x] A text plan source exists (`ModelPlanSource`), but it is not app-scoped.
- [x] App-scoped plan object with a state field: `AppPlan` holds `AppPlanStep`
      (goal, app) and a `PlanState` (`PROPOSED`, `APPROVED`, `RUNNING`, `DONE`,
      `FAILED`). The plan gate returns it in `TurnOutcome.appPlan`; a step gets an
      installed package when its line names the app's label. Execution is still
      model-driven, so the state is not yet a loop checkpoint.
- [x] Checkpoint/verification after each app switch: every `ui.launch` is a run
      record, and its executed/verified flags come from the observation after the
      switch. The Maps → Calendar turn shows 2 steps, 2 confirmed, and the app
      summary lists both packages. This is a screen-change checkpoint, not a
      semantic goal checkpoint.
- [x] Handoff of data between apps (place, date, confirmation id): `Handoff`
      reads a street address, a date and a confirmation code from the screen
      before a `ui.launch` and adds one explicit
      `HANDOFF from the previous app: ...` note to the prompt. Unit-tested; the
      device coffee → Calendar handoff was blocked by an empty model plan.
- [x] Progress UI that names the current app and step: the loop calls
      `onProgress("Maps · step 2")` after each app action; it travels to
      `ChatUiState.liveStep` and the thinking label. Onscreen mode hides HOPA
      while the target app is in front, so the visual proof needs the hidden
      screen; the code path is covered by compile and the live label test.
- [x] Failure rule: stop at the app that failed, do not replay earlier ones.
      The prompt states it, and an approved multi-app `AppPlan` sets
      `stopOnAppFailure`: the first failed action ends the turn with
      `Stopped at <app>: ...`; unit-tested in `AgentLoopTest`.
- [x] Step-scoped router hint: `PlanBlock` takes the current step from the plan
      (the app in front keeps its step, otherwise the first unopened app), and
      the router hint and task family are computed from that step. Unit-tested.
- [x] Approved plan reaches the prompt: `AppPlan` steps travel as `PlanStep`
      values and the prompt carries an `APP PLAN` block with a current marker.
      Unit-tested.
- [x] Device test: three named apps in one approved plan (Calculator, Contacts,
      Photos) opened in order: 3 `ui.launch` steps, all executed, 35,215
      tokens. This proves the `APP PLAN` block and the step list. Evidence:
      [evidence/8.4.md](evidence/8.4.md).
- [ ] Device test: one comparison task across three hotel apps (Booking,
      Hotels.com, third), each step naming its app, rows feeding 8.12. The
      router suggestion must follow the step, not the original goal.
- [x] Two real cross-app scenarios. "Open Uber, then Google Maps" proves the
      grouped receipt (2 steps, one line per app). "Find a coffee shop in Maps,
      then add it to my calendar tomorrow at 10" completes on the device: Maps
      read **Baracchino Caffe** and Calendar `createEvent` saved
      `Coffee at Baracchino Caffe` for 2026-12-02 **10:00–11:00** with the street
      address in `location`/`description`; 2 steps, 30.4k tokens, no manual Save.
      Typed calls run through the helper in Your-screen mode, the code builds the
      event payload (time from the goal, address from the card), and
      `app.function` is covered by the app's trust switch (payments still ask).
      See [evidence/8.4.md](evidence/8.4.md).

**Definition of done:** a three-app task completes or stops honestly at the
failing app, with one receipt that lists each app and its result.

### 8.5 App routing

- [x] `AppRouter`, `CatalogRoutes`, `RouterHint`, installed-app list.
- [x] App/site catalogue entries.
- [x] Availability tie-break and longest-alias matching in `AppRouter`.
- [x] Task-class hint (taxi, food, hotel, message, maps, music) reaches an app
      through its purpose or actions even when the goal does not name it.
- [x] Task and preference ranking, with a reason line: a named app wins, then
      an installed app for the task, then a website, then a store page. A
      remembered app only breaks a tie between apps that already fit.
- [x] Per-task preference from usage memory (see 8.14): `RunCoordinator` passes
      the remembered `AppChoice` rows into the turn as `RoutePreference`, and
      `AppRouter` uses them for the task family of the goal.
- [x] Explain the choice in one line ("using Uber because you used it last"):
      `RouteMatch.reason` carries the one line and `RouterHint` asks the model to
      say it before the first action. The line is factual: "used for taxi before
      (3x)".
- [x] Fallback to web/store when no candidate is installed: a task guess never
      prefers a site over an installed app; a ready site is the web fallback, and
      an unconfirmed catalogue app offers its Play store page with an explicit
      ask, never a silent install.
- [x] No silent default when two apps tie: `RouteMatch.choices` returns both and
      the hint tells the model to ask which one; no target is chosen.
- [x] Device test: taxi and maps. Taxi chose the remembered Uber while Bolt was
      installed, and the answer said "Using your Uber app since that's what you
      used for a taxi before." Maps set the destination in Google Maps on Your
      screen. Reviews reached Maps but stopped on a repeated step; food has no
      consumer delivery app (only Wolt Courier), so no order was placed. Both
      residuals are in [evidence/8.5.md](evidence/8.5.md).

**Definition of done:** the same request routes to different apps when the
installed set or the preference changes, and the reason is visible.

### 8.6 Share / clipboard bridge

- [x] Inbound `ACTION_SEND` and `ACTION_PROCESS_TEXT` into the composer.
- [x] Outbound `system.share` chooser for text.
- [x] Copy buttons on answers and identity fields.
- [x] SMS `ACTION_SENDTO` for `system.sendMessage`.
- [x] "Send selection to <app>" action with a target picker: a message's
      long-press menu has **Send to app**; the bottom sheet lists installed apps
      that accept `text/plain`, and a tap opens that app's own composer via
      `ACTION_SEND` + `setPackage`. No chooser and no automatic send.
- [x] Classify the shared text (address, date, amount, link) and offer the
      actions it enables; a plain relay stays in Android's share sheet.
      `SharedText` is conservative: a link, street address or coordinates,
      phone, and date/time/weekday produce at most two chips ("Open link",
      "Navigate", "Call", "Add event"), and a tap sends one normal turn. Amount
      is not classified yet because no safe action comes from it alone.
- [x] Outbound image/file share (not only text): a message with an attachment
      has "Share file", which sends the stored bytes through the FileProvider
      with a read grant, the file's MIME type and the message text; a missing
      file says so instead of opening an empty chooser.
- [x] Audit line: what was shared, to which app, when — a named `system.share`
      records the package, text and timestamp in the run and the receipt; the
      target picker logs `HopaShare to=<package> chars=<n>`. The chooser path
      still cannot name the receiving app, because Android does not return it.
- [x] Clipboard writes only on an explicit tap; no background reads. Copy lives
      in a long-press menu on a message and on identity fields; the accessibility
      typing fallback writes the text into the field on some panels, and no code
      reads the clipboard.
- [x] Device test: a chat message → **Send to app** → ChatGPT; its composer
      opened with the full message prefilled, keyboard up, nothing sent. The
      inbound text share is the existing `ACTION_SEND` path into the composer.
      Evidence: [evidence/8.6.md](evidence/8.6.md).

**Definition of done:** a selection can make a round trip through HOPA to a
named app, with an audit line and no clipboard read.

### 8.7 Scenarios and per-app macros
- [x] Recipes (`RecipeStore`) and known-app graphs.
- [x] App id, graph revision and edge guards exist in `NavGraph`/`EdgeGuard`.
- [x] A plan source exists (`ModelPlanSource`), but it is not scenario-scoped.
- [x] A scenario record: steps, reasons, per-step results and one summary.
      `Recipe` keeps the goal, every action, the answer as `summary`, one result
      per step and the app versions; the Saved repetitions card lists them.
- [x] Saved scenario reusable across runs; a one-off plan is not saved silently.
      A recipe is stored only for a clean, verified turn (never for a proposed
      plan) and the same goal replays it.
- [x] Installed app version check and a per-app macro package. `Recipe.supports`
      refuses a changed version, and the `v3` recipe (goal + steps + app +
      version) is the per-app macro package.
- [x] Support check before replay ("this app version changed"): a saved version
      that no longer matches sends the goal back to the model, and the card says
      so in red.
- [x] Per-app macro list in Settings/Act: Activity -> Repeats that worked shows
      the app, its saved version, each step with its result and the summary.
- [x] Versioning and migration of a macro: `v3` lines add summary/results/
      versions; `v2` and the oldest lines still read (tests).
- [x] Replay failure falls back to the model or stops honestly: a missing anchor
      or a changed version falls through the policy chain, no silent wrong taps.
- [x] Device test: a marketplace macro replay instead of the bank (the bank is
      dropped: login/2FA). `Open eBay and show me my cart. Do not buy anything.`
      replayed in **1 step, 6.4k tokens** and answered from the basket screen
      ("Your eBay shopping basket is open, and it's empty"); the model path for
      the same goal used 24–39k.

See [evidence/8.7.md](evidence/8.7.md). The scenario record, the version guard,
the list, migration and the fallback are covered by unit tests and the screen.

**Definition of done:** a scenario lists its steps with a reason and a result
for each, a saved macro is scoped to an app and refuses on a mismatch, and a
replay happens only when its preconditions hold.

### 8.8 App state and resume
- [x] Run records keep per-step hashes and action metadata.
- [x] Persist the final screen itself: `SnapshotStore` saves
      `TurnOutcome.finalScreen` (redacted) with the goal and app, so it is read
      back instead of only hashed.
- [x] State snapshot store (cart, form, selected item) with expiry: a snapshot
      keeps a `state` field and `expiresAt` (24 h default), prunes expired rows
      and keeps the last ten; extracting cart/form state is the next step.
- [x] Deep link/callback or explicit intent to return to the screen: Continue
      reopens the app with its launch intent, and Android restores that app's
      task/screen; a per-app deep link is the next refinement.
- [x] Resume UI and a consent line: Activity shows up to three fresh snapshots
      ("Pick up where you left off") with the goal, app and time; the card says
      HOPA reopens the app and reads the screen and sends nothing.
- [x] No secrets in the snapshot; redaction at write time: card numbers, OTPs,
      bearer tokens and long hex secrets become `[redacted]` before the file.
- [x] Device test: cart, half-filled form, selected item. All three are proven:
      Contacts "HOPA Test" (Continue restored the editor), eBay shopping basket
      (Continue reopened it) and an eBay item page (Continue restored the same
      listing). The flight case is replaced by the selected item because WizzAir
      blocks on "Update required".

See [evidence/8.8.md](evidence/8.8.md). The store, expiry, capture and
redaction are unit-tested; the return contract and the UI are still open.

**Definition of done:** leave an app mid-task, return later, and HOPA offers the
exact screen with the previous state; a stale snapshot is discarded.

### 8.9 Notifications and the daily digest
- [x] `NotificationListenerService` and manifest permission. `HopaNotificationListener`
      listens only for opted-in packages and keeps the live notification key.
- [x] Per-app opt-in screen; no global silent listen. Capabilities → Notifications
      has the switches and writes `notificationApps`.
- [x] Today-only digest: app, time, title and actions in one list. The body is
      never read or stored; a day rollover drops older entries.
- [x] Action allowlist (reply, confirm, snooze; pay only with approval).
      `NotificationActionRules` refuses pay, buy, checkout, place order, confirm
      payment and subscribe; a payment is made in the app, never here.
- [x] Clear one row or the whole day; no model call with the body unless asked.
- [x] Reply/confirm execution with the same approval gate. The action runs through
      the notification's own PendingIntent; a RemoteInput reply asks for the text
      first, and the person's tap is the consent.
- [x] Privacy review and threat model. See [evidence/8.9.md](evidence/8.9.md):
      opt-in only, no body, keys and PendingIntents stay in memory, payments refused.
- [x] Device test: listener, opt-in and digest. The listener was enabled, the
      debug opt-in admitted `com.android.shell`, and a shell notification
      appeared as "Shell · time / title"; the body was not stored.
- [x] Device test: a live notification action. The Clock upcoming-alarm
      notification's "Turn off" ran through its PendingIntent and the
      notification was removed; the alarm still rang and the person turned it
      off, so this proves dispatch, not the action's effect.
- [ ] Device test: a RemoteInput reply from a messaging app and a payment
      action refusal.

**Definition of done:** a person opts in for one app, performs one safe action,
and can revoke access; no content is stored.

### 8.10 App capability registry
- [x] App catalogue entries and AppFunctions names via the helper.
- [x] A screen in Capabilities lists every installed app with its app functions,
      the Android actions it answers, known links, permissions, version and
      system flag. See [evidence/app-capabilities.md](evidence/app-capabilities.md).
- [x] Android actions and links are read from the phone (`PackageManager` and the
      link catalogue); app functions come from the system API, then the helper.
- [x] A missing app-function catalogue states why (hidden screen not running);
      nothing is invented.
- [x] The card also reads permissions with granted state, probed share types,
      the system role the app holds, and build facts (version code, target/min
      SDK, installer, updated, UID); exported screens and component counts live
      in the collapsed Technical details.
- [x] One schema: app id, action, parameters, version, auth, availability.
      `CapabilityAction` is that shape and `CapabilityRegistry.check` refuses an
      unknown action, an unavailable entry or a changed version with a reason;
      tests cover all three. The prompt, router and call path still read their
      old sources until the adapters land.
- [x] Unify the model catalogue and app capabilities in one registry contract: `RegistryFromApp` turns an app card into `CapabilityAction` entries, and the prompt ranks the same `AppFunctions` catalogue the executor checks.
- [x] Version/capability check at call time: `ShellDisplayDevice.appFunction` refuses a function the catalogue does not declare with a reason instead of the platform's code 1003; unsupported was device-proven (the model refused "definitelyMissing" with the Clock catalogue). A changed app version is refused by `Recipe.supports` (unit).
- [x] Prompt and router read the same registry: the prompt lists the ranked `AppFunctions` catalogue, the executor resolves and checks against that catalogue, and the router uses the same installed app list.
- [x] Contract tests: `CapabilityRegistryTest` covers allowed, unknown, changed version, unavailable-with-reason and blank versions; per-app data comes from the live catalogue instead of static fixtures.
- [x] Device test: supported (Clock `showStopwatch` returned ok in 8.3), unsupported (`definitelyMissing` refused with the catalogue, 0 steps), version mismatch (unit, `Recipe.supports`; no installed app change was made).

See [evidence/8.10.md](evidence/8.10.md) for the contract and the check.

**Definition of done:** the model never invents an action; unsupported actions
are refused with a reason from the registry.

### 8.11 Cross-app auth and consent
- [x] OAuth/account linking with scopes per app. ADR-0035: public client +
      PKCE, providers from data, tokens only in the keystore, and Link/Unlink in
      Connected apps. No provider is configured in this build, so the device
      flow is pending.
- [x] Tokens in the phone keystore, never in prompts or logs. Backend tokens go
      through `KeystoreSecretStore` (AndroidKeyStore AES/GCM); grants, prompts and
      the audit file carry scopes and ids only.
- [x] Revoke per app and a visible list of grants. Connected apps lists every
      record and revokes with a confirmation.
- [x] Audit line per action that used a grant. `GrantStore.audit` appends time,
      app, scope, action, run and step to `grant-audit.txt`; no prompt or token.
- [x] Consent screen that says what the app will do. Connected apps states that
      HOPA may tap and type, payments still ask, and revoke is immediate.
- [x] Grant requested in the context of a real action, not only in Settings. A
      revoked or expired grant asks "Let HOPA act in <app>?" at the moment of the
      call and renews act on a yes; an autonomous run stays fail-closed.
- [x] Threat model: token theft, confused deputy, replay. Written in
      [evidence/8.11.md](evidence/8.11.md): scopes only, app+scope per action,
      current time and current grant on every check.
- [x] Device test: grant, act, revoke. Connected apps revokes Clock with a
      confirmation (grants.json scopes empty) and the next `showStopwatch` is
      refused; granting a picked app writes its `act` scope and the row shows
      `act` with the date. The Clock act proof is above.
- [ ] Device test: OAuth link, which needs a configured provider.

**Definition of done:** HOPA can act for the person in one app with a scoped,
revocable grant; after revoke the next action fails closed.

### 8.12 Comparison and aggregation
- [x] Browser surface on Android: `AndroidBrowser` implements `BrowserPort`
      with an off-screen WebView, so `web.read`/`web.navigate` no longer throw.
- [x] Structured comparison model (source, price, time, availability).
      `ComparisonRow`/`ComparisonRules`/`ComparisonStore` in the client, with
      http links, non-negative prices, dedupe and a 20-row cap.
- [ ] Three-source collection in one turn: depends on 8.4's step-scoped router
      hint and the approved plan in the prompt; without them the model keeps
      returning to the first app. The code path is in place; the device proof is
      pending.
- [x] Multi-source UI table with an "open" button (not a buy button). Capabilities
      → Comparison shows the last table; Open only opens the link.
- [x] Read-only by default; no auto-purchase. The screen says opening is not a
      purchase and `compare.show` is a read action.
- [x] Source and timestamp on every row.
- [x] Device test: `compare.show` from the model (three rows supplied in the
      goal) produced the read-only table with source, price, time and Open:
      1 step, 15,437 tokens. Evidence: [evidence/8.12.md](evidence/8.12.md).
- [ ] Device test: three real sources fetched through web/apps feed the table.

**Definition of done:** two or three real sources produce one table; choosing a
row opens the source, not a payment.

### 8.13 Fallback web / install

- [x] Web capability on Android: `AndroidBrowser` is wired as `BrowserPort`, so
      the prompt can offer `web.*` on a real phone.
- [x] `market:` scheme allowed by `AppLinks`.
- [x] App-missing detection before a link fails: a known link's package is
      checked before the explicit launch. When it is missing and no handler
      opens the link, the error names the package and its Play page
      (`AppLinks.missingAppHint`), so the model offers an install instead of
      retrying the same link.
- [x] PWA/web preference when it is enough: when no installed app handles the
      task, the router uses the site and the browser reads it; a web page is
      preferred over a store page. No PWA-install detection is claimed.
- [x] Store card with an explicit tap, never a silent install: the launchpad app
      card shows "Not installed" with an Install button, checks the Play page,
      and opens it only on that tap. The router gives the same page URL to the
      model when a task has no installed app, with an explicit ask.
- [x] Device test: Bilibili is not installed; "Open Bilibili" opened its website
      through the browser, HOPA read the homepage and the trending list, and no
      install was attempted. Evidence: [evidence/8.13.md](evidence/8.13.md).

**Definition of done:** a goal with no installed app still reaches a web/PWA
result or a clear store choice, with no install without a tap.

### 8.14 App usage memory
- [x] Memory facts, skills and recipes.
- [x] Per-task app choice memory ("taxi → Uber"): `TaskClass` maps a goal to a
      task family, and a run that used an app records the choice with a count.
- [x] Consent and a clear/delete path: the Apps screen shows "Remembered
      choices" with a per-row forget and Clear all; only runs the person asked
      for are recorded.
- [x] Feedback into routing: the turn prompt lists the remembered choices, and
      the router receives them as `RoutePreference`, so the preferred app breaks
      a tie for its task family instead of the prompt merely suggesting it.
- [x] No inference from clipboard or notifications: only the app field of a run
      record is used.
- [x] Device test: two task classes, two different preferred apps. Taxi went to
      the remembered **Uber** (5 steps, 4 confirmed; Uber said "No rides
      available" and HOPA offered Bolt instead of switching silently).
      Navigation went to the remembered **Google Maps** (directions sheet:
      Dizengoff St 50, 41 min, 22 km; 1 step, 1 confirmed). A bare "Navigate to
      ..." first failed on `system.openLink needs an https or known app link`;
      naming Maps avoids it. See [evidence/8.14.md](evidence/8.14.md).

**Definition of done:** routing changes after a consented preference, and the
person can see and clear it.

### 8.15 Provider API channel

The authorization half is in place per ADR-0035 (OAuth, keystore tokens, scoped
grants, Link/Unlink); this channel adds the calls themselves.

- [x] Provider registry entries carry operations, not only OAuth metadata:
      operation id, HTTP method and path, required parameters, required response
      fields, required scope (`read`/`act`) and whether the operation writes.
- [x] A new action kind (`api.call`) names the provider, the operation and JSON
      parameters; the executor resolves it against the registry and refuses an
      operation the provider does not declare, with a reason.
- [x] Token at the HTTP boundary: read the access token only after the grant
      check, inject the header, refresh once on 401, persist a rotated refresh
      token, and never put a token in the prompt, a record or an error message.
- [x] Structured result: map the response into the step payload (bounded text)
      and add an audit line with provider, operation, scope and status (no token).
- [x] Risk: read operations are allowed; a write/order/payment always asks
      through the same gate, and a payment is never performed from a table.
- [x] Capability UI: the provider's operations, required scopes and today's call
      count are visible; Link/Unlink stays as it is.
- [x] Failure rules: 401 → refresh once then re-link; 403 → missing scope;
      429/5xx → bounded retry/backoff; no silent fallback to UI automation.
- [x] Tests: a fake provider (MockWebServer) for call, refresh, 403 and 429, and
      a registry contract test; the record carries no token text.
- [x] Device test (sandbox): a local read-only provider linked through the real
      OAuth flow returned two hotels through `api.call` and fed the 8.12 table:
      3 steps, 19,815 tokens; the server saw `GET /hotels auth=ok`, and
      Comparison showed 2 sources with prices, time and Open.
- [ ] Device test: one read-only hotel search from two or three real providers
      feeds the 8.12 table; no purchase.

- [x] Idempotency: a write sends a stable idempotency key, so a retry or a
      redelivery cannot create a second order.
- [x] Operation versions: each registry entry carries a version and required
      response fields; a changed shape is a refusal with a reason, not a silent
      parse.
- [x] Budgets: a per-provider call cap per turn and per day, `Retry-After` on
      429 and a bounded backoff; the call count is visible.
- [x] Registry trust: release providers ship in the APK; a writable provider
      file is honoured only by a debug build, and a sandbox endpoint is refused
      in a release, so a model cannot point the token at a new host.
- [x] Redaction: records and logs carry provider, operation, scope and status;
      request/response bodies with personal data are not stored or logged.
- [x] Write consent: a write/order gets its own confirmation (amount, merchant,
      effect); a read never uses that sheet.
- [ ] Async result: a pending operation can be checked later, with its state
      stored; a timeout is not "failed" when the provider may still finish.
- [x] Sandbox: a provider can point at a test endpoint for development; CI uses
      a fake provider, never production.

**Definition of done:** one read operation returns structured rows without
opening the app; the token never leaves the phone except to its provider; a
write is refused without approval.

The channel is coded, unit-proven and sandbox-proven on the device; the real
read-only provider test stays open. See [evidence/8.15.md](evidence/8.15.md).

### 8.16 Diagnostics, privacy and data lifecycle

- [x] Diagnostics screen: local StrictMode violations, the last run error, the
      helper health, model latency and the current surface, so a white screen or
      an ANR leaves a trace. The existing self-check now opens as Diagnostics.
- [x] Sensitive-screen denylist: banking, password and 2FA screens are never read
      or captured, even with accessibility on; the block is visible in the run.
      A listed package or password/2FA wording replaces the screen with a marker,
      drops the refs and skips the OCR frame.
- [x] One delete path: runs, snapshots, notifications, comparisons, grants,
      linked accounts and recipes can be cleared from one screen, with counts.
      It also clears chats, memory, skills, usage and the keystore tokens.
- [x] Cost and usage budget: a per-turn and per-day token cap with a visible
      warning and a hard stop, not a surprise bill. The daily count is persisted;
      a turn stops after its token cap and the next turn is refused at the cap.
- [x] Crash/ANR watchdog: record the last crash or ANR locally and show it on the
      diagnostics screen; self-heal is not the only trace.
- [x] Play policy disclosures: the accessibility and notification-listener uses
      are explained in-app and in the listing; no silent broad access. The
      listing text lives in [play-disclosures.md](play-disclosures.md).
- [x] Localization: Notifications, Comparison and Connected apps have Russian
      strings, not English-only. The labels moved from Kotlin literals to
      `values/strings.xml` and `values-ru/strings.xml`.
- [x] Backup/restore note: keystore tokens are not backed up; grants, accounts,
      recipes and settings are; the restore path is documented.

See [evidence/8.16.md](evidence/8.16.md) for the diagnostics, delete and backup
notes.

**Definition of done:** a person can see why the app misbehaved, clear all
personal state from one place, and no sensitive screen is captured.

---

## 9. Checklist summary

| Area | Done | Remaining focus |
|---|---:|---|
| Deep links | 11 | — |
| Screen OCR | 12 | — |
| Typed actions | 9 | partner apps, deeper schemas |
| Cross-app orchestration | 11 | — |
| App routing | 10 | reviews execution, food app |
| Share/clipboard | 10 | — |
| Scenarios and macros | 11 | — |
| State/resume | 7 | — |
| Notifications | 7 | device test |
| Capability registry | 11 | ? |
| Auth/consent | 7 | device test |
| Provider API | 16 | real-provider device test, async result |
| Diagnostics/privacy | 0 | device pass and a real crash/ANR capture |
| Comparison | 5 | three-source device test |
| Web/install fallback | 5 | — |
| Usage memory | 6 | — |

The first three rows are the foundation; orchestration and the rest should not
start before the registry and auth are at least designed.

---

## 10. Android platform constraints and gates

These are not optional implementation details; each one can block a feature or
fail a store review.

- [ ] Declare `<queries>` for every package the router or a link must resolve;
      without it `resolveActivity` and installed-app lookups return nothing on
      Android 11+.
- [ ] Foreground service type `mediaProjection` (Android 14+) for any capture
      that outlives the visible screen, with the matching notification.
- [ ] `POST_NOTIFICATIONS` runtime permission before the first alert; a
      notification action flow must not assume it is granted.
- [ ] `NotificationListenerService` is a special access, not a runtime
      permission; the manifest alone does not grant it.
- [ ] Accessibility service use must stay within the Play policy; a broad
      "read all apps" service needs a clear user-facing purpose and disclosure.
- [ ] `SYSTEM_ALERT_WINDOW` only if the "ask about this screen" bubble is
      shipped; the share-sheet path needs no overlay permission.
- [ ] AppFunctions access is not a normal third-party API; confirm the default
      assistant role or keep the helper as an explicit pilot.
- [ ] Clipboard writes only from a visible action; Android shows a toast and
      blocks background reads, so no silent bridge.
- [ ] `FLAG_SECURE` and secure-window capture: detect, refuse, explain; never
      send a black frame as if it were the screen.
- [ ] Package visibility, intents and links: prefer `setPackage` when the
      target is known; validate `resolveActivity` before opening.
- [ ] Play data-safety and permissions declarations for screen capture,
      notifications, accessibility and any third-party auth.

## 11. Non-goals

- No plain relay through HOPA where Android's share sheet already does the job.
- No silent install of an app; the store link is a choice, never automatic.
- No background clipboard reads and no clipboard history.
- No notification archive beyond today's visible digest, and no model call by default.
- No background screen capture outside a consented, visible session.
- No "act as the person" without a scoped, revocable grant and an audit line.
- No claim of success without an app result, a checkpoint or a person's
  confirmation.


