# HOPA Spaces — implementation plan

Status: **slices 1-2 implemented; generation and the runner verified on a
phone.** Started 2026-12-06. Assumption: one Android developer, part-time
design, existing HOPA chat/model pipeline. Estimates are dev-days, not calendar
promises.

## 0. Slice 1 status (2026-12-06)

Implemented:

- `core/spaces`: `Space`, `SpaceSummary`, `SpaceDraft`, `SpaceGenerator`,
  `SpaceValidator`, `SpaceStore`, `ModelSpaceGenerator`, `SpaceTitle`.
- `feature:spaces`: library, create/edit sheet, runner WebView, view models.
- App wiring: `SpacesDependencies` binding, navigation routes, a Spaces action
  in the chat top bar, `AppContainer` store/generator.
- Tests: 14 JVM tests for validator, store, history and generator; Roborazzi screenshots
  for the populated and empty library.

Verified without a phone:

- `:spaces:test` — 14 tests, 0 failures.
- `:feature:spaces:compileDebugKotlin`, `:app:assembleDebug` — pass.
- `ktlintCheck` for both modules — pass.
- `check-android-structure.py` — 0 problems.
- Screenshots: `screenshots/src/test/screenshots/spaces-library.png` and
  `spaces-empty.png`.

Slice 2 (implemented):

- versions: current + up to four archived HTML files per Space (five total);
- history sheet: open an old version or restore it as a new current version;
- duplicate: independent copy with a new UUID and “Copy of …” title;
- export: writes an HTML file to the app cache and opens the system share sheet
  through the existing `FileProvider`;
- storage: 50-Space / 10 MB cap with oldest-first eviction and a notice;
- tests: history, restore, duplicate, version pruning.

Also verified on a phone:

- live model generation produced a complete **Emoji Match** memory game;
- the page renders and the level buttons switch Easy/Medium/Hard;
- build progress shows `Step 1 of 3 · Building the game…`, elapsed seconds,
  a “still working” hint after 30 s and a working Cancel;
- the runner top bar is HOPA (no mascot, no duplicated game title, no Reload);
- an incomplete model page is rejected instead of saved as a black screen;
- the WebView falls back to a light background when a page background is not
  painted.

Not verified yet:

- The export share sheet and the history sheet were not exercised on the device
  during the last run; their code paths are covered by unit tests/compile.
- Rename is not a separate action; editing the prompt rebuilds the same Space as
  a new version (the title comes from the generated page, not the prompt).

## 0a. Slice 2.5 status (2026-12-07)

Goal: stop shipping broken games. Free generation is a lottery — the same prompt
can produce a full board or a HUD with no play area — so the three most common
requests now get a reviewed local template and no model call.

Implemented:

- `SpaceTemplateKind` matches tic-tac-toe, memory/emoji-match and tap-a-mole
  prompts (English and a few Russian words).
- `TicTacToeTemplate`, `MemoryTemplate`, `TapAMoleTemplate`: complete pages with
  a static board, inline CSS/JS, large touch targets, restart, best score and no
  network or external assets. They contain no HOPA branding or secrets.
- `TemplateSpaceGenerator` checks the prompt, returns the template, and falls
  back to `ModelSpaceGenerator` for everything else.
- Quality gate in `SpaceValidator`: a page with no control (`button`, `input`,
  `select`, `textarea`, `canvas`, link) and no handler is rejected as “nothing to
  tap”, on top of the existing cut-off, CSP, frame and network checks.
- `ModelSpaceGenerator` retries once with the named problem and the rejected page
  as context; a second failure surfaces the reason instead of saving a black
  screen.
- Build progress gained `REPAIRING` (“Fixing a broken part…”), still step 1 of 3.
- Suggestions are now Tic-tac-toe / Memory game / Tap-a-mole, so the reliable
  path is also the discoverable one.

Verified on a phone (APK `0.1.0-261206-2359`):

- Tic-tac-toe builds from the suggestion with no model call: 3×3 board, turn
  status, AI reply, restart and win/draw/loss counters; tapping plays a move.
