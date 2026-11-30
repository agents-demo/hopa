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
read-only; a payment always asks.

A user-facing picture set for all eleven features is in
[`features/`](features/): one scrollable page and one PNG per feature, with the
same plain wording.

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
| Deep links | Open another app on a specific screen with a real URI; navigation, not a result. | wip |
| Screen context | Read the current screen on-device (tree + OCR) and answer; read-only. | wip |
| Typed actions | Call a function an app declares and receive a structured result. | partial |
| Cross-app orchestration | One goal across several apps, with per-app state and checkpoints. | partial |
| App routing | Pick the best installed app for the task and explain the choice. | partial |
| Share / clipboard | Hand a selection or file to another app through the share sheet; no background clipboard. | partial |
| Per-app macros | A saved, versioned sequence owned by one app with preconditions. | partial |
| App state / resume | Return to the cart, form or screen where the person stopped. | partial |
| Notification actions | Invoke a notification's own allowlisted actions with consent. | not started |
| Capability registry | One schema of app actions, parameters, versions and auth. | partial |
| Cross-app auth | Scoped, revocable grants to act for the person in an app. | not started |
| Comparison | Collect options from several sources into one table and choose. | not started |
| Fallback web / install | Open web/PWA or store when the app is missing; never silent install. | partial |
| Usage memory | Remember which app the person uses for a task and route there. | partial |

---

## 1. Foundations shipped in this batch

### 1.1 Safe deep links (wip, PR #227)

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

What is still missing: a per-app link catalogue with parameter builders, and a
result contract. A deep link normally opens the app and returns nothing; HOPA
must say "opened", not "booked".

### 1.2 Screen context OCR (wip)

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

What is still missing: `FLAG_SECURE` handling beyond a null screenshot, exclusion
of OCR text from the change hash/verification, pixel redaction, and a VLM step
for screens OCR cannot read. The bundled model is Latin-only; Cyrillic/Hebrew
screens are not covered yet.

### 1.3 Typed actions (partial)

What is in code: `app.function` action, `typedFunctions` in the prompt, and the
hidden helper's `cmd app_function list-app-functions` /
`execute-app-function` (`ShellDisplayDevice.appFunction`).

What is missing: on a stock phone without the helper, `AccessibilityDevice`
does not implement `appFunction`; there is no schema validation or result card;
and most apps do not publish AppFunctions or an MCP endpoint. This is a
contract problem with apps, not an Android API problem.

---

## 2. Status of the eleven cross-app features

| # | Feature | Status | What exists now | Missing | Next step |
|---|---|---|---|---|---|
| 1 | Cross-app orchestration | partial | The loop can launch another app mid-turn (`ui.launch`) and continue; recipes and graphs hold one app's steps | No planner that holds state across apps, no cross-app checkpoints, no verification handoff | Needs routing, registry and state/resume first |
| 2 | App routing | partial | `AppRouter`, `CatalogRoutes`, `RouterHint`, installed-app list, app/site catalogue | No ranking by task, habit or availability; one app/wesite at a time | Score candidates, add usage memory, show why |
| 3 | Share / clipboard bridge | partial | Inbound `ACTION_SEND` and `ACTION_PROCESS_TEXT` into the composer; outbound `system.share` chooser, copy buttons; `system.sendMessage` for SMS | No generic "send selection to another app" action, no clipboard read action (on purpose) | Add outbound share of the current answer/selection with an explicit tap |
| 4 | Per-app skills / macros | partial | Recipes (`RecipeStore`) and known-app graphs; versioned board schemas elsewhere | No per-app macro package, no support/version check per app | Bundle macros with app id, version and a precondition |
| 5 | App state and resume | partial | Per-step hashes and action metadata; recipes replay steps | No screen snapshot, no cart/form state, no return-to-screen contract | Needs a callback/deep link and a small state store |
| 6 | Notification actions | not started | Nothing; no `NotificationListenerService` in the manifest | Permission, per-app opt-in, reply/confirm/pay actions, privacy model | After registry and auth; needs a privacy review |
| 7 | App capability registry | partial | App catalogue, AppFunctions listing through the helper, model catalogue | No unified action/parameter/version/auth schema per app | Define one registry, share it with the prompt and the router |
| 8 | Cross-app auth and consent | not started | HOPA account, pairing keys, approval signing | No OAuth, scoped third-party permissions, account linking, revoke | Required before any "act as me" scenario |
| 9 | Comparison and aggregation | not started | No Android browser port; the model can compare text when a page is supplied | No browser surface, no structured comparison, no choose card | Wire `feature/browser` as `BrowserPort` first |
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

