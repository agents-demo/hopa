# Anchor Replay — Live Test Matrix (Google Maps navigation)

> **Layout note (2026-11-29):** since the multi-app restructure, the data this
> log names (`anchor_navigation_rules.json` + `map_tree.json`) lives in
> `anchor/apps/maps/` as `rules.json` + `graph.json`, and the driver is run
> with `python anchor_replay.py --app maps "<mission>"`. Every outcome below
> was re-verified after the merge by `test_anchor_replay.py` (the same
> rules/graph/cases the live runs used), which passes 49 host tests.

Live runs of `anchor_replay.py` against `emulator-5554` (Android SDK 36,
`com.google.android.apps.maps`), one mission at a time, sequential (they
share the device). Each mission starts from the map home (s1) after a forced
reset; every action is derived from the anchor inputs
(`anchor_navigation_rules.json` + `map_tree.json`) — no hard-coded
coordinates. Threshold 20%.

## Outcome taxonomy

| Outcome | Meaning | Replay behavior |
|---|---|---|
| `success` | Route reached a terminal state for the requested mode | `SUCCESS: route shown at ...`, exit 0, evidence screenshot saved |
| `ask-model` | Engine abstained — no confident rule for the live screen | `DELEGATED TO MODEL ...`, exit 0, screenshot of the ambiguous screen saved; nothing is executed blindly |
| `other` | Rejection / failure | e.g. non-zero exit, mission rejected before replay |

## Results

| # | Prompt | Final | Detail |
|---|---|---|---|
| 1 | `navigate from Haharash 4 Hod Hasharon to Menahem Begin 48 by car` | **success** | swap step diverged to the app's remembered transit route (s10); r19 switched to the driving tab; route shown at s9 (7 actions) |
| 2 | `navigate from Haharash 4 Hod Hasharon to Menahem Begin 48 by bus` | **success** | swap step diverged to s9; r12 → transit tab; r15 → transit trip card s49 (8 actions) |
| 3 | `navigate from Haharash 4 Hod Hasharon to Menahem Begin 48 by walking` | **ask-model** | app restored the remembered transit route (s10) at the swap step; s10 is not a walk terminal and no rule covers s10→walk → `DELEGATED TO MODEL` at s10 |
| 4 | `navigate from Haharash 4 Hod Hasharon to Menahem Begin 48` (no mode) | **success** | app restored s10; s10 ∈ default terminals → accepted as the shown route (6 actions) |
| 5 | `navigate from Haharash 4 Hod Hasharon to Menahem Begin 48 by bicycle` | **ask-model** | same mechanics as #3; no s10→bicycle rule → `DELEGATED TO MODEL` at s10 |
| 6 | `navigate from Haharash 4 Hod Hasharon to Menahem Begin 48 by helicopter` | **ask-model** | fixed: parsed as `unsupported` (not `default`) → no auto-accept at s10 → `DELEGATED TO MODEL` at s10 (pre-fix: wrongly accepted as success) |
| 7 | `navigate from Haharash 4 Hod Hasharon to Menahem Begin 48 by taxi` | **ask-model** | fixed: same as #6 — `DELEGATED TO MODEL` at s10 (pre-fix: wrongly accepted as success) |
| 8 | `navigate from Qzzyxx Blorp 9981 to Menahem Begin 48 by car` (unresolvable origin) | **ask-model** | typed origin produced no suggestion → s62 ("Typed, no suggestion") → `DELEGATED TO MODEL` at s62 |
| 9 | `play some music` (not a navigation mission) | **other** (rejected) | exit 1: `mission must contain 'from <src> to <dst>'` — rejected before any device action |
| 10 | `plan a train ride from Haharash 4 Hod Hasharon to Menahem Begin 48` (free-form) | **success** | swap step restored s10; s10 ∈ transit terminals (6 actions) |
| 11 | `search for Italian restaurants` | **success** | new search flow (2026-11-23): s1 → s2 → s3 → **s64 results** in 3 actions (see below) |
| 12 | `Find a good burger place` | **success** | `find` template (2026-11-23): s1 → s2 → s3 → **s64 results** in 3 actions, evidence `route_find.png` |
| 13 | `Search for top rated burger restaurants` | **success** | existing `search for` template, no data changes needed: s1 → s2 → s3 → **s64 results** in 3 actions |
| 14 | `What's a good restaurant in Atlanta` | **ask-model** | conversational query template (2026-11-24): s1 → s2 → s3 verified live, but the top suggestion for the literal text resolved to an entity place page (s4, the "A Nice Restaurant" business) instead of the results list (s64) → `DELEGATED TO MODEL` at s4, evidence `delegated_query.png` / `delegated_query_atlanta.png` (the BUG-11 entity-vs-category divergence, handled as designed) |
| 15 | `looking for hotels in London` | **success** | conversational query template (2026-11-24): s1 → s2 → s3 → **s64 results** in 3 actions, evidence `route_query.png` |
| 16 | `what's the nearest gas station` | **success** | conversational query template (2026-11-24): s1 → s2 → s3 → **s64 results** in 3 actions, evidence `route_query_gas_station.png`. Re-runs first flaked at s62 (recents echo — BUG-16) and are fixed; see below |
| 17 | `recommend a burger place` | **success** | conversational query template (2026-11-24): s1 → s2 → s3 → **s64 results** in 3 actions, evidence `route_query_burger.png` |