- Memory builds with a 4×4 board of face-down cards and flips.

Known limits:

- A template ignores prompt styling (“purple tic-tac-toe” gets the standard
  look); customisation still goes through the model.
- The gate can prove a page has controls and is complete; it cannot prove the
  game rules are correct. Canvas-only games with a single `addEventListener`
  pass without further checks.
- Pre-existing Spaces keep their old prompt titles until the library migrates
  them on first read.

## 0b. Slice 2.6 — library at scale (2026-12-07)

The library had one flat list sorted by “last updated”. At 30–50 Spaces that is
unusable: no search, no way to keep a favourite, and the same overflow menu on
every row. Rebuilt around four ideas: search, recency, pinning, and density.

Data (`SpaceSummary`, schema 3):

- `kind` (Games/Tools), `kindManual`, `pinned`, `lastOpenedAt`, and a `schema`
  counter so old meta files upgrade in place on first read.
- Eviction (the 50-Space cap) now skips pinned Spaces and takes the least
  recently used one.
- `markOpened` records a play without touching the HTML.

Library (`core/spaces/SpaceLibrary`):

- `visible(spaces, query, filter)` — search matches the title **and** the
  original prompt, so “unicorn” finds a game whose title is different; every
  word must match.
- `sections(spaces, sort)` — `Pinned` first, then `Today` / `Yesterday` /
  `This week` / `Earlier`; `A–Z` keeps the pinned block and sorts the rest.
- `recent` (the Continue rail) and `stale` (not opened in 30 days).

Screen:

- Search pill, `All / Games / Tools / Pinned` chips, sort menu, grid/list
  toggle persisted per session.
- Adaptive grid: 3 columns at phone width (min 104dp), more on tablets.
- Continue rail above the grid, only when the library has 8+ Spaces, and its
  items are not repeated in the sections below.
- Long-press (or `⋮` in list mode) opens one sheet: Open, Edit prompt,
  Duplicate, Version history, Pin, Move to Games/Tools, Select, Delete.
- Long-press inside a selection toggles it; the contextual bar has pin and
  delete, so stale Spaces can be cleared in one pass.
- `N Spaces not opened in 30 days → Review` selects them for deletion.

Generation:

- Games/Tools is decided at creation from the template match, then the words,
  then the generated page (`score`, `time`, `restart`, `combo` → game;
  `input`, `checkbox`, `checklist` → tool). A person can override it from the
  sheet; the override survives rebuilds and migrations.
- The prompt follows that intent. A tool prompt forbids score, timer, combo,
  levels, upgrades and a win condition, and asks for the input → list/result
  shape saved in localStorage; a game prompt keeps "How to play", a board, a
  Restart control and labelled numbers. `Auto` carries both branches and says
  "if unclear, choose the tool". Before this split, every page — tools included
  — was asked for a score, a Restart and a "How to play" line, which is how a
  "software factory" request came back as a clicker.
- The sheet has `Auto · Game · Tool`; a tool intent skips the game templates.
- Space generation uses its own model port with a **300 s** read timeout. The
  chat default is 60 s, and a whole page arrives as one non-streamed answer, so
  any longer page died with a bare “timeout”. Errors are now sentences:
  “The model took too long to answer…”, “Can't reach the model…”.

Tests: 51 JVM tests (validator, store, history, generator, library, kinds, templates).

## 0c. Slice 2.7–2.9 status (2026-12-07)

Tools now have the same guarantee as games, and the library can be corrected.

Tool templates (no model call):

- **Bill Splitter** — people and what each paid, equal share, a greedy
  “who owes whom” list.
- **Quick List** — a saved checklist with tick-off, counter and clear-done.
- **Pomodoro** — 25/5 focus timer driven by an end timestamp, sessions per day.
- **Price per Unit** — two packs, same unit, cheaper one and the difference.
- **Habit Tracker** — Monday-to-Sunday grid per habit, saved per date.