### Per-app skills / macros

A saved recipe is already a small macro. What it lacks is an owner: which app,
which version, which precondition. "In this bank, pay by template" or "in this
marketplace, track this price" needs a package with a support check, not one
global recipe list.

### App state and resume

"Finish the form you started", "the item is still in the cart", "return to the
selected flight". Today only the final screen is recorded; there is no state
snapshot or a contract that returns the person to the exact screen. This is a
deep-link/callback feature before it is an AI feature.

### Notification actions

Reply, confirm a delivery, pay, snooze. Requires
`NotificationListenerService`, per-app opt-in, and a strict rule that
notification content is not stored or sent to a model. Payments from a
notification still ask. This is the most privacy-sensitive feature on the list;
it comes after registry and auth, not first.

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
  see"; redact text and, when added, pixels; do not store screenshots.
- **Notifications**: per-app opt-in; no content retention; no model call with
  the notification body unless the person asked.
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

### 8.1 Deep links (wip, PR #227)

- [x] Allowlist: `http`, `https`, `tel`, `mailto`, `sms`, `geo`, `market`,
      `ms-settings`, and the known app schemes in `AppLinks`.
- [x] Refuse `intent://`, `file://`, `content://`, `javascript:` and whitespace
      tricks before the executor sees them.
- [x] Prompt carries the real templates (`wa.me`, `t.me`, Google Maps).
- [x] Unit tests for allowed and refused schemes.
- [ ] Per-app link catalogue with typed parameter builders (Maps, WhatsApp,
      Telegram, Uber, OpenTable web).
- [ ] Target package resolution and `resolveActivity` check before opening.
- [ ] `hopa://callback?requestId=...&status=...` receiver and pending-request
      store.
- [ ] Receipt line that distinguishes `opened` from `returned a result`.
- [ ] UI copy for "opened, finish there" versus "confirmed".
- [ ] Device test: Maps route, WhatsApp chat, Telegram user, Chrome fallback.

**Definition of done:** one real app opened with prefilled parameters, one
callback received and shown, one refused scheme with a clear message, and a
transcript from the S24.

### 8.2 Screen context OCR (wip)

- [x] Bundled ML Kit text recognition, on-device, no network.
- [x] Opt-in switch, default off; trigger only when enabled and the tree text is
      under 80 characters.
- [x] Reuse `ObservationProducer` redaction for email/card/phone/OTP.
- [x] Recompute the observation hash after merging OCR text.
- [x] Green build: `:capabilities:test :observation:test :app:assembleDebug
      ktlintCheck`; APK installed as `0.1.0-261130-1202`.
- [x] Unit tests for the 80-character trigger and the merge split.
- [x] Instrumented ML Kit test on the SM-S926B (`ScreenOcrTest`).
- [x] Exclude OCR text from the change hash and the verification signal.
- [ ] Detect `FLAG_SECURE` explicitly and say "protected screen".
- [ ] Device test on a canvas/game screen and on a normal screen (no OCR cost).
- [ ] Explicit entry: share sheet, bubble or "look at this screen" button.
- [ ] `FLAG_SECURE` test: no black screenshot reaches the model.
- [ ] Pixel redaction for cards/OTP before any VLM call.
- [ ] Language coverage: Cyrillic/Hebrew, or a clear "not supported" message.
- [ ] VLM rung for screens OCR cannot read (PC/cloud first).

**Definition of done:** a person shares or opens a canvas screen, asks a
question, gets a correct answer, and the transcript shows OCR text and
redaction; a bank screen is refused, not guessed.

### 8.3 Typed actions (partial)

- [x] `app.function` action, `typedFunctions` prompt block.
- [x] Helper path: `cmd app_function list-app-functions` and
      `execute-app-function`.
- [ ] `AccessibilityDevice.appFunction` without the helper, or an explicit
      "needs hidden screen" error.
