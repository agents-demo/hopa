# Anchor Decision Engine — Report

Generated 2026-11-24 10:55 UTC by `anchor_report.py`. Data: `map_tree.json` (64 states, 71 transitions), `anchor_navigation_rules.json` (34 rules), `anchor_navigation_cases.json` (43 cases). Threshold: 20%.

## How a decision is made

1. **Current state** = last element of `calls` (the UI history).
2. **Rules fire** when all three hold: the intent cue matches the command (`question_word` / `task_word` / `task_bigram`, any-of lists allowed), the progress cue matches the history (`last_call` / `history_has` / `no_calls`), and the rule's decision is among the case's `options` (available-option gate).
3. **Votes are max-aggregated** per next state.
4. **Chosen** = state with the highest RAW vote; when two DIFFERENT states tie at the top vote the engine has no confident winner and abstains (rule order never breaks a tie).
5. **Gate**: no rule fired, or highest raw vote < 20% → **ASK MODEL** (teacher/SLM fallback); nothing is executed blindly.
6. **Action selection**: the graph transition `current → chosen` supplies the operation + selector (`find` / `text` / `key` / `move.delta`); `anchor_replay.py` resolves the selector against the live uiautomator dump at runtime — no hard-coded coordinates.

## Summary matrix (per state, from the cases)

| Current state | Next-state scores | Outcome |
|---|---|---|
| s1 (Map home (Explore)) | s2 95% · ASK MODEL (1 case) | mode-dependent |
| s2 (Search page - search box focused, empty) | s3 90% | s3 |
| s3 (Search page - origin typed, suggestion listed) | s4 85% · s64 85% | mode-dependent |
| s4 (Place page - ${src}) | s5 90% | s5 |
| s5 (Directions form - ${src} filled as destination, start empty) | s6 85% | s6 |
| s6 (Directions form - start = ${src}, destination empty) | s63 85% | s63 |
| s7 (Directions form - destination field focused) | s8 90% | s8 |
| s8 (Search page - destination typed, suggestion listed) | s9 90% | s9 |
| s9 (Route chosen - car (driving) by default) | finish 92% · s11 90% · s10 88% · s50 85% · ASK MODEL (2 cases) | mode-dependent |
| s10 (Method: public transport (1 hr 11 min)) | s9 90% · s11 90% · s49 85% · s50 85% · finish 80% · ASK MODEL (1 case) | mode-dependent |
| s11 (Method: walking (4 hr 47 min)) | finish 90% · s9 90% · s10 88% · s50 85% | mode-dependent |
| s50 (Method: bicycling (1 hr 15 min)) | finish 90% | finish |
| s62 (Typed, no suggestion (live-discovered 2026-11-19)) | ASK MODEL (1 case) | ASK MODEL |
| s63 (Destination search (live-discovered 2026-11-19)) | s8 90% | s8 |
| s64 (Search results - ${src}) | finish 90% | finish |

