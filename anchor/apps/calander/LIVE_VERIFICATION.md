# Google Calendar — Live Replay Matrix (anchor_replay.py)

Live runs of `anchor_replay.py --app calander` against `emulator-5554`
(Android SDK 36, `com.google.android.calendar` 2026.44.0-1016863050-release,
device date 2026-11-29, a Sunday), one mission at a time, sequential. Each
mission starts from a reset app state; every action is derived from the
anchor inputs (`apps/calander/rules.json` + `graph.json` built from
`capture.xml`) — no hard-coded coordinates. Threshold 20%.

The app auto-updated from 2025.08.1 to 2026.44.0 during the capture session
(Play Store, 2026-11-29 15:24 UTC); everything in this folder is the new UI.
The new build (a) restores the last-used view after `force-stop` and
(b) exits to the launcher on BACK from a content view, so `ensure_home`
uses the app-driven `home_via` path (drawer → Month view → Jump to Today)
instead of the legacy force-stop loop. Month paging needs a slow drag
(~1000 ms; a fast swipe does nothing); day/week paging uses a 400 ms swipe.
The week view's header suffix flips between "Open Day View" and "Open
Schedule View" across sessions, so the identify conditions anchor only on
the date prefix (suffix-agnostic). Date-dependent conditions are
`${...}` templates the driver computes from the device date
(`app.json date_vars`).

## The 13 prompts

| # | Prompt | Steps (states) | Result | Evidence |
|---|---|---|---|---|
| 1 | Show me the second week of next month | s1 → s3 | **success** | `cal_month.png` |
| 2 | Show me the fourth week of next month | s1 → s3 | **success** | `cal_month.png` |
| 3 | Show me the first week of next month | s1 → s3 | **success** | `cal_month.png` |
| 4 | Do I have any events today? | s1 → s2 → s4 | **success** | `cal_today.png` |
| 5 | What's on my calendar today? | s1 → s2 → s4 | **success** | `cal_today.png` |
| 6 | Do I have any events tomorrow? | s1 → s2 → s4 → s5 | **success** | `cal_tomorrow.png` |
| 7 | What's on my calendar tomorrow? | s1 → s2 → s4 → s5 | **success** | `cal_tomorrow.png` |
| 8 | Open calendar and show me the third week of next month | s1 → s3 | **success** | `cal_month.png` |
| 9 | Do I have any events this weekend? | s1 → s2 → s7 | **success** | `cal_weekend.png` |
| 10 | Show me events next week | s1 → s2 → s7 → s8 | **success** | `cal_week.png` |
| 11 | When is my next appointment? | s1 → s2 → s6 | **success** | `cal_appointment.png` |
| 12 | When is my next meeting? | s1 → s2 → s6 | **success** | `cal_meeting.png` |
| 13 | Show me this week's events? | s1 → s2 → s7 | **success** | `cal_week.png` |

Every step printed `verified: actual state matches predicted <state>`: the
driver re-read the screen after each action and identified the predicted
state from the live dump before planning the next one.

## Semantics notes (honest scope)

- **"Nth week of next month"**: the month grid shows every week of the
  month at once (6 rows on this 1080x2400 screen), so all four prompts
  resolve to the next-month grid (s3); the week number is parsed into the
  mission variables and printed as an out-of-scope note, but does not
  change the plan. Documented in `app.json` (`out_of_scope_vars`) and the
  graph meta.
- **"this weekend"**: resolves to the current week view (s7), where the
  weekend columns (Sat + Sun) are on screen. The calendar's weeks run
  Sunday–Saturday, so no single week view spans an entire weekend; on the
  capture date (Sunday) the visible weekend is today + next Saturday.
  A model/SLM reads the columns from this screen.
- **"next appointment/meeting"**: both resolve to the Schedule (agenda)
  view (s6), the list that is ordered by what comes next; the model reads
  the top entries. The app's free-text search ("meeting") exists but is not
  the right tool: an event titled "1:1 with Dana" has no "meeting" in its
  name, so search would miss it.
- **Back behavior**: BACK exits the app from a content view and returns to
  the previous screen from search/settings/event details; the graph records
  BACK edges only where that is true (s9/s10/s12/s13).

## Reset-path verification

- The matrix above started each mission from a different leftover screen
  (month next / week next / schedule / …); `home_via` reset every one to
  s1 via drawer → Month view → Jump to Today.
- A dedicated run started from the **search screen** (back_states): the
  driver pressed BACK, then drawer → Month view → Jump to Today, and the
  mission (`Show me this week's events?`) still succeeded (log:
  `cal_run14`, `%TEMP%\opencode\`).
- The one-time "Add birthdays" promo card (first day-view open) is
  dismissed by the environment-modal handler ("Not now" button), which was
  exercised live during capture.

## Host verification (no device)

- `python -m unittest test_anchor_replay` — **60/60** (adds DateContextTests,
  CalendarParseTests, CalendarStateTests; PromptCases auto-covers
  `apps/calander/prompts.json`).
- `python anchor_decisions_demo.py --app calander --self-test` — **17/17**
  (all 38 cases produce their expected next state; rules/cases/graph
  cross-validated).
- `python anchor_report.py --app calander` → `ANCHOR_REPORT.md` /
  `ANCHOR_REPORT_VERBOSE.md` (38 cases).
- Kotlin port: `gradlew :decision:test` — BUILD SUCCESSFUL;
  `AnchorFixturesTest` runs every catalog app's cases through the Kotlin
  engine (the calendar fixtures are registered in `AnchorCatalog.APPS` and
  mirrored to `spec/anchors/calander/`).

## Known limits

- The graph is captured against the device date 2026-11-29; replay on
  another date works via the date_vars templates, but the account's event
  data (Hanukkah holidays, the Dec 25 Christmas chip) will differ per
  account/date. The rules never depend on event titles.
- s11/s12 (a day with an all-day event / event details) are captured for
  completeness; no prompt uses them, and the s11 identify is
  capture-date-stamped.
- The schedule identify requires the next month's section header
  ("December 2026" at capture): true whenever the agenda has events in the
  next month (this account does); an empty agenda would fall back to the
  signature match, which is documented in the graph meta.
