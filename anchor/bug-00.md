# Anchor Folder Code Review — Design and Implementation Faults (`bug-00`)

- **Date:** 2026-11-24
- **Scope:** `anchor/` (`anchor_decisions_demo.py`, `anchor_replay.py`, `anchor_report.py`, `map_tree_to_json.py`, `test_anchor_replay.py`, `anchor_navigation_rules.json`, `anchor_navigation_cases.json`, `map_tree.json`, `ANCHOR_REPORT.md`, `ANCHOR_REPLAY_TESTS.md`)

---

## Summary Table

| ID | Severity | Category | Title | Primary Location(s) |
|---|---|---|---|---|
| **BUG-01** | Critical | Replay / State ID / Rules | Live navigation replay silently skips `${dst}` and routes from `"Your location"` to `${src}` | `anchor_replay.py`, `map_tree_to_json.py`, `evidence/*.png` |
| **BUG-02** | Critical | Build / Data Pipeline | Generator drift: running `map_tree_to_json.py` deletes `s64` and breaks `validate_data()` | `map_tree_to_json.py`, `map_tree.json` |
| **BUG-03** | Critical | State Identification | Empty `resource_ids` in `signature_ratio()` return `1.0` (100%), breaking `identify()` fallback | `anchor_replay.py:183-189, 230-245` |
| **BUG-04** | Critical | Rule Engine / NLP Design | Unscoped bag-of-words matching allows street/place names (`"Drive"`, `"Walk"`, `"Bus"`, `"on"`) to hijack mode & intent | `anchor_decisions_demo.py:130-154`, `anchor_replay.py:331-359`, `anchor_navigation_rules.json` |
| **BUG-05** | High | Security / ADB Execution | Shell command injection and crash on apostrophes (`"McDonald's"`, `"Macy's"`) in `adb shell input text` | `anchor_replay.py:320-323` |
| **BUG-06** | High | Rule Completeness | `"by metro"` and `"by transportation"` transition `s9 -> s10` and then fail (`ASK MODEL`) at `s10` | `anchor_navigation_rules.json:198-238` |
| **BUG-07** | High | Graph & Rule Symmetry | Asymmetric/missing mode-tab transitions and rules across `s9`, `s10`, `s11`, `s50` (and dead rule `r16`) | `map_tree_to_json.py:96-121`, `anchor_navigation_rules.json` |
| **BUG-08** | High | Mission Parser / Semantics | Contradictory handling of `"on ..."` clauses (`"on Maps"` suffix and `"on Monday"` time clauses) | `anchor_replay.py:52-58, 354-386`, `anchor_decisions_demo.py:144-154` |
| **BUG-09** | High | Replay Verification | Hardcoded `current in ("s9", "s10", "s11")` short-circuits `MODE_TERMINALS` verification on `FINISH` | `anchor_replay.py:429-439` |
| **BUG-10** | Medium | Engine Design | `predict()` ignores `normalized` distribution and silently breaks exact ties by JSON file order | `anchor_decisions_demo.py:202-224` |
| **BUG-11** | Medium | Graph Modeling | `s3 -> s4` and `s3 -> s64` duplicate the exact same UI action (`click` top suggestion) for different UI outcomes | `map_tree.json:190-217`, `anchor_navigation_rules.json:26-34, 270-278` |
| **BUG-12** | Medium | Replay Execution | Unimplemented `swipe`/`drag` operations in `execute()` and unchecked `None` from `center(bounds)` | `anchor_replay.py:153-159, 260, 269, 305-328` |
| **BUG-13** | Medium | Data Validation | `validate_data()` never verifies that a rule's `progress_value -> decision` edge exists in `graph` | `anchor_decisions_demo.py:467-495` |
| **BUG-14** | Low | Report Generator | `anchor_report.py` mislabels deterministic states (`s2`, `s64`) as `"mode-dependent"` and omits `set_text` payloads | `anchor_report.py:32-44, 119-124`, `ANCHOR_REPORT.md` |
| **BUG-15** | Low | Schema & Loaders | Dropped case `id`s, unvalidated duplicate state/rule IDs, sequential `${src}`/`${dst}` replacement, redundant `r11` | `anchor_decisions_demo.py:270-464`, `anchor_replay.py:165, 197, 321` |
| **BUG-16** | High | State Identification | s62 `text_any` matches a recents row echoing the query under an empty search box → query mission abstains before typing anything | `map_tree.json` (s62), `anchor_replay.py` (`landmarks_hold`), `map_tree_to_json.py` (`POST_STATES`) |

---

## Verification & Resolution (2026-11-24)

Every claim was checked against the code/data and reproduced where possible.
All 16 bugs are **confirmed**; fixes are applied as follows:

| ID | Verdict | Fix applied |
|---|---|---|
| **BUG-01** | Confirmed (code paths + `map_tree.xml` landmarks; the evidence PNGs themselves could not be re-read by this agent — no image input) | `dismiss_environment_modals()` now declines/backs out of the location-consent dialog instead of tapping `Turn on`; `IDENTIFY["s5"]` requires `Choose start location`; new `resolve_actual()` follows a strictly higher-priority state instead of short-circuiting on the tracked state; the click retry re-taps only when the screen still shows the pre-click state; new `terminal_accepted()` gate requires the destination typed (`"s8" in calls`) for navigation success and a final state for queries |
| **BUG-02** | Confirmed (regeneration produced 63 states / 65 transitions and deleted `s64`) | `s64` added to `POST_STATES`, `s3 → s64` to `POST_TRANSITIONS`, meta strings updated; `seen_as_target` now records post-TRANSFORM targets. `python map_tree_to_json.py` is now idempotent over the committed `map_tree.json` |
| **BUG-03** | Confirmed (`identify()` on a bare dump returned `s62`) | `signature_ratio()` returns `0.0` for empty signatures and uses Jaccard similarity; `s1` gained explicit `identify` landmarks (priority 10) |
| **BUG-04** | Confirmed (all four reproductions) | `derive_mode()` checks the explicit `by/on` clause first and masks address spans; `run_mission()` feeds the engine a masked task (`${src}`/`${dst}`) so street/place names can no longer hijack intent or mode |
| **BUG-05** | Confirmed | `set_text` is passed through `shlex.quote()` (single shell argument, spaces preserved); `set_text` transitions now resolve their `find` selector before typing |
| **BUG-06** | Confirmed (`by metro` → `ASK MODEL` at `s10`) | `"metro"` and `"transportation"` added to `r14-mode-question` and `r15-transit-card`; `by metro` now reaches `s49` |
| **BUG-07** | Confirmed (asymmetric graph + dead `r16`) | Symmetric mode-tab edges: `s10→s11/s50`, `s11→s9/s10/s50` (live-discovered), `s11` no longer `final`; rules `r30`–`r36` complete the switch matrix incl. no-mode defaults at `s11`/`s50`; `r16` is reachable again; cases `c37`–`c43` pin the new rules |
| **BUG-08** | Confirmed (contradictory `on` semantics, incl. unit test that asserted the bug) | Trailing `on/in [Google] Maps` suffix stripped in `parse_mission()`; `on <day/time>` clauses are time constraints (`derive_mode` → `default`, engine task rewritten to `at <time>` so `intent_none_by` does not cancel the no-mode rule); `on foot` still a method; `on <unknown>` still unsupported |
| **BUG-09** | Confirmed | The unconditional `current in ("s9","s10","s11")` bypass is removed; FINISH acceptance = `terminal_accepted()` (mode terminal **and** destination typed for navigation, final state for queries) |
| **BUG-10** | Confirmed (exact tie broke to `s9` by rule order) | `predict()` abstains (`ask_model=True`) when two different decisions tie at the top raw vote; self-test `test_exact_tie_abstains` added |
| **BUG-11** | Confirmed (identical selectors; replay harm mitigated) | The duplicate `s3 → s4` / `s3 → s64` selector is inherent to Google Maps (same tap, entity vs category query); the driver no longer blind-retries it (BUG-01 retry fix) and the masked query task no longer fires `r03`/`r04` on query words (BUG-04 fix), so the divergence now delegates to the model instead of opening the directions form. Documented in `POST_TRANSITIONS` |
| **BUG-12** | Confirmed (`s26→s29` drag and `s51→s54/s51→s56` swipes exist in the graph; `execute()` aborted on them; `center()` could return `None`) | `execute()` implements `swipe`/`drag` via `input swipe` with the stored `move.delta`; all `center()` callers guard `None` |
| **BUG-13** | Confirmed (bogus `s2 → s9` rule passed `validate_data`) | `validate_data()` rejects `last_call` rules whose decision is not an outgoing transition of their progress state |
| **BUG-14** | Confirmed (`s2`/`s64` mislabeled in the report; `set_text` payloads hidden) | Outcome is deterministic only when every case at the state chose the same non-abstaining outcome; `action_for()` shows `find` **and** `type '${src}'/'${dst}'`; reports regenerated (`s2 → s3`, `s64 → finish`) |
| **BUG-15** | Confirmed | `DecisionCase.case_id` retained (`load_cases` requires `id`); `load_rules` requires unique non-empty rule ids; `load_graph` rejects duplicate state ids; `fill_template()` substitutes `${src}`/`${dst}` in one pass; redundant `r11-mode-walk-bigram` removed (its bigram always implies `r10`'s word match) |
| **BUG-16** | Confirmed live (2026-11-24): re-runs of `what's the nearest gas station` delegated at s62 after the first run put the query into the app's recents; the dump showed the focused edit field text = "Search here" (hint) while a recents ROW echoed `the nearest gas station` — `text_any` matched the row | New `focused_text` landmark kind (the value must sit in the FOCUSED node); s62 now uses it instead of `text_any`; unit tests pin both directions (typed-no-suggestion still s62, recents-echo not s62); live re-run succeeded (s64 in 3 actions) |

Residual items outside this fix round (documented, not silently dropped):

- **Live re-verification**: the fixes above are host-verified (engine self-test, driver unit tests, regenerated reports). The emulator was not driven in this session; `ANCHOR_REPLAY_TESTS.md` now carries a correction note for the historical runs that BUG-01 shows were false successes.
- **Live re-verification (query flows, 2026-11-24)**: the emulator was relaunched later the same day and the query flow was driven live: `Search for hotels in London`, `looking for hotels in London`, `what's the nearest gas station` (after the BUG-16 fix) and `recommend a burger place` all succeeded at s64 in 3 actions; `What's a good restaurant in Atlanta` delegated at s4 (BUG-11 entity divergence, as designed). Navigation re-verification is still pending.
- **BUG-11's graph duplication** stays (it models reality); the driver response to it is now delegation instead of a blind retry.
- **BUG-12's gesture physics** (`swipe` duration) is a reasonable default, not device-verified.

---

## 1. Critical Faults

### BUG-01: Live Navigation Replay Silently Skips the Destination (`${dst}`) and Routes from `"Your location"` to `${src}`
- **Locations:**
  - `anchor_replay.py:248-265` (`dismiss_environment_modals`)
  - `anchor_replay.py:400-404, 469-526` (state verification, click retry, divergence auto-accept)
  - `map_tree_to_json.py:49-70` (`IDENTIFY["s5"]`, `IDENTIFY["s9".."s50"]`)
  - `evidence/route_car.png`, `evidence/route_transit.png`, `evidence/delegated_walk.png`
- **Observation / Evidence:**
  In `ANCHOR_REPLAY_TESTS.md` (#1 `route_car.png`, #3 `delegated_walk.png`, #10 `route_transit.png`), the mission prompt was:
  `navigate from Haharash 4 Hod Hasharon to Menahem Begin 48 by ...`
  Inspecting `evidence/route_car.png`, `evidence/route_transit.png`, and `evidence/delegated_walk.png` shows that **the destination `Menahem Begin 48` (`${dst}`) was never typed into Google Maps**. Instead, the route shown on screen is from **`Your location`** to **`HaHarash St 4`** (`${src}`), and `anchor_replay.py` exited with `SUCCESS`.
  *(Note: `evidence/route_default.png` is also corrupted/overwritten — it displays an `"italian restaurant"` search results screen rather than a default navigation route.)*
- **Root Cause (5 interacting design and implementation bugs):**
  1. **Modal dismissal mutates device state:** `dismiss_environment_modals()` (`anchor_replay.py:254-265`) taps `"Turn on"` on the Google Play Services location-consent dialog instead of dismissing it (`"No thanks"`). Once Location Services is enabled, tapping `"Directions to HaHarash St 4"` (`s4 -> s5`) no longer opens an empty start field (`"Choose start location"` as captured in `map_tree.xml`). Instead, Google Maps auto-fills Start = `"Your location"` and immediately computes a route from `"Your location"` to `${src}` (`s9`/`s10`).
  2. **Under-specified `s5` landmarks:** `IDENTIFY["s5"]` (`map_tree_to_json.py:49-51`) only checks:
     ```python
     "s5": {"priority": 70, "conditions": [
         {"kind": "desc", "value": "Swap start and destination"},
         {"kind": "none_text", "value": "Choose destination"}]},
     ```
     It omits `{"kind": "text", "value": "Choose start location"}`. On the route preview screens (`s9`, `s10`, `s11`, `s50`), `"Swap start and destination"` is present and `"Choose destination"` is absent — so `s5.identify` evaluates to `True` on every route screen.
  3. **Confirmation bias in state identification:** In `anchor_replay.py:400-404` and `469-473`, the driver checks whether the *expected/tracked* state's landmarks hold **before** calling priority-ordered `identify()`:
     ```python
     expected = graph.states[nxt]
     actual_next = nxt
     if not (expected.identify
             and landmarks_hold(expected.identify, nodes, src, dst)):
         actual_next = identify(nodes, graph, src, dst)
     ```
     Because `s5.identify` (priority 70) holds on the route screen, `identify()` is never called, and `s5` shadows `s9`/`s10` (priority 90). The driver falsely concludes it is at `s5`.
  4. **Blind click-retry on a non-idempotent toggle button:** At step `s5 -> s6`, the driver taps `"Swap start and destination"` (`anchor_replay.py:453`), which swaps the route to `HaHarash St 4 -> Your location`. It then checks if `s6.identify` (`text == "Choose destination"`) holds. Because the destination is `"Your location"` (not empty), `s6.identify` fails. The click-retry block (`anchor_replay.py:485-504`) then **taps `"Swap start and destination"` a second time**, swapping the route *back* to `Your location -> HaHarash St 4`!
  5. **No endpoint or progress verification at terminal route states:** After the retry fails to reach `s6`, `identify()` returns `s10` (or `s9`). Neither `s9`/`s10`/`s11`/`s50` landmarks nor the rules (`progress_kind: "last_call"`) check that `${src}` and `${dst}` are the active endpoints or that `s8` (destination typed) is in `calls`. The divergence handler (`anchor_replay.py:518-548`) accepts `s10`/`s9`, switches the mode tab if needed, and declares `SUCCESS`.
- **Recommended Fix:**
  - Dismiss the location dialog with decline/back or handle auto-filled `"Your location"` as an explicit state where clicking `"Your location"` replaces the start field with `${src}`.
  - Add `{"kind": "text", "value": "Choose start location"}` to `s5.identify`.
  - Always run priority-ordered `identify()` rather than short-circuiting on lower-priority `expected.identify`.
  - Do not blindly re-click non-idempotent toggle buttons (`Swap start and destination`) when the screen has already transitioned away from the pre-click state.
  - Require route terminal states (`s9`, `s10`, `s11`, `s50`) or terminal rules to verify that `${dst}` was actually entered (`history_has: "s8"` or endpoint text landmarks).

---

### BUG-02: Generator Drift — Running `map_tree_to_json.py` Destroys `s64` and Breaks the Engine
- **Locations:**
  - `map_tree_to_json.py:96-160, 347-348, 379-386`
  - `map_tree.json:10-11, 204-216, 3088-3137`
- **Fault:**
  1. `map_tree.json` claims `"generated_from": "map_tree.xml"`, and `map_tree_to_json.py` is documented as the converter that produces `map_tree.json`. However, when the `search`/`find` flow (`s64`: `"Search results - ${src}"` and the `s3 -> s64` transition) was added on 2026-11-23, `map_tree.json` was hand-edited without updating `POST_STATES`, `POST_TRANSITIONS`, or `meta` in `map_tree_to_json.py`.
  2. Running `python map_tree_to_json.py` overwrites `map_tree.json` with 63 states and 65 transitions (deleting `s64` and `s3 -> s64`), which immediately breaks `anchor_decisions_demo.py` (`validate_data()` raises `ValueError` on `r28-search-results`, `r29-search-arrived`, and cases `c31`, `c32`, `c35`, `c36`).
  3. In `map_tree_to_json.py:379-386`, `seen_as_target[to]` is recorded *before* `TRANSFORM` rewrites `to` (`("s6", "click", "s7") -> {"to": "s63"}`), so the converter's single-parent check validates pre-transform targets instead of actual output transitions.
- **Recommended Fix:**
  - Add `s3 -> s64` to `POST_TRANSITIONS` and `s64` to `POST_STATES` in `map_tree_to_json.py`, and move `seen_as_target[to]` after `TRANSFORM` application.
  - Add a self-test or CI check verifying that `map_tree_to_json.py` output matches `map_tree.json`.

---

### BUG-03: Broken Fallback in `identify()` — Empty `resource_ids` Score `1.0` (100%)
- **Locations:**
  - `anchor_replay.py:183-189` (`signature_ratio`)
  - `anchor_replay.py:230-245` (`identify`)
  - `map_tree.json:21-27, 3039-3041, 3069-3071`
- **Fault:**
  ```python
  def signature_ratio(sid, nodes, graph):
      st = graph.states[sid]
      if not st.resource_ids:
          return 1.0
      live = {n["id"] for n in nodes if n["id"]}
      return len(live & set(st.resource_ids)) / len(st.resource_ids)
  ```
  - State `s1` (`Map home (Explore)`) has no `identify` landmarks (`priority: 0, conditions: []`), so identifying `s1` relies entirely on the `signature_ratio` loop in `identify()`.
  - Live-discovered states `s62` and `s63` have empty signatures (`"resource_ids": []`).
  - Because `signature_ratio()` returns `1.0` when `st.resource_ids` is empty, `s62` and `s63` unconditionally score `1.0` (100% match) on **every screen**.
  - In `identify()`, `s1` only beats `s62` because `s1` is visited first in iteration order and `if r > ratio:` is a strict inequality — which holds **only if 100% (all 36 of 36) of `s1`'s captured `resource_ids` are present in the live dump**. If even one minor element ID (e.g., `compass_container` or `grippy`) is absent on a live screen (`35/36 = 0.972`), `s62` (`r = 1.0 > 0.972`) wins the fallback and `identify()` misidentifies the screen as **`s62` ("Typed, no suggestion")**.
- **Reproduction:**
  ```python
  >>> replay.identify([{"id": "android:id/content", "text": "", "desc": ""}], graph, "A", "B")
  's62'
  ```
- **Recommended Fix:**
  - Return `0.0` (not `1.0`) from `signature_ratio()` when `st.resource_ids` is empty.
  - Add explicit `identify` landmarks for `s1` (e.g., `has_id: "explore_tab_strip_button"`, `has_id: "search_omnibox_text_box"`, `none_focused_id: "search_omnibox_edit_text"`).
  - Use Jaccard similarity (`|live & sig| / |live | sig|`) or F1 score instead of pure recall (`|live & sig| / |sig|`) so states with tiny `resource_ids` sets do not dominate larger states.

---

### BUG-04: Unscoped Bag-of-Words Matching Allows Street/Place Names to Hijack Intent and Travel Mode
- **Locations:**
  - `anchor_decisions_demo.py:130-154` (`AnchorRule.trace`)
  - `anchor_replay.py:331-359` (`derive_mode`)
  - `anchor_navigation_rules.json`
- **Design Fault:**
  The rule engine (`task_word`, `task_bigram`, `intent_none`, `intent_none_by`) and `derive_mode()` scan all words across the **entire unparsed task string** — including the origin `${src}`, destination `${dst}`, and search query `${something}` — rather than matching against structured intent/clause slots.
- **Concrete Failures & Reproductions:**
  1. **Address containing `"Drive"`, `"Walk"`, `"Bus"`, `"Train"`, or `"Car"` overrides explicit travel mode:**
     - Prompt: `"navigate from Ocean Drive to Main St by bicycle"`
     - `derive_mode()` iterates through `cues` in dict order (`car` -> `walk` -> `transit` -> `bicycle`) checking `any(c in tokens for c in mode_cues)`. Because `"drive"` appears in `"Ocean Drive"`, `derive_mode()` returns **`"car"`** instead of `"bicycle"`.
     - At `s9`, both `r09-mode-car` (`p=0.92`, matching `"drive"`) and `r21-mode-bicycle` (`p=0.85`, matching `"bicycle"`) fire. `r09-mode-car` wins (`0.92 > 0.85`), deciding **`finish`** (staying on the car route) instead of switching to `s50` (bicycle).
     - Even if the app starts on `s50` (bicycle), both `r22-bicycle-to-car` (`p=0.90`, `decision="s9"`) and `r25-bicycle-arrived` (`p=0.90`, `decision="finish"`) fire at `0.90`; because `r22` precedes `r25` in `anchor_navigation_rules.json`, tie-breaking chooses **`s9`** (switching away from bicycle to car!).
  2. **No-mode command with a transit/mode noun in an address triggers an unwanted mode switch:**
     - Prompt: `"navigate from Bus Station to Airport"` (no travel mode specified).
     - At `s9`, `"bus"` in `"Bus Station"` triggers `r12-mode-transit` (`p=0.88`) and blocks `r13-mode-unspecified` (`intent_none` contains `"bus"`).
  3. **Place names containing `"by"` or `"on"` trigger false `ASK MODEL` abstentions on default-mode routes:**
     - Prompt: `"navigate from Stratford on Avon to London"`.
     - `words(task)` contains the bigram `"on_avon"`. Because `"avon"` is not in `intent_none_by`, `r13-mode-unspecified` and `r20-transit-default` are canceled (`intent = False`), causing the engine to abstain (`ASK MODEL`) at `s9`/`s10`.
  4. **Search queries containing `"from"` or `"to"` collide with navigation rules:**
     - Prompt: `"search for flights from London"`.
     - At `s3` with options `{"s4", "s64"}`, `r03-commit-origin` (`intent_value: "from"`, `decision: "s4"`, `p=0.85`) ties with `r28-search-results` (`intent_value: ["search", "find"]`, `decision: "s64"`, `p=0.85`). Because `r03` is listed first in `anchor_navigation_rules.json`, the engine picks `s4` instead of `s64`.
- **Recommended Fix:**
  - Evaluate mode cues (`intent_value`, `intent_none`, `intent_none_by`, and `derive_mode`) against the parsed mode clause (or strip/mask `${src}` and `${dst}` spans before tokenizing intent and mode features).

---

## 2. High-Severity Faults

### BUG-05: Shell Command Injection & Crash on Apostrophes in `set_text` (`adb shell input text`)
- **Locations:** `anchor_replay.py:320-323, 447-453`
- **Fault:**
  ```python
  if tr.op == "set_text":
      text = tr.text.replace("${src}", src).replace("${dst}", dst)
      adb(["shell", "input", "text", text.replace(" ", "%s")])
  ```
  1. `adb shell` concatenates arguments with spaces and passes the result to `/system/bin/sh -c` on the Android device. Because `text` is not shell-quoted, any address or query containing an apostrophe (such as `"McDonald's"` or `"Macy's"` from `google_maps_prompts.txt:50, 57`) crashes with `adb shell input text ... failed: /system/bin/sh: Syntax error: Unterminated quoted string`.
  2. Any prompt containing shell metacharacters (`;`, `|`, `&`, `$(...)`, backticks, `>`, `<`) executes arbitrary shell commands on the device under the `shell` user.
  3. In `run_mission()` (`anchor_replay.py:447`), `resolve(tr.find, ...)` is only called `if tr.op in ("click",):`. For `set_text`, `tr.find` is ignored: the driver neither verifies that the target edit field is focused nor clears existing text before running `input text`.
- **Recommended Fix:**
  - Escape or POSIX-quote (`shlex.quote`) the argument passed to `adb shell input text` (escaping characters special to Android's `input text`), or restrict allowed characters.
  - Resolve `tr.find` on `set_text` transitions to verify focus (or tap to focus/clear) before typing.

---

### BUG-06: `"by metro"` and `"by transportation"` Succeed at `s9` (`-> s10`) and Then Fail (`ASK MODEL`) at `s10`
- **Locations:** `anchor_navigation_rules.json:86-96, 118-126, 198-238`
- **Fault:**
  - `r12-mode-transit` (`s9 -> s10`), `r23-bicycle-to-transit` (`s50 -> s10`), and `r20-transit-default`'s `intent_none` all include 6 transit tokens:
    `["transit", "public", "transportation", "bus", "train", "metro"]`.
  - However, `r15-transit-card` (`s10 -> s49`) and `r14-mode-question` only include 4 tokens:
    `["transit", "public", "bus", "train"]` (missing `"metro"` and `"transportation"`).
- **Reproduction:**
  ```python
  >>> task = "navigate from A to B by metro"
  >>> demo.predict(DecisionCase(task, "", ("s9",), frozenset({"s10", "s11", "s50", "finish"})), rules).chosen
  's10'
  >>> demo.predict(DecisionCase(task, "", ("s9", "s10"), frozenset({"s9", "s49", "finish"})), rules).ask_model
  True
  ```
  At `s9`, `r12-mode-transit` fires and switches to `s10`. At `s10`, `r15-transit-card` fails to match `"metro"`, while `r20-transit-default` is blocked by `"metro"` in `intent_none`. The engine abstains (`ask_model=True`) mid-route.
- **Recommended Fix:**
  - Add `"metro"` and `"transportation"` to `r15-transit-card` and `r14-mode-question`.

---

### BUG-07: Asymmetric / Missing Mode-Tab Transitions and Rules Across `s9`, `s10`, `s11`, `s50`
- **Locations:** `map_tree_to_json.py:96-121`, `map_tree.json`, `anchor_navigation_rules.json`
- **Fault:**
  All four route screens (`s9` car, `s10` transit, `s11` walk, `s50` bicycle) have the same mode tab bar in Google Maps, and the app remembers the last active tab across runs. Yet the graph edges and rules are inconsistent across the four states:

  | Current Route Screen | To Car (`s9`) | To Transit (`s10`) | To Walk (`s11`) | To Bicycle (`s50`) | Default (No Mode -> `finish`) | Mode Arrived (`-> finish` / `s49`) |
  |---|---|---|---|---|---|---|
  | **`s9` (Car)** | — | `r12` ✓ | `r10`/`r11` ✓ | `r21` ✓ | `r13` ✓ | `r09` (`finish`) ✓ |
  | **`s10` (Transit)** | `r19` ✓ | — | **MISSING** ✗ | **MISSING** ✗ | `r20` ✓ | `r15` (`s49`) ✓ (except `metro`) |
  | **`s11` (Walk)** | **MISSING** ✗ | **MISSING** ✗ | — | **MISSING** ✗ | **MISSING** ✗ | `r16` (`finish`, dead code in replay) |
  | **`s50` (Bicycle)** | `r22` ✓ | `r23` ✓ | `r24` ✓ | — | **MISSING** ✗ | `r25` (`finish`) ✓ |

  - Missing `s10 -> s11` and `s10 -> s50` edges/rules directly caused Live Tests #3 (`by walking`) and #5 (`by bicycle`) in `ANCHOR_REPLAY_TESTS.md` to fail with `ask-model`.
  - `s11` is marked `"final": true` in `map_tree.json` while `s9`, `s10`, `s50` are `"final": false`. Because `anchor_replay.py:565` exits as soon as `graph.states[nxt].final` is `True`, `s9 -> s11` terminates before `r16-walk-arrived` is ever evaluated (making `r16` dead code in replay and preventing any recovery if the app starts on `s11`).
- **Recommended Fix:**
  - Make `s9`, `s10`, `s11`, `s50` symmetric: mark `s11` `"final": false`, add the missing mode-tab transitions in `POST_TRANSITIONS`, and provide complete mode-switch and default-mode rules across all four states.

---

### BUG-08: Contradictory Handling of `"on ..."` Clauses (`"on Maps"`, `"on Monday"`)
- **Locations:**
  - `anchor_replay.py:52-58` (`NAV_MISSION`, `SEARCH_MISSION`, `FIND_MISSION`)
  - `anchor_replay.py:354-386` (`derive_mode`, `run_mission`)
  - `anchor_decisions_demo.py:144-154` (`intent_none_by`)
- **Faults:**
  1. **`"on Maps"` / `"on Google Maps"` suffix in benchmark prompts is misparsed as an unsupported mode / time clause:**
     - Prompts in `google_maps_prompts.txt:12-44` end with `"on Maps"` or `"on Google Maps"` (e.g., `"Search for Italian restaurants on Maps"`, `"Find a good burger place on Maps"`).
     - `SEARCH_MISSION` and `FIND_MISSION` (`r"^.*?\bsearch for (.+?)(?:\s+(by|at|on)\s+(.+?))?$"`) split `" on Maps"` into `clause_kind="on", clause_value="Maps"`.
     - `derive_mode()` returns `mode="unsupported"`, and `run_mission()` (`anchor_replay.py:382`) prints:
       `NOTE: time constraint 'Maps' detected; out of scope for now`.
  2. **Contradictory semantics for `"on <day/time>"`:**
     - `run_mission()` (`anchor_replay.py:382-385`) checks `if clause_kind in ("at", "on") and clause_value:` and logs that it is a **time constraint** and `"the route is planned without a departure time"`.
     - However, `derive_mode()` (`anchor_replay.py:354`: `if clause_kind in ("by", "on") and clause_value: return "unsupported"`) and `intent_none_by` (`anchor_decisions_demo.py:148`: `for prefix in ("by_", "on_"):`) both treat `"on"` as a **travel method prefix**, causing `"navigate from A to B on Monday"` to be rejected as an unsupported travel method (`ask_model`) instead of planning the default route.
- **Recommended Fix:**
  - Strip trailing `"on [Google] Maps"` / `"in [Google] Maps"` app-name suffixes before parsing mission clauses.
  - Restrict `on_` travel-mode matching to `"on foot"` (or distinguish time prepositions `at`/`on <day>` from method prepositions `by <method>`).

---

### BUG-09: Hardcoded `current in ("s9", "s10", "s11")` Short-Circuits `MODE_TERMINALS` Verification
- **Location:** `anchor_replay.py:429-439`
- **Fault:**
  ```python
  if nxt == FINISH:
      if (current in ("s9", "s10", "s11")
              or current in MODE_TERMINALS.get(mode, set())
              or graph.states[current].final):
          print("\nSUCCESS: route shown at {} ({})".format(
              current, graph.states[current].label))
  ```
  Because `current in ("s9", "s10", "s11")` is evaluated first in the `or` condition, `current in MODE_TERMINALS.get(mode, set())` is completely short-circuited whenever `current` is `s9`, `s10`, or `s11`. If any rule votes `FINISH` at `s9` when `mode == "walk"` or `mode == "bicycle"` (for example, via BUG-04 when an address contains `"Drive"`), the driver declares `SUCCESS` on a car route instead of failing verification.
- **Recommended Fix:**
  - For navigation missions, check `current in MODE_TERMINALS.get(mode, set())`; for query missions (`is_query`), check `graph.states[current].final` (or `current == "s64"`). Remove the unconditional `current in ("s9", "s10", "s11")` bypass.

---

## 3. Medium-Severity Design & Implementation Faults

### BUG-10: Probability Normalization & Tie-Breaking Design Flaw in `predict()`
- **Location:** `anchor_decisions_demo.py:202-224`
- **Fault:**
  - `predict()` computes `normalized = tuple((d, p / total) for d, p in raw.items())`, displays it in the CLI and markdown reports, and tests that it sums to `1.0` — **but never uses `normalized` for decision gating**.
  - `chosen = max(raw, key=lambda d: raw[d])` resolves exact ties between conflicting target states (e.g., `s4` at `0.85` vs `s64` at `0.85`, or `s9` at `0.90` vs `finish` at `0.90`) by silently picking whichever rule appeared first in `anchor_navigation_rules.json`, and checks only whether the raw vote `raw[chosen] >= threshold` (`0.20`).
  - If two or more conflicting transitions tie (or have near-zero margin in `normalized`), the engine has no confident winner and should abstain (`ask_model = True`) rather than letting JSON rule ordering dictate the action.

---

### BUG-11: `s3 -> s4` and `s3 -> s64` Duplicate the Same UI Action for Different Outcomes
- **Locations:** `map_tree.json:190-217`, `anchor_navigation_rules.json:26-34, 270-278`
- **Fault:**
  In `map_tree.json`, the transition `s3 -> s4` (Place page) and `s3 -> s64` (Search results list) have the **exact same UI operation and selector**:
  `op: "click"`, `find: {"by": "desc", "value": "Activate to enter suggestion", "match": "prefix", "child_index": 0, "tap": "clickable_ancestor"}`.
  In Google Maps, tapping the top autocomplete suggestion opens either a Place Page (`s4`) or a Search Results List (`s64`) depending on whether the query resolves to a single entity (e.g., `"search for Eiffel Tower"`) or a category (`"search for Italian restaurants"`), not whether the user's verb was `"navigate"` vs `"search for"`.
- **Impact:**
  If a user runs `"search for Eiffel Tower"`, `r28-search-results` predicts `s64`, but Google Maps opens `s4` (Place page). The replay driver treats `s4 != s64` as an action failure, triggers a redundant click retry (`anchor_replay.py:485`), and then delegates to the model at `s4` (or, if the query contains `"to"`, fires `r04-open-directions-form` and opens the directions form!).

---

### BUG-12: Unhandled `swipe` / `drag` Operations & Unchecked `None` in `center(bounds)`
- **Locations:** `anchor_replay.py:153-159, 260, 269, 305-328`
- **Faults:**
  1. `anchor_replay.py` docstrings (`line 6`), `ANCHOR_REPORT.md` (`line 12`), and `map_tree.json` all specify `move.delta` transitions for `swipe` and `drag`, and `WAIT_AFTER` defines wait times per op. However, `execute()` (`anchor_replay.py:305-328`) only implements `click`, `set_text`, and `press`, aborting with `SystemExit("FAIL: op 'swipe' not handled by this replay")` on any `swipe` or `drag` transition.
  2. `center(bounds)` (`anchor_replay.py:153-158`) returns `None` when a node's `bounds` attribute does not match `r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]"`, but all three callers (`lines 260, 269, 317`) unpack `x, y = center(...)` without checking for `None`, raising an unhandled `TypeError`.

---

### BUG-13: `validate_data()` Does Not Check That Rules Reference Valid Graph Transitions
- **Location:** `anchor_decisions_demo.py:467-495`
- **Fault:**
  `validate_data()` verifies that `case.options` are valid outgoing transitions of `case.calls[-1]`, and that `rule.decision` and `rule.progress_value` are valid state IDs in `graph.states | {FINISH}`. However, for rules with `progress_kind == "last_call"` and `decision != FINISH`, it **never checks that `rule.decision` is actually an outgoing transition of `graph.states[rule.progress_value]`**. A rule voting for a non-existent edge (e.g., `last_call == "s2"` -> `decision == "s9"`) passes `validate_data()` and `--self-test` without error.

---

## 4. Low-Severity / Reporting & Testing Faults

### BUG-14: `anchor_report.py` Mislabels Deterministic States (`s2`, `s64`) as `"mode-dependent"` and Hides `set_text` Payloads
- **Locations:** `anchor_report.py:32-44, 119-124`, `ANCHOR_REPORT.md:19, 32, 63, 138, 153`
- **Faults:**
  1. In `anchor_report.py:119-122`:
     ```python
     if len(by_state[current]) == 1:
         outcome = single_outcome or "ASK MODEL"
     else:
         outcome = "mode-dependent"
     ```
     It checks whether there is only 1 test case at `current` (`len(by_state[current]) == 1`) rather than whether all cases at `current` produced the same outcome. As a result, `s2` (3 cases, all choosing `s3` at 90%) and `s64` (2 cases, both choosing `finish` at 90%) are falsely labeled `"mode-dependent"` in `ANCHOR_REPORT.md`.
  2. In `action_for()` (`anchor_report.py:32-43`), `elif tr.text is not None:` is placed in an `elif` after `if tr.find:`. Because every `set_text` transition in `map_tree.json` (`s2 -> s3`, `s7 -> s8`, `s63 -> s8`) has *both* `find` and `text`, the `elif tr.text is not None:` branch is unreachable and `ANCHOR_REPORT.md` omits what text is typed (`'${src}'` vs `'${dst}'`).

---

### BUG-15: Schema Validation, Loader, and Rule Hygiene Gaps
- **Locations:** `anchor_decisions_demo.py:270-464, 588-635`, `anchor_replay.py:165, 197, 321`, `anchor_navigation_rules.json:178-196`
- **Faults:**
  1. **Dropped case `id`s:** `load_cases()` (`anchor_decisions_demo.py:327-352`) ignores the `"id"` field (`"c01-home"`, etc.) in `anchor_navigation_cases.json`. `DecisionCase` has no `case_id` field, so `test_case_expected_outcomes` (`line 631`) and `validate_data` (`lines 482, 492`) label failures only by `case.task` (which is identical across 13 cases: `"navigate from ${src} to ${dst} by car"`).
  2. **Unchecked duplicate IDs:** `load_graph()` (`line 453`: `states[sid] = ...`) silently overwrites duplicate state IDs, and `load_rules()` (`line 311`: `rule_id=item.get("id", "")`) allows missing, empty, or duplicate rule IDs.
  3. **Sequential template replacement:** `anchor_replay.py` (`lines 165, 197, 321`) chains `.replace("${src}", src).replace("${dst}", dst)`. If `src` contains `"${dst}"`, it is double-substituted.
  4. **Redundant rule `r11-mode-walk-bigram`:** In `anchor_navigation_rules.json:178-196`, `r11-mode-walk-bigram` (`task_bigram: "on_foot"`, `s9 -> s11`, `p=0.90`) is completely redundant with `r10-mode-walk` (`task_word: ["walk", "walking", "foot"]`, `s9 -> s11`, `p=0.90`), because any task containing the bigram `"on_foot"` also contains the word `"foot"`, firing both rules for `s11` with identical probability `0.90` (as seen in Case 13 of `ANCHOR_REPORT.md`).