`SpaceTemplateKind` now carries `kind`, so `match(prompt, intent)` never returns
a game template for a Tool request (and the reverse). All eight templates must
pass `SpaceValidator` in a test, and every template's script is checked with
`node --check` before release.

Tool gate (2.8):

- `SpaceValidator.problem(html, intent)` rejects a page with a game HUD
  (`score`, `combo`, `level`, `xp`, `upgrade`, `prestige`, `high score`) when the
  intent is TOOL; the generator sends that back once with the reason.

Library polish (2.9):

- Deleting shows a snackbar with **Undo** for 6 s; the removed Spaces are held
  in memory and saved back with the same ids and versions.
- **Rename** in the item sheet changes only the title (page, version, kind and
  glyph stay), so a tool does not need a rebuild to get a better name.
- “Open in browser” is still covered by Export → system share; a direct
  ACTION_VIEW for `content://` HTML is unreliable in Chrome, so it stays out.

Tests: 51 JVM tests, 0 failures. The device was disconnected during this slice,
so 2.7–2.9 were verified by tests and static JS checks, not on the phone.

## 1. What we are building

A person describes a small game or tool in HOPA. The model writes one
self-contained HTML/CSS/JS document. HOPA stores it as a **Space** and runs it
in a locked-down WebView on the phone. Chat is the editor: “make the ball
faster”, “add a second player”, “change the colours”.

The first release is **single-player and local**. Sharing and multiplayer are
separate milestones; they are not faked in the first build.

Non-goals for the first release:

- no multiplayer rooms, no friend invites, no realtime sync;
- no payments, bookings, real money or real-world side effects from a Space;
- no network access from generated code;
- no access to HOPA keys, calendar, location, files, notifications or the
  accessibility tree;
- no user-uploaded HTML (model-generated only);
- no iOS/CarPlay.

## 2. Feasibility spike (2 days, must pass before slice 1)

Goal: prove the riskiest assumption — a model-generated document can run safely
and pleasantly inside the existing Android app.

Tasks:

1. Add a throwaway debug screen that loads a hard-coded HTML game into a WebView
   with `blockNetworkLoads=true`, `allowFileAccess=false`, no JS bridge, CSP.
2. Ask the existing model, three times, for: a tap game, a two-player turn
   game, a simple tracker. Measure latency, output size, invalid-output rate.
3. Try one deliberately malicious output (`fetch` to a remote host, `<iframe>`,
   huge payload) and confirm it is blocked/refused.
4. Check WebView rendering on the test phone (Samsung S926B) and one older
   device if available.

Exit criteria:

- 3/3 useful outputs under 256 KB;
- no network request leaves the WebView;
- the screen is playable with touch, no layout breakage;
- median generation latency is acceptable for a “Build” button (target < 20 s).

If the spike fails, stop and revisit the runtime (QuickJS/canvas) before
building product UI.

## 3. Architecture

```
core/spaces                       (new Gradle module, UI-free)
  Space.kt                        data class + serialization
  SpaceDraft.kt                   title + html returned by the generator
  SpaceStore.kt                   app-private files + index
  SpaceValidator.kt               pure validation, host-testable
  SpaceGenerator.kt               interface: suspend generate(prompt): SpaceDraft

feature/spaces                    (new feature module, Compose)
  SpacesRoute.kt                  navigation entry
  SpacesLibraryScreen.kt          cards: title, last played, create
  CreateSpaceSheet.kt             prompt + Build + progress/retry
  SpaceRunnerScreen.kt            WebView + native top bar
  SpacesViewModel.kt              StateFlow, generation/store calls

app
  navigation/HopaNavHost.kt       add Spaces + SpaceRunner routes
  feature/shell/HomeShell.kt      entry point (“Spaces”)
  di/AppContainer.kt              wire SpaceStore + model-backed generator
```

Dependency direction: `feature:spaces` → `core/spaces`; `app` wires both. The
generator implementation lives in `app` (it needs the model gateway), so
`core/spaces` does not depend on the app or on Android UI.