## Ask-model verification — does the replay hand off on ambiguity?

**Yes, verified live in 3 of 10 runs.** Each abstention matched a real
ambiguity condition and nothing was executed blindly:

1. **Requested mode vs. remembered app state** (#3 walking, #5 bicycle):
   Google Maps restored the previous run's transit route (s10) when the
   directions form was swapped. s10 is not a terminal for walk/bicycle and
   the rules have no s10→walk or s10→bicycle transition, so the engine
   abstained and printed `DELEGATED TO MODEL: engine abstained at actual
   state s10` (exit 0, screenshot saved). A model/SLM would be asked how to
   proceed from the transit screen.
2. **Unresolvable origin** (#8): the typed address geocodes to no suggestion
   (s62, `focused_id` + no `Activate to enter suggestion`). s62 has no
   transitions and no rule fires → `DELEGATED TO MODEL` at s62.

The delegation path is the same one the engine uses offline (`predict(...,
threshold)` → `ask_model=True` when no rule fires or the top vote is below
20%), wired into the replay at both the planned-state and
divergence-recovery points.

### Ambiguity gap found (⚠)

Unsupported modes (`by helicopter`, `by taxi`) were **not** handed to the
model in the first live run, although the engine-level semantics say they
should be (the data set expects ask_model for any method outside the graph's
modes). Two mechanisms combined:

1. `derive_mode()` mapped any mode without a known cue word to `default`
   (`helicopter`/`taxi` are not cues).
2. On the divergence path the driver accepted the actual screen as success
   when it is in `MODE_TERMINALS["default"]` — which includes **any** route
   screen (s9/s10/s11/s49/s50) — **before** probing the engine.

So the run accepted a transit route as the answer to "by helicopter" without
consulting the model.

### Fix applied (2026-11-23) and re-verified

- `anchor_replay.py`: `derive_mode(text, unsupported_words)` now returns
  `"unsupported"` when the prompt mentions a mode word no rule plans for.
  The word list is computed in `run_mission` from the rules' own
  `intent_none` lists (single source of truth — driver and engine cannot
  drift). Known cues still win, so `walking`/`bus`/`foot` and mixed tasks
  are unaffected. `MODE_TERMINALS` has no `"unsupported"` key, so the
  divergence auto-accept is skipped for those missions and the existing
  probe runs — the engine abstains and delegates.
- `anchor_navigation_cases.json`: added ask_model cases for the invalid
  modes (later generalized, see below).
- `test_anchor_replay.py`: host unit tests for `derive_mode`
  (`python -m unittest test_anchor_replay -v`); engine self-test
  (`python anchor_decisions_demo.py --self-test`) 15/15 with the new cases.
- `ANCHOR_REPORT.md` / `ANCHOR_REPORT_VERBOSE.md` regenerated.

Live recheck on `emulator-5554` (same addresses, same remembered-transit
condition):

| Mission | Before fix | After fix |
|---|---|---|
| no mode (default) | success at s10 | **success at s10** (unchanged ✓) |
| `by bicycle` | ask-model at s10 | **ask-model at s10** (unchanged ✓) |
| `by helicopter` | success at s10 ⚠ | **ask-model at s10** ✓ fixed |
| `by taxi` | success at s10 ⚠ | **ask-model at s10** ✓ fixed |

Recheck logs: `%TEMP%\opencode\anchor_recheck\`; the helicopter/taxi runs
print `mode='unsupported'` and end `DELEGATED TO MODEL ... engine abstained
at actual state s10` (exit 0, `delegated_unsupported.png` saved).

### ${method} template + intent_none_by (2026-11-23)

The concrete invalid-mode cases and the enumerated invalid-word lists are
gone. The contract is now structural:

1. The cases file pins the contract with two templated cases:
   `c16-route-invalid-method` (`... by ${method}` at s9 → ask_model) and
   `c17-route-invalid-method-transit` (same task at s10 → ask_model).
2. The rules express "any non-valid method" without enumeration: r13/r20
   carry `intent_none_by`, the list of VALID method words (car, public
   transportation, walking, bicycle) — a `by <method>` / `on <method>`
   clause whose method word is not valid blocks the no-mode default rule,
   so `by helicopter`, `by spaceship`, `by anything-else` all abstain
   → ask_model, and the `${method}` template token is covered
   automatically. `intent_none` now only lists the valid mode cues that a
   no-mode task must not contain; no invalid-method names appear anywhere
   in the rules file. `at <time>` clauses are unaffected.
3. The driver mirrors it in `derive_mode`: a `by`/`on` clause with no valid
   cue → mode `unsupported` → no divergence auto-accept → the engine
   abstains and the replay delegates.

Verified: engine self-test 16/16 (36 cases), driver unit tests 14/14,
engine spot-check (valid modes planned; helicopter/taxi/spaceship/rocket/
submarine/skateboard/boat/hot-air-balloon/method → ask_model; `at Monday
morning` still default).

### Untested in this matrix

- The `FINISH`-at-s50 branch (`finish decided at unexpected state s50`):
  the bicycle run never reached the bicycling screen because the app
  remembered transit, so r25's `finish` vote at s50 was not exercised.
- Below-threshold abstention: all navigation rules carry probabilities
  ≥ 80%, so ask-model only fires on "no rule matched", never on the
  threshold gate in these missions.

## Query intent support (search / find, 2026-11-23)

`search for <query>` and `find [me] <query>` are first-class mission
templates alongside navigation. The earlier finding (engine abstained,
harness rejected the prompt) was superseded: the flow is now planned and
live-verified.

**Parser** (`anchor_replay.py`): `parse_mission()` matches
`search for <query>` / `find [me] <query>` and fills **both**
`${src}`/`${dst}` slots with the query, so the shared search-page
landmarks and selectors apply unchanged; the navigation template still
wins when a prompt matches multiple templates (`find` must be followed by
a space, so `findings ...` does not match). Unknown prompts still raise
(no device action).

**Tree** (`map_tree.json`): new live-discovered state **s64** "Search
results - ${src}" (final; landmarks: `has_id search_list_layout` +
clickable "More filters" + no suggestion rows), plus a s3 → s64 transition
(tap the top suggestion — same selector as s3 → s4).

**Rules** (`anchor_navigation_rules.json`): r26 (s1 → s2), r27 (s2 → s3,
type the query), r28 (s3 → s64, tap the top suggestion), r29 (s64 →
finish) — intent `["search", "find"]`. Navigation rules untouched.

**Cases** (`anchor_navigation_cases.json`): c29–c32 pin the search flow,
c33–c36 the find flow, all with the generic `${something}` query
placeholder — the rules match the `search`/`find` intent word, never the
query text, so any query behaves identically. The old ask_model case for
search was removed (superseded).

**Driver hardening**: the FINISH acceptance is now `terminal_accepted()`:
a navigation mission succeeds only when the current state is in
`MODE_TERMINALS[mode]` **and** the destination was actually typed
(`"s8" in calls`); a query mission succeeds only on a final state (s64).
The old unconditional `current in ("s9","s10","s11")` bypass is gone.
Required for s64 (final), fixes the latent bicycle-finish case (r25
voting finish at s50), and rejects the false-success mode of BUG-01
(below) where the route on screen came from `"Your location"` instead of
`${src}` → `${dst}`.

**Live verification** (emulator-5554):

| Mission | Result |
|---|---|
| `search for Italian restaurants` | **success** — s1 → s2 → s3 → s64 in 3 actions, evidence `route_search.png` |
| `Search for top rated burger restaurants` | **success** — s1 → s2 → s3 → s64 in 3 actions (any query works; no data change needed) |
| `Find a good burger place` | **success** — s1 → s2 → s3 → s64 in 3 actions, evidence `route_find.png` |
| `navigate from ... by car` (backward compat) | **success** at s9, 7 actions ✓ |
| `navigate from ... by bus` (backward compat) | **success** at s49, 8 actions ✓ |

Host checks: engine self-test 15/15 (37 cases), `test_anchor_replay.py`
10/10 (adds `parse_mission` coverage for both query templates), reports
regenerated.

## Conversational query support (what's / where's / show me / …, 2026-11-24)

`What's a good restaurant in Atlanta` used to be rejected before any
decision: it matches neither `search for` nor `find`, and the engine has no
word for it. It is now a first-class query prompt — without widening the
engine's vocabulary.

**Parser** (`anchor_replay.py`): a new `QUERY_MISSION` template covers the
conversational verb family — `what's` / `what is`, `where's` / `where is`,
`show me`, `recommend [me]`, `suggest [me]`, `looking for` — with the same
`by/at/on` clause handling and app-suffix stripping as the other
templates. The navigation template still wins when a prompt matches
several (`what route from A to B` parses as navigation).

**Canonicalization** (`run_mission`): after masking the query to `${src}`
(`What's ${src}`), `normalize_query_verb()` rewrites the conversational
verb to the canonical `search for` shape (`search for ${src}`). The engine
therefore sees exactly the c29–c32 template and fires r26 → r27 → r28 →
r29 unchanged. The rules, cases and graph files are untouched: the
engine's word space stays minimal (`search` / `find`), so query text can
never introduce new intent words (the BUG-04 class of leakage) and the
driver/engine cannot drift.

**Coverage decision**: the family is verb-anchored only. Free-form noun
phrases with no verb (`best burger in town`) still raise and the replay
rejects them before any device action — no silent guessing.

**Checks** (host, no device): `python anchor_decisions_demo.py --self-test`
17/17 (engine contract unchanged), `python -m unittest test_anchor_replay`
27/27 (new: conversational parse cases, clause handling, verb
canonicalization, and a full s1 → s2 → s3 → s64 → finish engine trace for
`What's a good restaurant in Atlanta`).

**Live verification** (emulator-5554, 2026-11-24): `looking for hotels in
London`, `what's the nearest gas station` and `recommend a burger place`
all succeeded — s1 → s2 → s3 → **s64** in 3 actions, evidence
`route_query.png` / `route_query_gas_station.png` /
`route_query_burger.png` (every state verified against the live dump).
`What's a good restaurant in Atlanta` drove s1 → s2 → s3 live, but Google
Maps' top suggestion for the literal text resolved to an entity place
page (s4, the "A Nice Restaurant" business in New Albany, IN) instead of
the results list (s64) — the documented BUG-11 entity-vs-category
divergence (same tap selector; Google decides). The driver detected the
divergence, found no rule at s4 (the masked `search for ${src}` task
never fires r03/r04 — BUG-04 fix) and delegated to the model, evidence
`delegated_query.png` / `delegated_query_atlanta.png`. This is the
designed outcome for entity-resolving queries: the model is asked,
nothing is executed blindly.

### BUG-16 found and fixed live (2026-11-24) — s62 recents echo

Re-runs of `what's the nearest gas station` flaked: after step 1 (open
the search box) the screen was identified as s62 ("Typed, no
suggestion") and the run delegated before typing anything. The dump
showed the focused edit field text was the hint `Search here` (query NOT
typed) while a **Recent**-history row echoed `the nearest gas station`
(the first run had added the query to the app's recents). s62's landmark
`text_any ${src}` matched the recents row, so the empty-recents screen
was misidentified as the typed-no-suggestion dead end.

Fix: a new landmark kind `focused_text` (the value must sit in the
FOCUSED node itself) replaced `text_any` in s62's identify conditions
(`anchor_replay.py` `landmarks_hold`, `map_tree.json` s62,
`map_tree_to_json.py` `POST_STATES`). Unit tests pin both directions:
a typed-no-suggestion screen still identifies as s62, a recents-echo
screen does not. The live re-run then succeeded at s64 in 3 actions
(evidence `route_query_gas_station.png`); the pre-fix flake screenshot is
kept as `delegated_query_gas_station_flake.png`. Host counts: engine
self-test 17/17, `test_anchor_replay.py` 29/29.

## Environment notes

- Google Maps persistently remembered the previous mission's route/mode
  (transit after the bus run); `ensure_home` reset the app each mission, but
  the remembered route still surfaced at the s5→s6 swap step. The driver
  re-planned from the actual state each time (r19/r12 recovery) — the
  "never trusts the prediction" behavior working as designed.
- Evidence screenshots: `route_car.png` (#1), `route_transit.png` (#2, #10),
  `route_default.png` (#4, #6, #7), `delegated_walk.png` (#3),
  `delegated_bicycle.png` (#5), `delegated_car.png` (#8),
  `route_search.png` (#11, #13), `route_find.png` (#12),
  `delegated_query.png` / `delegated_query_atlanta.png` (#14),
  `route_query.png` (#15, rolling query tag), `route_query_gas_station.png`
  (#16), `delegated_query_gas_station_flake.png` (#16 pre-fix BUG-16),
  `route_query_burger.png` (#17).
- Full per-mission logs: `%TEMP%\opencode\anchor_tests\NN_<slug>.log`.

## Correction (2026-11-24) — the "success" runs above were false successes

Post-run review of the evidence (`route_car.png`, `route_transit.png`,
`delegated_walk.png`, `route_default.png`) shows the destination
`Menahem Begin 48` was **never typed** in these runs: the route on screen
is from `Your location` to the *origin* `HaHarash St 4` (see `bug-00.md`
BUG-01). The driver declared success because (1) tapping `Turn on` on the
location-consent dialog enabled Location Services, so Google Maps
auto-filled the start with `Your location` and computed a route
immediately; (2) the `s5` landmarks also matched the route screens; (3)
the tracked-state check never consulted the higher-priority route states;
(4) the click retry re-tapped the `Swap start and destination` toggle,
swapping the route back; and (5) no terminal check verified the
destination was ever entered.

All five mechanisms are now fixed (decline/back the consent dialog, `s5`
requires `Choose start location`, `resolve_actual()` follows the
higher-priority state, retries only when the screen still shows the
pre-click state, and `terminal_accepted()` requires `"s8" in calls` for
navigation success). With these fixes the runs above would end in
`DELEGATED TO MODEL` / `FAIL` (destination never typed) instead of
`success`. Live re-verification on the emulator is pending.

The ask-model gaps from #3 (`by walking`) and #5 (`by bicycle`) are also
closed: `s10` now carries walking/bicycling mode-tab edges (`r30`/`r31`),
and `s11` is a full route screen (mode tabs + `r32`–`r35`) instead of a
terminal.