- [ ] JSON-schema validation before the call.
- [ ] Result card with fields, status and app id.
- [ ] Public contract chosen: MCP, AppFunctions or a HOPA SDK.
- [ ] At least two partner apps that actually expose a typed action.
- [ ] Denial/partial result shown honestly.
- [ ] Device test with a real function and a refused function.

**Definition of done:** one real app returns a typed result without UI tapping,
one returns a denial, and both are visible in the chat and the receipt.

### 8.4 Cross-app orchestration (partial)

- [x] The loop can launch another app mid-turn (`ui.launch`).
- [x] Per-step run records and receipts exist.
- [x] Recipes/graphs can hold one app's steps.
- [x] A text plan source exists (`ModelPlanSource`), but it is not app-scoped.
- [ ] App-scoped plan object with a state field.
- [ ] Checkpoint/verification after each app switch.
- [ ] Handoff of data between apps (place, date, confirmation id).
- [ ] Progress UI that names the current app and step.
- [ ] Failure rule: stop at the app that failed, do not replay earlier ones.
- [ ] Two real cross-app scenarios (Maps → booking → calendar).

**Definition of done:** a three-app task completes or stops honestly at the
failing app, with one receipt that lists each app and its result.

### 8.5 App routing (partial)

- [x] `AppRouter`, `CatalogRoutes`, `RouterHint`, installed-app list.
- [x] App/site catalogue entries.
- [x] Availability tie-break and longest-alias matching in `AppRouter`.
- [x] Task-class hint (taxi, food, hotel, message, maps, music) reaches an app
      through its purpose or actions even when the goal does not name it.
- [ ] Task and preference ranking, with a reason line.
- [ ] Per-task preference from usage memory (see 8.14).
- [ ] Explain the choice in one line ("using Uber because you used it last").
- [ ] Fallback to web/store when no candidate is installed.
- [ ] No silent default when two apps tie.
- [ ] Device test: taxi, reviews, food, maps.

**Definition of done:** the same request routes to different apps when the
installed set or the preference changes, and the reason is visible.

### 8.6 Share / clipboard bridge (partial)

- [x] Inbound `ACTION_SEND` and `ACTION_PROCESS_TEXT` into the composer.
- [x] Outbound `system.share` chooser for text.
- [x] Copy buttons on answers and identity fields.
- [x] SMS `ACTION_SENDTO` for `system.sendMessage`.
- [ ] "Send selection to <app>" action with a target picker.
- [ ] Outbound image/file share (not only text).
- [ ] Audit line: what was shared, to which app, when.
- [ ] Clipboard writes only on an explicit tap; no background reads.
- [ ] Device test: Chrome selection → HOPA → another app.

**Definition of done:** a selection can make a round trip through HOPA to a
named app, with an audit line and no clipboard read.

### 8.7 Per-app skills / macros (partial)

- [x] Recipes (`RecipeStore`) and known-app graphs.
- [x] App id, graph revision and edge guards exist in `NavGraph`/`EdgeGuard`.
- [ ] Installed app version check and a per-app macro package.
- [ ] Support check before replay ("this app version changed").
- [ ] Per-app macro list in Settings/Act.
- [ ] Versioning and migration of a macro.
- [ ] Replay failure falls back to the model or stops honestly.
- [ ] Device test: a bank template and a marketplace price check.

**Definition of done:** a macro is scoped to an app, refuses on a mismatch, and
replays only when its preconditions hold.

### 8.8 App state and resume (not started)

- [x] Run records keep per-step hashes and action metadata.
- [ ] Persist the final screen itself (today only a hash is stored;
      `TurnOutcome.finalScreen` is written but never read).
- [ ] State snapshot store (cart, form, selected item) with expiry.
- [ ] Deep link/callback or explicit intent to return to the screen.
- [ ] Resume UI and a consent line.
- [ ] No secrets in the snapshot; redaction at write time.
- [ ] Device test: cart, half-filled form, selected flight.

**Definition of done:** leave an app mid-task, return later, and HOPA offers the
exact screen with the previous state; a stale snapshot is discarded.

### 8.9 Notification actions (not started)

- [ ] `NotificationListenerService` and manifest permission.
- [ ] Per-app opt-in screen; no global silent listen.
- [ ] Action allowlist (reply, confirm, snooze; pay only with approval).
- [ ] No notification content retention or model call by default.
- [ ] Reply/confirm execution with the same approval gate.
- [ ] Privacy review and threat model.
- [ ] Device test: delivery confirm, message reply, payment refusal.