Data flow:

```
prompt → SpacesViewModel → SpaceGenerator (model)
       → SpaceValidator → SpaceStore.save → library
       → SpaceRunnerScreen(WebView)
```

## 4. Data model and storage

```kotlin
@Serializable
data class Space(
    val id: String,          // UUID
    val title: String,
    val prompt: String,
    val html: String,
    val createdAt: Long,
    val updatedAt: Long,
    val version: Int,
)
```

Storage (v1, no Room):

```
filesDir/spaces/
  index.json                 // list of SpaceMetadata
  <id>/space.json            // full Space
```

- Writes are atomic: write `space.json.tmp`, then rename.
- `index.json` is rebuilt from directories if missing/corrupt.
- Limits: 50 Spaces, 256 KB per Space, 10 MB total. Oldest non-favourite is
  evicted with a warning.
- No database migration in v1; Room is a later decision if querying grows.

## 5. Generation contract

System prompt requirements:

- output one fenced `html` block only, no prose;
- one self-contained document, inline CSS/JS, no external assets;
- mobile-first: viewport meta, large touch targets, safe-area padding;
- visible title, restart control, no fake money/booking/availability claims;
- no `iframe`, `object`, `embed`, external `src`/`href`, `fetch`, XHR,
  WebSocket, `import()` of remote URLs;
- keep under 200 KB; target 30–80 KB.

Parsing:

- take the first fenced `html` block; if absent, reject with a retry message;
- derive the title from the prompt (first 48 chars) for v1; a model-provided
  title is a later improvement;
- reject empty/oversized output before saving.

Validation (`SpaceValidator`, pure):

- starts with `<!doctype html>` or `<html`;
- size ≤ 256 KB;
- no `<iframe`, `<object`, `<embed`;
- no `http://` or `https://` inside `src=`/`href=` attributes;
- no `<script src=`;
- no obvious remote calls (`fetch(`, `XMLHttpRequest`, `WebSocket(`) — CSP also
  blocks them;
- injects a CSP meta tag if missing.

Invalid output is shown as “HOPA couldn’t build that — try again”, never
executed.

## 6. Runtime sandbox

WebView settings:

- `javaScriptEnabled = true`
- `domStorageEnabled = true`
- `allowFileAccess = false`
- `allowContentAccess = false`
- `blockNetworkLoads = true`
- `setSupportMultipleWindows(false)`
- `WebView.setWebContentsDebuggingEnabled(false)` in release

Client:

- `shouldInterceptRequest` returns an empty response for every `http(s)` URL;
- `shouldOverrideUrlLoading` blocks navigation away from the Space;
- no `addJavascriptInterface` in v1;
- load with `loadDataWithBaseURL("https://space.local/", html, "text/html",
  "utf-8", null)` so `localStorage` is scoped and network is still blocked.

CSP:

```
default-src 'none';
style-src 'unsafe-inline';
script-src 'unsafe-inline';
img-src data:;
```

The native top bar owns Back, Restart and “Edit”. The generated page cannot
exit, open HOPA, spend money or read device data.

## 7. UX flows

1. **Library** — empty state (“Describe a game or tool”), cards for saved
   Spaces, last played, create button.
2. **Create** — bottom sheet: prompt field, examples, Build. While generating:
   progress + “HOPA is building…”. On failure: error + retry; the prompt stays.
3. **Runner** — full-screen WebView, native top bar with Back, Restart, Edit.
   Keep screen awake only while the Space is open.
4. **Edit** — prompt prefilled with the original; “Rebuild” creates a new
   version (v1 can overwrite after confirmation; history is slice 2).
5. **Delete** — long-press/overflow, confirmation.

Entry point: a “Spaces” card in the HOPA home/launchpad. No new bottom tab in
v1.

## 8. Work breakdown

### Slice 0 — spike (2 days)

- Debug WebView screen.
- 3 generation trials + malicious-output test.
- Decision note in this file.

### Slice 1 — single-player builder (7–9 days)

