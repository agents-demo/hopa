# Agoda — Live Replay Matrix (anchor_replay.py)

Live runs of `anchor_replay.py --app agoda` against `emulator-5554`
(Android SDK 36, `com.agoda.mobile.consumer` 14.45.0, device date
2026-12-02), one mission at a time, sequential. Each mission starts from a
reset app state; every action is derived from the anchor inputs
(`apps/agoda/rules.json` + `graph.json` built from `capture.xml`) — no
hard-coded coordinates except where the app's WebView is invisible to
uiautomator (see "Invisible controls" below). Threshold 20%.

## Runs (2026-12-02; the launch-clause rows 2026-12-03 on a cold boot)

| Mission | Result | Notes |
| --- | --- | --- |
| `List my hotel reservations` | **SUCCESS** at s12 (My Trips) | the account has no bookings; the empty list is the terminal |
| `Cancel the Maggie reservation` | **NEEDS_MODEL** at s12 | the anchors reach My Trips and abstain: the reservation cards and the cancel confirmation exist only with a live booking (see Limits) |
| `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026` | **SUCCESS** at s5 (results) | full search: form → destination typed → first suggestion → date picker (start day, end day, Confirm) → results |
| `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price` | **SUCCESS** at s5 (results) | additionally opens the sort sheet and taps the chosen criterion ("price" → "Lowest price") |
| `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026` | **NEEDS_MODEL** at s11 (payment page) | the anchors walk to the payment page and then abstain: entering credit-card details and submitting the booking are payment actions, so the step goes to the model (anchor → model → person) |
| `Open agoda and list my hotel reservations` | **SUCCESS** at s12 (My Trips) | a leading launch clause (`strip_app_prefix`) is stripped before matching: the rest of the prompt parses as the mission, and the driver launches the app itself |
| `Open agoda and list available hotels in Tel Aviv from 12/10/2026 to 12/12/2026` | **SUCCESS** at s5 (results) | launch clause + full search: form → destination typed → suggestion → date picker (start, end, Confirm) → results, 8 anchor-derived actions |

The launch-clause rows run on a cold-booted emulator (fresh install state): the
driver reset Agoda to home and dismissed the one-time promo dialog as usual.
`strip_app_prefix` ("open agoda and", "open agoda to", "open the agoda app
and", …) strips at most one leading clause before the mission patterns are
tried; a prompt whose remainder matches no pattern ("open agoda and play some
music") still falls to the model. The Kotlin port (`MissionParser`) has the
same semantics, shared cases in `spec/anchors/agoda/prompts.json` pin them on
both sides.

Every search/book run also passed the environment guards: the launch
coupon dialog ("No, thanks"), the periodic cusco promo overlays
(btn-close), the first-search tutorial ("Close tutorial" / the
price-display sheet) and an ANR dialog were all dismissed without changing
app behavior.

## How the state tree was captured

Each `<state>` in `capture.xml` is the full uiautomator DOM of one screen,
visited once; actions whose result is an already-recorded state are graph
edges to that state (the date picker's day taps are within-screen edits
modeled as s4 → s4a → s4b). Loop avoidance: the sorted results screen
(the results list with the criteria label on the Sort chip) is NOT a
separate runtime state — its only distinguishing element is a header node
the WebView exposes in some sessions and hides in others, so the sort
status lives in the plan history (`requires_typed: s6`) and s6 → s5
returns to the one results state.

## Invisible controls (documented exceptions)

- The destination search field renders inside a WebView and appears in the
  a11y tree only once it has focus: the driver taps its fixed overlay
  position (`find by point [540, 250]`) before typing (s3 → s3t).
- The results header (destination line + Filters/Price/Sort/Area chips) is
  not exposed in every session. The Sort-chip tap first tries the
  runtime-resolved text, then falls back to the fixed position
  ([636, 455]) of the collapsed-header layout.
- Day cells are `active-day` buttons whose month is the ancestor month
  grid ("December 2026"); off-screen months collapse to zero-area slivers
  and are never targeted. Dates must be within the months visible when the
  picker opens (Dec 2026 – Feb 2027 at capture); a farther date resolves
  to nothing and the run hands over to the model.

## Slow screens

The app's WebView pages (My Trips, results, details, guest/payment) render
their a11y content lazily — sometimes 10–90 s on the loaded emulator. The
graph gives these transitions a `wait_ms` polling budget; the driver polls
for the expected state and breaks early, so a settled device stays fast.
Under memory pressure right after a reboot the budget can still be
exceeded and the run fails with "actual state None"; re-running after the
device settles succeeds.

## Limits

- **Cancel flow**: the emulator account has no bookings. Creating a test
  booking was attempted with a test card (the user approved one booking),
  but the card was declined ("choose an alternative payment method"), so
  the reservation cards, the booking detail and the cancel confirmation
  are not capturable. The cancel mission is therefore covered up to the
  reservations list: the anchors route s1 → s12 and then abstain
  (NEEDS_MODEL), which is the designed anchor → model → person escalation.
  With a live booking on the account the flow would continue
  (card → manage/cancel → confirmation dialog, the confirmation marked
  `approval: true`).
- **Payment handoff**: the book mission ends on the payment page with
  NEEDS_MODEL (ASK_MODEL): the anchors never enter credit-card details or
  press BOOK NOW & PAY LATER! (payment-classified). The card form is
  captured but never filled by the anchors; the person or the model takes
  the payment step.
- **Sort verification**: the sorted list cannot always be told apart from
  the unsorted one on screen (header a11y variance); the engine relies on
  the plan history (the sort sheet ran) plus the `requires_typed: s6`
  finish gate.
- The occupancy picker and the filters sheet are captured (s13, s14) but
  no mission uses them yet.
- `input text` on this Android build takes only the first argument; the
  driver quotes the text into one argument (`shlex.quote`), so multi-word
  destinations type correctly.

## Offline checks

- `python -m unittest test_anchor_replay` — **86/86** (adds AgodaParseTests,
  AgodaStateTests and the launch-clause parse tests; PromptCases auto-covers
  `apps/agoda/prompts.json`).
- `python anchor_decisions_demo.py --app agoda --self-test` — **17/17**
  (43 cases produce their expected next state; rules/cases/graph
  cross-validated).
- `python anchor_report.py --app agoda [--verbose]` →
  `ANCHOR_REPORT.md` / `ANCHOR_REPORT_VERBOSE.md` (43 cases).
- Kotlin port: `gradlew :decision:test` — BUILD SUCCESSFUL;
  `AnchorFixturesTest` runs every catalog app's cases through the Kotlin
  engine (the agoda fixtures are registered in `AnchorCatalog.APPS` and
  mirrored to `spec/anchors/agoda/`). `:agent:test` (anchor policies)
  BUILD SUCCESSFUL.