**Definition of done:** a person opts in for one app, performs one safe action,
and can revoke access; no content is stored.

### 8.10 App capability registry (partial)

- [x] App catalogue entries and AppFunctions names via the helper.
- [ ] Unify the model catalogue and app capabilities in one registry contract.
- [ ] One schema: app id, action, parameters, version, auth, availability.
- [ ] Version/capability check at call time.
- [ ] Prompt and router read the same registry.
- [ ] Contract tests and a fixture per app.
- [ ] Device test: supported action, unsupported action, version mismatch.

**Definition of done:** the model never invents an action; unsupported actions
are refused with a reason from the registry.

### 8.11 Cross-app auth and consent (not started)

- [ ] OAuth/account linking with scopes per app.
- [ ] Tokens in the phone keystore, never in prompts or logs.
- [ ] Revoke per app and a visible list of grants.
- [ ] Audit line per action that used a grant.
- [ ] Consent screen that says what the app will do.
- [ ] Threat model: token theft, confused deputy, replay.
- [ ] Device test: link, act, revoke.

**Definition of done:** HOPA can act for the person in one app with a scoped,
revocable grant; after revoke the next action fails closed.

### 8.12 Comparison and aggregation (partial)

- [ ] Browser surface on Android: `feature/browser` exists, but no `BrowserPort`
      is wired in the app, so `web.read`/`web.navigate` currently throw.
- [ ] Structured comparison model (source, price, time, availability).
- [ ] Multi-source UI table with a "choose" button.
- [ ] Read-only by default; no auto-purchase.
- [ ] Source and timestamp on every row.
- [ ] Device test: three hotels or three delivery options.

**Definition of done:** two or three real sources produce one table; choosing a
row opens the source, not a payment.

### 8.13 Fallback web / install (partial)

- [ ] Web capability on Android: `feature/browser` exists, but `BrowserPort`
      is not wired; the prompt currently says there is no web capability.
- [x] `market:` scheme allowed by `AppLinks`.
- [ ] App-missing detection before a link fails.
- [ ] PWA/web preference when it is enough.
- [ ] Store card with an explicit tap, never a silent install.
- [ ] Device test: restaurant with no app, app missing.

**Definition of done:** a goal with no installed app still reaches a web/PWA
result or a clear store choice, with no install without a tap.

### 8.14 App usage memory (partial)

- [x] Memory facts, skills and recipes.
- [ ] Per-task app choice memory ("taxi → Uber").
- [ ] Consent and a clear/delete path.
- [ ] Feedback into routing (see 8.5).
- [ ] No inference from clipboard or notifications.
- [ ] Device test: two task classes, two different preferred apps.

**Definition of done:** routing changes after a consented preference, and the
person can see and clear it.

---

## 9. Checklist summary

| Area | Done | Remaining focus |
|---|---:|---|
| Deep links | 4 | catalogue, callback, receipt, device test |
| Screen OCR | 8 | canvas test, FLAG_SECURE, entry, languages, VLM |
| Typed actions | 2 | contract, validation, result card, partners |
| Cross-app orchestration | 4 | app-scoped plan, checkpoints, handoff, UI |
| App routing | 4 | preference ranking, explanation, fallback |
| Share/clipboard | 4 | target picker, files, audit, device test |
| Per-app macros | 2 | installed version check, UI, replay |
| State/resume | 1 | snapshot, return contract, expiry |
| Notifications | 0 | permission, opt-in, actions, privacy |
| Capability registry | 1 | schema, version check, shared reads |
| Auth/consent | 0 | OAuth, scopes, revoke, audit |
| Comparison | 0 | browser port, structured table, choose |
| Web/install fallback | 1 | web port, missing-app detection, store card |
| Usage memory | 1 | per-app choice, consent, routing |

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

- No silent install of an app; the store link is a choice, never automatic.
- No background clipboard reads and no clipboard history.
- No notification content retention or model call by default.
- No background screen capture outside a consented, visible session.
- No "act as the person" without a scoped, revocable grant and an audit line.
- No claim of success without an app result, a checkpoint or a person's
  confirmation.