| Task | Days |
|---|---:|
| `core/spaces`: model, serializer, validator, tests | 2 |
| `SpaceStore` + atomic index + tests | 1.5 |
| Model-backed `SpaceGenerator` + prompt + parsing | 1.5 |
| `SpacesViewModel` + library screen | 1.5 |
| Create sheet + generation states | 1 |
| Runner WebView + sandbox + top bar | 1.5 |
| Navigation + home entry + manual QA | 1 |

Acceptance:

- create a Space from a prompt, play it, reopen after process death;
- restart, edit, delete;
- no network request from a Space (verified with a test page);
- invalid output never crashes the app;
- unit tests for validator/store/parser; instrumentation smoke test for WebView;
- `ktlint`, structure check, build pass.

### Slice 2 — remix, history, export (4 days)

- version history (keep last 5 per Space);
- rebuild with a diff prompt; “duplicate”;
- export a static HTML file via the system share sheet;
- storage cap/eviction.
- Acceptance: export opens in a browser and behaves like the in-app version.

### Slice 3 — share links (4–5 days, needs a backend decision)

- read-only snapshot upload (signed URL or hosted HTML);
- link open in browser; no HOPA account required;
- revocation and expiry;
- content moderation/report path.
- Acceptance: a friend opens the link on a phone and plays without HOPA.

### Slice 4 — Space Party rooms (10–15 days)

- room service: create/join by 6-char code, TTL, host presence;
- WebSocket state sync, host-authoritative; reconnect;
- lobby UI, ready states, player list;
- same Space HTML on every phone, a tiny allow-listed bridge for state;
- abuse controls and rate limits.
- Acceptance: 2–4 phones join one room, play a turn-based game, host leaving
  ends or hands over the room cleanly.

### Slice 5 — safety and release (4–5 days)

- CSP/validator hardening, fuzz cases;
- storage and generation quotas;
- privacy policy and Play data-safety declarations;
- UGC reporting/blocking;
- crash-free and latency dashboards.
- Acceptance: security checklist signed off; release build passes review.

Total to a shippable single-player v1: **~9–11 dev-days** after the spike.
Full share + party version: **~30–40 dev-days** plus backend operations.

## 9. Test plan

- Unit: validator (malicious samples), store (corrupt index, atomic write),
  title/parse, quota eviction.
- Instrumentation: WebView loads a sample, blocks a remote image, survives
  rotation, `localStorage` persists.
- Manual prompt matrix: tap game, turn-based game, tracker, “make it 3D”,
  “add a second player”; record latency, size, failures.
- Security: page with `fetch`, `<iframe>`, `<img src=https://…>`, huge HTML,
  `window.open`; confirm no traffic and no navigation.
- Regression: process death, low storage, offline model, cancelled generation.

## 10. Risks and mitigations

| Risk | Mitigation |
|---|---|
| Model returns broken/oversized HTML | validator + retry + size cap; spike measures rate |
| Generated code exfiltrates data | no network, no bridge, CSP, intercept requests |
| WebView escape | keep WebView updated, no JS bridge, no file access |
| Prompt injection inside a Space | Space cannot call HOPA or read secrets |
| Generation cost/latency | cap output, cache prompts, show progress, allow cancel |
| Storage bloat | 50 Spaces / 10 MB cap, eviction |
| UGC policy/reporting | report/block path before share/party |
| Party sync complexity | host-authoritative, turn-based first, no realtime action games |

## 11. Decisions needed

1. Which model path: existing chat model, a dedicated code prompt, or local
   model? (Spike answers quality/latency.)
2. Storage: files first (recommended) or Room from day one?
3. Share links: signed snapshot vs. hosted Space (affects privacy and cost).
4. Party backend: existing HOPA backend vs. a small new room service.
5. Content policy: who can publish/share, and what is blocked.

## 12. Metrics

- create → first play conversion;
- generation success rate and p50/p95 latency;
- 7-day return to a Space;
- remix rate;
- crash-free sessions;
- share/party join success (later).