(Per-mode detail at s9: `finish` 92% when the command says car, `s11` 90% for walk, `s10` 88% for public transport/bus, `s50` 85% for bicycle; no mode mentioned -> `finish` 80% (Google Maps' default); a mentioned-but-unsupported mode -> ASK MODEL.)

## Case-by-case details

### Case 1 — state s1 (Map home (Explore))

- Command: `navigate from ${src} to ${dst} by car`
- Question: `Where would you like to go?`
- Options considered: s2
- Matched rules:
  - `r01-open-search` p=95%: navigation command at map home -> open the search box

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Search page - search box focused, empty | 95% | 100% | click (find resource-id="com.google.android.apps.maps:id/search_omnibox_text_box"~exact) |

**DECISION: s2** (95% ≥ 20%)

Expected: s2 → MATCH

### Case 2 — state s2 (Search page - search box focused, empty)

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: s3
- Matched rules:
  - `r02-type-origin` p=90%: search box focused -> type the origin

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Search page - origin typed, suggestion listed | 90% | 100% | set_text (find resource-id="com.google.android.apps.maps:id/search_omnibox_edit_text"~exact + type '${src}') |

**DECISION: s3** (90% ≥ 20%)

Expected: s3 → MATCH

### Case 3 — state s3 (Search page - origin typed, suggestion listed)

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: s4
- Matched rules:
  - `r03-commit-origin` p=85%: origin typed ('from A') -> tap the top suggestion to open the place page

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4 — Place page - ${src} | 85% | 100% | click (find desc="Activate to enter suggestion"~prefix #0) |

**DECISION: s4** (85% ≥ 20%)

Expected: s4 → MATCH

### Case 4 — state s4 (Place page - ${src})

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: s5
- Matched rules:
  - `r04-open-directions-form` p=90%: origin place page + destination requested ('to B') -> tap Directions

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s5 — Directions form - ${src} filled as destination, start empty | 90% | 100% | click (find desc="Directions to"~prefix) |

**DECISION: s5** (90% ≥ 20%)

Expected: s5 → MATCH

### Case 5 — state s5 (Directions form - ${src} filled as destination, start empty)

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: s6
- Matched rules:
  - `r05-swap-to-start` p=85%: origin parked as destination ('from A') -> swap start/destination

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s6 — Directions form - start = ${src}, destination empty | 85% | 100% | click (find desc="Swap start and destination"~exact) |

**DECISION: s6** (85% ≥ 20%)

Expected: s6 → MATCH

### Case 6 — state s6 (Directions form - start = ${src}, destination empty)

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: s63
- Matched rules:
  - `r06-focus-destination` p=85%: destination empty ('to B') -> open the destination search (live: full-screen search page)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s63 — Destination search (live-discovered 2026-11-19) | 85% | 100% | click (find text="Choose destination"~exact) |

**DECISION: s63** (85% ≥ 20%)

Expected: s63 → MATCH

### Case 7 — state s63 (Destination search (live-discovered 2026-11-19))

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: s8
- Matched rules:
  - `r18-destination-search` p=90%: destination search open -> type the destination (live-discovered)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s8 — Search page - destination typed, suggestion listed | 90% | 100% | set_text (find resource-id="com.google.android.apps.maps:id/search_omnibox_edit_text"~exact + type '${dst}') |

**DECISION: s8** (90% ≥ 20%)

Expected: s8 → MATCH

### Case 8 — state s7 (Directions form - destination field focused)

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: s8
- Matched rules:
  - `r07-type-destination` p=90%: destination field focused -> type the destination

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s8 — Search page - destination typed, suggestion listed | 90% | 100% | set_text (find resource-id="com.google.android.apps.maps:id/search_omnibox_edit_text"~exact + type '${dst}') |

**DECISION: s8** (90% ≥ 20%)

Expected: s8 → MATCH

### Case 9 — state s8 (Search page - destination typed, suggestion listed)

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: s9
- Matched rules:
  - `r08-commit-destination` p=90%: destination typed -> tap the suggestion, route shown (car default)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s9 — Route chosen - car (driving) by default | 90% | 100% | click (find desc="Activate to enter suggestion"~prefix #0) |

**DECISION: s9** (90% ≥ 20%)

Expected: s9 → MATCH

### Case 10 — state s9 (Route chosen - car (driving) by default)

- Command: `navigate from ${src} to ${dst} by car`
- Question: `Which travel mode?`
- Options considered: finish, s10, s11, s50
- Matched rules:
  - `r09-mode-car` p=92%: 'by car' at the route screen -> car is already active, goal reached

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 92% | 100% | stay (goal reached) |

**DECISION: finish** (92% ≥ 20%)

Expected: finish → MATCH

### Case 11 — state s9 (Route chosen - car (driving) by default)

- Command: `navigate from ${src} to ${dst} by walking`
- Question: `Which travel mode?`
- Options considered: finish, s10, s11, s50
- Matched rules:
  - `r10-mode-walk` p=90%: 'by walk' at the route screen -> tap the Walking mode tab

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s11 — Method: walking (4 hr 47 min) | 90% | 100% | click (find desc="Walking mode"~prefix) |

**DECISION: s11** (90% ≥ 20%)

Expected: s11 → MATCH

### Case 12 — state s9 (Route chosen - car (driving) by default)

- Command: `navigate from ${src} to ${dst} by public transportation`
- Question: `Which travel mode?`
- Options considered: finish, s10, s11, s50
- Matched rules:
  - `r12-mode-transit` p=88%: 'by public transportation' at the route screen -> tap the Transit mode tab

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s10 — Method: public transport (1 hr 11 min) | 88% | 100% | click (find desc="Transit mode"~prefix) |

**DECISION: s10** (88% ≥ 20%)

Expected: s10 → MATCH

### Case 13 — state s9 (Route chosen - car (driving) by default)

- Command: `navigate from ${src} to ${dst} on foot`
- Question: `Which travel mode?`
- Options considered: finish, s10, s11, s50
- Matched rules:
  - `r10-mode-walk` p=90%: 'by walk' at the route screen -> tap the Walking mode tab

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s11 — Method: walking (4 hr 47 min) | 90% | 100% | click (find desc="Walking mode"~prefix) |

**DECISION: s11** (90% ≥ 20%)

Expected: s11 → MATCH

### Case 14 — state s9 (Route chosen - car (driving) by default)

- Command: `navigate from ${src} to ${dst}`
- Question: `Which travel mode?`
- Options considered: finish, s10, s11, s50
- Matched rules:
  - `r13-mode-unspecified` p=80%: no travel mode mentioned at the route screen -> accept Google Maps' default mode (goal reached); ANY 'by/on <method>' whose method is not a valid mode goes to the model

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 80% | 100% | stay (goal reached) |

**DECISION: finish** (80% ≥ 20%)

Expected: finish → MATCH

### Case 15 — state s9 (Route chosen - car (driving) by default)

- Command: `navigate from ${src} to ${dst} by bicycle`
- Question: `Which travel mode?`
- Options considered: finish, s10, s11, s50
- Matched rules:
  - `r21-mode-bicycle` p=85%: 'by bicycle' at the route screen -> tap the Bicycling mode tab

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s50 — Method: bicycling (1 hr 15 min) | 85% | 100% | click (find desc="Bicycling mode"~prefix) |

**DECISION: s50** (85% ≥ 20%)

Expected: s50 → MATCH

### Case 16 — state s9 (Route chosen - car (driving) by default)

- Command: `navigate from ${src} to ${dst} by ${method}`
- Question: `Which travel mode?`
- Options considered: finish, s10, s11, s50
- Matched rules:
  - (none)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|

**ASK MODEL** — no rule fired (teacher/SLM fallback)

Expected: ask_model → MATCH

### Case 17 — state s10 (Method: public transport (1 hr 11 min))

- Command: `navigate from ${src} to ${dst} by ${method}`
- Options considered: finish, s49, s9
- Matched rules:
  - (none)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|

**ASK MODEL** — no rule fired (teacher/SLM fallback)

Expected: ask_model → MATCH

### Case 18 — state s50 (Method: bicycling (1 hr 15 min))

- Command: `navigate from ${src} to ${dst} by bicycle`
- Options considered: finish, s10, s11, s9
- Matched rules:
  - `r25-bicycle-arrived` p=90%: bicycling route shown -> goal reached

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 90% | 100% | stay (goal reached) |

**DECISION: finish** (90% ≥ 20%)

Expected: finish → MATCH

### Case 19 — state s9 (Route chosen - car (driving) by default)

- Command: `navigate from ${src} to ${dst} by car`
- Question: `Which travel mode?`
- Options considered: s10, s11, s50
- Matched rules:
  - (none)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|

**ASK MODEL** — no rule fired (teacher/SLM fallback)

Expected: ask_model → MATCH

### Case 20 — state s10 (Method: public transport (1 hr 11 min))

- Command: `navigate from ${src} to ${dst} by public transportation`
- Options considered: s49
- Matched rules:
  - `r15-transit-card` p=85%: transit method shown -> tap the first transit trip card

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s49 — Transit trip card (expanded) | 85% | 100% | click (find desc="Duration"~prefix #0) |

**DECISION: s49** (85% ≥ 20%)

Expected: s49 → MATCH

### Case 21 — state s11 (Method: walking (4 hr 47 min))

- Command: `navigate from ${src} to ${dst} by walking`
- Options considered: finish
- Matched rules:
  - `r16-walk-arrived` p=90%: walking route shown -> goal reached

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 90% | 100% | stay (goal reached) |

**DECISION: finish** (90% ≥ 20%)

Expected: finish → MATCH

### Case 22 — state s9 (Route chosen - car (driving) by default)

- Command: `navigate from ${src} to ${dst}`
- Question: `Prefer the bus?`
- Options considered: finish, s10, s11, s50
- Matched rules:
  - `r14-mode-question` p=85%: the agent's question mentions transit at the route screen -> tap the Transit mode tab

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s10 — Method: public transport (1 hr 11 min) | 85% | 100% | click (find desc="Transit mode"~prefix) |

**DECISION: s10** (85% ≥ 20%)

Expected: s10 → MATCH

### Case 23 — state s1 (Map home (Explore))

- Command: `play some music`
- Options considered: s2
- Matched rules:
  - (none)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|

**ASK MODEL** — no rule fired (teacher/SLM fallback)

Expected: ask_model → MATCH

### Case 24 — state s62 (Typed, no suggestion (live-discovered 2026-11-19))

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: finish
- Matched rules:
  - (none)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|

**ASK MODEL** — no rule fired (teacher/SLM fallback)

Expected: ask_model → MATCH

### Case 25 — state s10 (Method: public transport (1 hr 11 min))

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: s49, s9
- Matched rules:
  - `r19-back-to-car` p=90%: transit screen shown but the command asks for car -> switch back to the driving tab (live-discovered)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s9 — Route chosen - car (driving) by default | 90% | 100% | click (find desc="Driving mode"~prefix) |

**DECISION: s9** (90% ≥ 20%)

Expected: s9 → MATCH

### Case 26 — state s1 (Map home (Explore))

- Command: `plan a train ride from ${src} to ${dst} at monday morning`
- Options considered: s2
- Matched rules:
  - `r01-open-search` p=95%: navigation command at map home -> open the search box

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Search page - search box focused, empty | 95% | 100% | click (find resource-id="com.google.android.apps.maps:id/search_omnibox_text_box"~exact) |

**DECISION: s2** (95% ≥ 20%)

Expected: s2 → MATCH

### Case 27 — state s9 (Route chosen - car (driving) by default)

- Command: `plan a train ride from ${src} to ${dst} at monday morning`
- Options considered: finish, s10, s11, s50
- Matched rules:
  - `r12-mode-transit` p=88%: 'by public transportation' at the route screen -> tap the Transit mode tab

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s10 — Method: public transport (1 hr 11 min) | 88% | 100% | click (find desc="Transit mode"~prefix) |

**DECISION: s10** (88% ≥ 20%)

Expected: s10 → MATCH

### Case 28 — state s10 (Method: public transport (1 hr 11 min))

- Command: `navigate from ${src} to ${dst}`
- Options considered: finish, s49, s9
- Matched rules:
  - `r20-transit-default` p=80%: no travel mode mentioned on the transit screen -> accept the shown route as the default (live-discovered); ANY 'by/on <method>' whose method is not a valid mode goes to the model

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 80% | 100% | stay (goal reached) |

**DECISION: finish** (80% ≥ 20%)

Expected: finish → MATCH

### Case 29 — state s1 (Map home (Explore))

- Command: `search for ${something}`
- Options considered: s2
- Matched rules:
  - `r26-search-open` p=90%: 'search for ...' / 'find ...' at map home -> open the search box (query intent)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Search page - search box focused, empty | 90% | 100% | click (find resource-id="com.google.android.apps.maps:id/search_omnibox_text_box"~exact) |

**DECISION: s2** (90% ≥ 20%)

Expected: s2 → MATCH

### Case 30 — state s2 (Search page - search box focused, empty)

- Command: `search for ${something}`
- Options considered: s3
- Matched rules:
  - `r27-search-type` p=90%: search box focused -> type the query (the query fills ${src})

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Search page - origin typed, suggestion listed | 90% | 100% | set_text (find resource-id="com.google.android.apps.maps:id/search_omnibox_edit_text"~exact + type '${src}') |

**DECISION: s3** (90% ≥ 20%)

Expected: s3 → MATCH

### Case 31 — state s3 (Search page - origin typed, suggestion listed)

- Command: `search for ${something}`
- Options considered: s4, s64
- Matched rules:
  - `r28-search-results` p=85%: query typed with a suggestion listed -> tap the top suggestion to open the results list (live-discovered)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s64 — Search results - ${src} | 85% | 100% | click (find desc="Activate to enter suggestion"~prefix #0) |

**DECISION: s64** (85% ≥ 20%)

Expected: s64 → MATCH

### Case 32 — state s64 (Search results - ${src})

- Command: `search for ${something}`
- Options considered: finish
- Matched rules:
  - `r29-search-arrived` p=90%: search results list shown -> goal reached

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 90% | 100% | stay (goal reached) |

**DECISION: finish** (90% ≥ 20%)

Expected: finish → MATCH

### Case 33 — state s1 (Map home (Explore))

- Command: `find ${something}`
- Options considered: s2
- Matched rules:
  - `r26-search-open` p=90%: 'search for ...' / 'find ...' at map home -> open the search box (query intent)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Search page - search box focused, empty | 90% | 100% | click (find resource-id="com.google.android.apps.maps:id/search_omnibox_text_box"~exact) |

**DECISION: s2** (90% ≥ 20%)

Expected: s2 → MATCH

### Case 34 — state s2 (Search page - search box focused, empty)

- Command: `find ${something}`
- Options considered: s3
- Matched rules:
  - `r27-search-type` p=90%: search box focused -> type the query (the query fills ${src})

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Search page - origin typed, suggestion listed | 90% | 100% | set_text (find resource-id="com.google.android.apps.maps:id/search_omnibox_edit_text"~exact + type '${src}') |

**DECISION: s3** (90% ≥ 20%)

Expected: s3 → MATCH

### Case 35 — state s3 (Search page - origin typed, suggestion listed)

- Command: `find ${something}`
- Options considered: s4, s64
- Matched rules:
  - `r28-search-results` p=85%: query typed with a suggestion listed -> tap the top suggestion to open the results list (live-discovered)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s64 — Search results - ${src} | 85% | 100% | click (find desc="Activate to enter suggestion"~prefix #0) |

**DECISION: s64** (85% ≥ 20%)

Expected: s64 → MATCH

### Case 36 — state s64 (Search results - ${src})

- Command: `find ${something}`
- Options considered: finish
- Matched rules:
  - `r29-search-arrived` p=90%: search results list shown -> goal reached

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 90% | 100% | stay (goal reached) |

**DECISION: finish** (90% ≥ 20%)

Expected: finish → MATCH

### Case 37 — state s10 (Method: public transport (1 hr 11 min))

- Command: `navigate from ${src} to ${dst} by walking`
- Options considered: finish, s11, s49, s50, s9
- Matched rules:
  - `r30-transit-to-walk` p=90%: transit screen shown but the command asks for walk -> switch to the walking tab (live-discovered)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s11 — Method: walking (4 hr 47 min) | 90% | 100% | click (find desc="Walking mode"~prefix) |

**DECISION: s11** (90% ≥ 20%)

Expected: s11 → MATCH

### Case 38 — state s10 (Method: public transport (1 hr 11 min))

- Command: `navigate from ${src} to ${dst} by bicycle`
- Options considered: finish, s11, s49, s50, s9
- Matched rules:
  - `r31-transit-to-bicycle` p=85%: transit screen shown but the command asks for bicycle -> switch to the bicycling tab (live-discovered)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s50 — Method: bicycling (1 hr 15 min) | 85% | 100% | click (find desc="Bicycling mode"~prefix) |

**DECISION: s50** (85% ≥ 20%)

Expected: s50 → MATCH

### Case 39 — state s11 (Method: walking (4 hr 47 min))

- Command: `navigate from ${src} to ${dst} by car`
- Options considered: finish, s10, s50, s9
- Matched rules:
  - `r32-walk-to-car` p=90%: walking screen shown but the command asks for car -> switch back to the driving tab (live-discovered)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s9 — Route chosen - car (driving) by default | 90% | 100% | click (find desc="Driving mode"~prefix) |

**DECISION: s9** (90% ≥ 20%)

Expected: s9 → MATCH

### Case 40 — state s11 (Method: walking (4 hr 47 min))

- Command: `navigate from ${src} to ${dst} by bus`
- Options considered: finish, s10, s50, s9
- Matched rules:
  - `r33-walk-to-transit` p=88%: walking screen shown but the command asks for public transport -> switch to the transit tab (live-discovered)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s10 — Method: public transport (1 hr 11 min) | 88% | 100% | click (find desc="Transit mode"~prefix) |

**DECISION: s10** (88% ≥ 20%)

Expected: s10 → MATCH

### Case 41 — state s11 (Method: walking (4 hr 47 min))

- Command: `navigate from ${src} to ${dst} by bicycle`
- Options considered: finish, s10, s50, s9
- Matched rules:
  - `r34-walk-to-bicycle` p=85%: walking screen shown but the command asks for bicycle -> switch to the bicycling tab (live-discovered)

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s50 — Method: bicycling (1 hr 15 min) | 85% | 100% | click (find desc="Bicycling mode"~prefix) |

**DECISION: s50** (85% ≥ 20%)

Expected: s50 → MATCH

### Case 42 — state s11 (Method: walking (4 hr 47 min))

- Command: `navigate from ${src} to ${dst}`
- Options considered: finish, s10, s50, s9
- Matched rules:
  - `r35-walk-default` p=80%: no travel mode mentioned on the walking screen -> accept the shown route as the default (live-discovered); ANY 'by/on <method>' whose method is not a valid mode goes to the model

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 80% | 100% | stay (goal reached) |

**DECISION: finish** (80% ≥ 20%)

Expected: finish → MATCH

### Case 43 — state s50 (Method: bicycling (1 hr 15 min))

- Command: `navigate from ${src} to ${dst}`
- Options considered: finish, s10, s11, s9
- Matched rules:
  - `r36-bicycle-default` p=80%: no travel mode mentioned on the bicycling screen -> accept the shown route as the default (live-discovered); ANY 'by/on <method>' whose method is not a valid mode goes to the model

| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 80% | 100% | stay (goal reached) |

**DECISION: finish** (80% ≥ 20%)

Expected: finish → MATCH

## Model-fallback cases (where the concept hands over)

- Case 16 (navigate from ${src} to ${dst} by ${method}): no rule fired — ask_model
- Case 17 (navigate from ${src} to ${dst} by ${method}): no rule fired — ask_model
- Case 19 (navigate from ${src} to ${dst} by car): no rule fired — ask_model
- Case 23 (play some music): no rule fired — ask_model
- Case 24 (navigate from ${src} to ${dst} by car): no rule fired — ask_model
