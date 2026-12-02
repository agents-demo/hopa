# Anchor Decision Engine — Report

Generated 2026-12-02 13:27 UTC by `anchor_report.py`. App: `agoda`. Data: `graph.json` (17 states, 23 transitions), `rules.json` (22 rules), `cases.json` (43 cases). Threshold: 20%.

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
| s1 (Home (bottom tabs: Home / My Trips / Deals / More)) | s2 90% · s12 90% | mode-dependent |
| s2 (Book your stay - hotel search form (destination, dates, occupancy)) | s5 95% · s4 90% · s3 80% | mode-dependent |
| s3 (Destination search entry (text field + suggestions)) | s3t 85% | s3t |
| s4 (Select dates - calendar picker (months, day cells, Confirm N nights)) | s4a 90% | s4a |
| s5 (Hotel search results list (Tel Aviv, Dec 10-12)) | finish 95% · s6 90% · s8 85% | mode-dependent |
| s6 (Sort sheet (Best match / Lowest price / Highest price / Top guest ratings / Stars)) | s5 96% · finish 95% | s5 |
| s8 (Hotel details (photos, rating, bottom bar Choose my room)) | s9 90% | s9 |
| s9 (Room selection (room cards with offers, Book <room> buttons)) | s10 90% | s10 |
| s10 (Guest details (payment option, lead guest, arrival time, price, NEXT: FINAL STEP)) | s11 90% | s11 |
| s11 (Payment details (card form, BOOK NOW & PAY LATER!)) | finish 95% | finish |
| s12 (My Trips - empty (No bookings, no trips!)) | finish 95% · ASK MODEL (1 case) | mode-dependent |
| s3b (Destination picker - text typed (suggestions listed)) | s2 85% | s2 |
| s3t (Destination picker - field focused (dump-identical to s3; plan disambiguates)) | s3b 85% | s3b |
| s4a (Select dates - start day tapped (Check-in = Check-out = start)) | s4b 90% | s4b |
| s4b (Select dates - range selected (Check-in start, Check-out end)) | s2 90% | s2 |

## Case-by-case details

### Case 1 — state s1 (Home (bottom tabs: Home / My Trips / Deals / More))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s12, s2
- Matched rules:
  - `r01-form` p=90%: a hotel search/book request at home -> open the search form (Hotels tab)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | yes | yes | YES |
| `r02-my-trips-res` | 90% | no | yes | yes | - |
| `r03-my-trips-cancel` | 90% | no | yes | yes | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | yes | - |
| `r08-open-dates` | 90% | yes | no | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | yes | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Book your stay - hotel search form (destination, dates, occupancy) | 90% | 100% | click (find text="Hotels"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Hotels'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 2 — state s2 (Book your stay - hotel search form (destination, dates, occupancy))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s13, s3, s4, s5
- Matched rules:
  - `r04-open-destination` p=80%: at the form, before any destination was typed -> open the destination picker

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | yes | yes | YES |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | no | yes | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | yes | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | yes | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Destination search entry (text field + suggestions) | 80% | 100% | click (find text="Text search"~exact) |

**DECISION: s3** (80% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Text search'}` `text=None` `key=None` `move=None`

Expected: s3 → MATCH

### Case 3 — state s3 (Destination search entry (text field + suggestions))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s2, s3t
- Matched rules:
  - `r05-focus-destination` p=85%: destination picker open -> tap the (invisible) webview search field to focus it

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | yes | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | yes | yes | YES |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | yes | - |
| `r08-open-dates` | 90% | yes | no | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | yes | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3t — Destination picker - field focused (dump-identical to s3; plan disambiguates) | 85% | 100% | click (find point="[540, 250]"~exact) |

**DECISION: s3t** (85% ≥ 20%)

Action detail: `op=click` `find={'by': 'point', 'value': [540, 250]}` `text=None` `key=None` `move=None`

Expected: s3t → MATCH

### Case 4 — state s3t (Destination picker - field focused (dump-identical to s3; plan disambiguates))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s3b
- Matched rules:
  - `r06-type-destination` p=85%: search field focused -> type the destination

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | yes | yes | YES |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | no | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3b — Destination picker - text typed (suggestions listed) | 85% | 100% | set_text (find point="[540, 250]"~exact + type '${dst}') |

**DECISION: s3b** (85% ≥ 20%)

Action detail: `op=set_text` `find={'by': 'point', 'value': [540, 250]}` `text=${dst}` `key=None` `move=None`

Expected: s3b → MATCH

### Case 5 — state s3b (Destination picker - text typed (suggestions listed))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s2
- Matched rules:
  - `r07-pick-destination` p=85%: destination typed -> tap the first suggestion (the city itself)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | yes | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | yes | yes | YES |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | yes | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Book your stay - hotel search form (destination, dates, occupancy) | 85% | 100% | click (find text="${dst}"~icontains #0) |

**DECISION: s2** (85% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${dst}', 'match': 'icontains', 'class': 'android.view.View', 'child_index': 0}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 6 — state s2 (Book your stay - hotel search form (destination, dates, occupancy))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s13, s3, s4, s5
- Matched rules:
  - `r04-open-destination` p=80%: at the form, before any destination was typed -> open the destination picker
  - `r08-open-dates` p=90%: destination set (typed), back at the form -> open the date picker

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | yes | yes | YES |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | yes | YES |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | yes | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | yes | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Destination search entry (text field + suggestions) | 80% | 47% | click (find text="Text search"~exact) |
| s4 — Select dates - calendar picker (months, day cells, Confirm N nights) | 90% | 53% | click (find text="Check-in"~exact) |

**DECISION: s4** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Check-in'}` `text=None` `key=None` `move=None`

Expected: s4 → MATCH

### Case 7 — state s4 (Select dates - calendar picker (months, day cells, Confirm N nights))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s4a
- Matched rules:
  - `r09-tap-start-day` p=90%: date picker open -> tap the start day in its month

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | yes | yes | YES |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4a — Select dates - start day tapped (Check-in = Check-out = start) | 90% | 100% | click (find text="${startday}"~exact) |

**DECISION: s4a** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${startday}', 'class': 'android.widget.Button', 'ancestor_text': '${startmonthyear}'}` `text=None` `key=None` `move=None`

Expected: s4a → MATCH

### Case 8 — state s4a (Select dates - start day tapped (Check-in = Check-out = start))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s4b
- Matched rules:
  - `r10-tap-end-day` p=90%: start day tapped -> tap the end day in its month

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | yes | yes | YES |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4b — Select dates - range selected (Check-in start, Check-out end) | 90% | 100% | click (find text="${endday}"~exact) |

**DECISION: s4b** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${endday}', 'class': 'android.widget.Button', 'ancestor_text': '${endmonthyear}'}` `text=None` `key=None` `move=None`

Expected: s4b → MATCH

### Case 9 — state s4b (Select dates - range selected (Check-in start, Check-out end))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s2
- Matched rules:
  - `r11-confirm-dates` p=90%: the requested range is selected -> Confirm (N nights)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | yes | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | yes | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | yes | yes | YES |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Book your stay - hotel search form (destination, dates, occupancy) | 90% | 100% | click (find text="Confirm"~prefix) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Confirm', 'match': 'prefix'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 10 — state s2 (Book your stay - hotel search form (destination, dates, occupancy))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s13, s3, s4, s5
- Matched rules:
  - `r04-open-destination` p=80%: at the form, before any destination was typed -> open the destination picker
  - `r08-open-dates` p=90%: destination set (typed), back at the form -> open the date picker
  - `r12-search` p=95%: dates confirmed, back at the form -> tap Search

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | yes | yes | YES |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | yes | YES |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | yes | YES |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | yes | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Destination search entry (text field + suggestions) | 80% | 30% | click (find text="Text search"~exact) |
| s4 — Select dates - calendar picker (months, day cells, Confirm N nights) | 90% | 34% | click (find text="Check-in"~exact) |
| s5 — Hotel search results list (Tel Aviv, Dec 10-12) | 95% | 36% | click (find text="Search"~exact) |

**DECISION: s5** (95% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Search'}` `text=None` `key=None` `move=None`

Expected: s5 → MATCH

### Case 11 — state s5 (Hotel search results list (Tel Aviv, Dec 10-12))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s14, s6, s8
- Matched rules:
  - `r17-open-hotel` p=85%: results shown for a book request -> tap the hotel named in the prompt

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | no | yes | yes | - |
| `r14-open-sort` | 90% | no | yes | yes | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | yes | yes | YES |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s8 — Hotel details (photos, rating, bottom bar Choose my room) | 85% | 100% | click (find text="${name}"~icontains) |

**DECISION: s8** (85% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${name}', 'match': 'icontains'}` `text=None` `key=None` `move=None`

Expected: s8 → MATCH

### Case 12 — state s8 (Hotel details (photos, rating, bottom bar Choose my room))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s9
- Matched rules:
  - `r19-choose-room` p=90%: hotel details open -> tap Choose my room

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | yes | yes | YES |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s9 — Room selection (room cards with offers, Book <room> buttons) | 90% | 100% | click (find text="Choose my room"~exact) |

**DECISION: s9** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Choose my room'}` `text=None` `key=None` `move=None`

Expected: s9 → MATCH

### Case 13 — state s9 (Room selection (room cards with offers, Book <room> buttons))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s10
- Matched rules:
  - `r20-book-room` p=90%: room list open -> tap the Book button of the first available offer

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | yes | yes | YES |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s10 — Guest details (payment option, lead guest, arrival time, price, NEXT: FINAL STEP) | 90% | 100% | click (find text="Book"~prefix) |

**DECISION: s10** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Book', 'match': 'prefix'}` `text=None` `key=None` `move=None`

Expected: s10 → MATCH

### Case 14 — state s10 (Guest details (payment option, lead guest, arrival time, price, NEXT: FINAL STEP))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s11
- Matched rules:
  - `r21-final-step` p=90%: guest details open -> NEXT: FINAL STEP (the payment page)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | yes | yes | YES |
| `r22-payment-ready` | 95% | yes | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s11 — Payment details (card form, BOOK NOW & PAY LATER!) | 90% | 100% | click (find text="NEXT: FINAL STEP"~exact) |

**DECISION: s11** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'NEXT: FINAL STEP'}` `text=None` `key=None` `move=None`

Expected: s11 → MATCH

### Case 15 — state s11 (Payment details (card form, BOOK NOW & PAY LATER!))

- Command: `Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish
- Matched rules:
  - `r22-payment-ready` p=95%: payment page reached: the anchor stops; pressing BOOK NOW is a payment action that needs a person's approval

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | yes | no | no | - |
| `r19-choose-room` | 90% | yes | no | no | - |
| `r20-book-room` | 90% | yes | no | no | - |
| `r21-final-step` | 90% | yes | no | no | - |
| `r22-payment-ready` | 95% | yes | yes | yes | YES |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 16 — state s1 (Home (bottom tabs: Home / My Trips / Deals / More))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s12, s2
- Matched rules:
  - `r01-form` p=90%: a hotel search/book request at home -> open the search form (Hotels tab)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | yes | yes | YES |
| `r02-my-trips-res` | 90% | no | yes | yes | - |
| `r03-my-trips-cancel` | 90% | no | yes | yes | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | yes | - |
| `r08-open-dates` | 90% | yes | no | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | yes | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Book your stay - hotel search form (destination, dates, occupancy) | 90% | 100% | click (find text="Hotels"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Hotels'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 17 — state s2 (Book your stay - hotel search form (destination, dates, occupancy))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s13, s3, s4, s5
- Matched rules:
  - `r04-open-destination` p=80%: at the form, before any destination was typed -> open the destination picker

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | yes | yes | YES |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | no | yes | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | yes | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | yes | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Destination search entry (text field + suggestions) | 80% | 100% | click (find text="Text search"~exact) |

**DECISION: s3** (80% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Text search'}` `text=None` `key=None` `move=None`

Expected: s3 → MATCH

### Case 18 — state s3 (Destination search entry (text field + suggestions))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s2, s3t
- Matched rules:
  - `r05-focus-destination` p=85%: destination picker open -> tap the (invisible) webview search field to focus it

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | yes | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | yes | yes | YES |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | yes | - |
| `r08-open-dates` | 90% | yes | no | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | yes | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3t — Destination picker - field focused (dump-identical to s3; plan disambiguates) | 85% | 100% | click (find point="[540, 250]"~exact) |

**DECISION: s3t** (85% ≥ 20%)

Action detail: `op=click` `find={'by': 'point', 'value': [540, 250]}` `text=None` `key=None` `move=None`

Expected: s3t → MATCH

### Case 19 — state s3t (Destination picker - field focused (dump-identical to s3; plan disambiguates))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s3b
- Matched rules:
  - `r06-type-destination` p=85%: search field focused -> type the destination

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | yes | yes | YES |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | no | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3b — Destination picker - text typed (suggestions listed) | 85% | 100% | set_text (find point="[540, 250]"~exact + type '${dst}') |

**DECISION: s3b** (85% ≥ 20%)

Action detail: `op=set_text` `find={'by': 'point', 'value': [540, 250]}` `text=${dst}` `key=None` `move=None`

Expected: s3b → MATCH

### Case 20 — state s3b (Destination picker - text typed (suggestions listed))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s2
- Matched rules:
  - `r07-pick-destination` p=85%: destination typed -> tap the first suggestion (the city itself)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | yes | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | yes | yes | YES |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | yes | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Book your stay - hotel search form (destination, dates, occupancy) | 85% | 100% | click (find text="${dst}"~icontains #0) |

**DECISION: s2** (85% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${dst}', 'match': 'icontains', 'class': 'android.view.View', 'child_index': 0}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 21 — state s2 (Book your stay - hotel search form (destination, dates, occupancy))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s13, s3, s4, s5
- Matched rules:
  - `r04-open-destination` p=80%: at the form, before any destination was typed -> open the destination picker
  - `r08-open-dates` p=90%: destination set (typed), back at the form -> open the date picker

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | yes | yes | YES |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | yes | YES |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | yes | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | yes | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Destination search entry (text field + suggestions) | 80% | 47% | click (find text="Text search"~exact) |
| s4 — Select dates - calendar picker (months, day cells, Confirm N nights) | 90% | 53% | click (find text="Check-in"~exact) |

**DECISION: s4** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Check-in'}` `text=None` `key=None` `move=None`

Expected: s4 → MATCH

### Case 22 — state s4 (Select dates - calendar picker (months, day cells, Confirm N nights))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s4a
- Matched rules:
  - `r09-tap-start-day` p=90%: date picker open -> tap the start day in its month

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | yes | yes | YES |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4a — Select dates - start day tapped (Check-in = Check-out = start) | 90% | 100% | click (find text="${startday}"~exact) |

**DECISION: s4a** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${startday}', 'class': 'android.widget.Button', 'ancestor_text': '${startmonthyear}'}` `text=None` `key=None` `move=None`

Expected: s4a → MATCH

### Case 23 — state s4a (Select dates - start day tapped (Check-in = Check-out = start))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s4b
- Matched rules:
  - `r10-tap-end-day` p=90%: start day tapped -> tap the end day in its month

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | yes | yes | YES |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4b — Select dates - range selected (Check-in start, Check-out end) | 90% | 100% | click (find text="${endday}"~exact) |

**DECISION: s4b** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${endday}', 'class': 'android.widget.Button', 'ancestor_text': '${endmonthyear}'}` `text=None` `key=None` `move=None`

Expected: s4b → MATCH

### Case 24 — state s4b (Select dates - range selected (Check-in start, Check-out end))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s2
- Matched rules:
  - `r11-confirm-dates` p=90%: the requested range is selected -> Confirm (N nights)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | yes | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | yes | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | yes | yes | YES |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Book your stay - hotel search form (destination, dates, occupancy) | 90% | 100% | click (find text="Confirm"~prefix) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Confirm', 'match': 'prefix'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 25 — state s2 (Book your stay - hotel search form (destination, dates, occupancy))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s13, s3, s4, s5
- Matched rules:
  - `r04-open-destination` p=80%: at the form, before any destination was typed -> open the destination picker
  - `r08-open-dates` p=90%: destination set (typed), back at the form -> open the date picker
  - `r12-search` p=95%: dates confirmed, back at the form -> tap Search

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | yes | yes | YES |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | yes | YES |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | yes | YES |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | yes | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Destination search entry (text field + suggestions) | 80% | 30% | click (find text="Text search"~exact) |
| s4 — Select dates - calendar picker (months, day cells, Confirm N nights) | 90% | 34% | click (find text="Check-in"~exact) |
| s5 — Hotel search results list (Tel Aviv, Dec 10-12) | 95% | 36% | click (find text="Search"~exact) |

**DECISION: s5** (95% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Search'}` `text=None` `key=None` `move=None`

Expected: s5 → MATCH

### Case 26 — state s5 (Hotel search results list (Tel Aviv, Dec 10-12))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026`
- Options considered: finish, s14, s6, s8
- Matched rules:
  - `r13-list-done` p=80%: the results list is shown for a list request -> goal reached

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | yes | yes | yes | YES |
| `r14-open-sort` | 90% | no | yes | yes | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | yes | yes | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 80% | 100% | stay (goal reached) |

**DECISION: finish** (80% ≥ 20%)

Expected: finish → MATCH

### Case 27 — state s1 (Home (bottom tabs: Home / My Trips / Deals / More))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s12, s2
- Matched rules:
  - `r01-form` p=90%: a hotel search/book request at home -> open the search form (Hotels tab)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | yes | yes | YES |
| `r02-my-trips-res` | 90% | no | yes | yes | - |
| `r03-my-trips-cancel` | 90% | no | yes | yes | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | yes | - |
| `r08-open-dates` | 90% | yes | no | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | yes | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | no | no | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Book your stay - hotel search form (destination, dates, occupancy) | 90% | 100% | click (find text="Hotels"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Hotels'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 28 — state s2 (Book your stay - hotel search form (destination, dates, occupancy))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s13, s3, s4, s5
- Matched rules:
  - `r04-open-destination` p=80%: at the form, before any destination was typed -> open the destination picker

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | yes | yes | YES |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | no | yes | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | yes | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | no | yes | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Destination search entry (text field + suggestions) | 80% | 100% | click (find text="Text search"~exact) |

**DECISION: s3** (80% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Text search'}` `text=None` `key=None` `move=None`

Expected: s3 → MATCH

### Case 29 — state s3 (Destination search entry (text field + suggestions))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s2, s3t
- Matched rules:
  - `r05-focus-destination` p=85%: destination picker open -> tap the (invisible) webview search field to focus it

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | yes | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | yes | yes | YES |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | yes | - |
| `r08-open-dates` | 90% | yes | no | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | yes | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | no | no | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3t — Destination picker - field focused (dump-identical to s3; plan disambiguates) | 85% | 100% | click (find point="[540, 250]"~exact) |

**DECISION: s3t** (85% ≥ 20%)

Action detail: `op=click` `find={'by': 'point', 'value': [540, 250]}` `text=None` `key=None` `move=None`

Expected: s3t → MATCH

### Case 30 — state s3t (Destination picker - field focused (dump-identical to s3; plan disambiguates))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s3b
- Matched rules:
  - `r06-type-destination` p=85%: search field focused -> type the destination

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | yes | yes | YES |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | no | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | no | no | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3b — Destination picker - text typed (suggestions listed) | 85% | 100% | set_text (find point="[540, 250]"~exact + type '${dst}') |

**DECISION: s3b** (85% ≥ 20%)

Action detail: `op=set_text` `find={'by': 'point', 'value': [540, 250]}` `text=${dst}` `key=None` `move=None`

Expected: s3b → MATCH

### Case 31 — state s3b (Destination picker - text typed (suggestions listed))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s2
- Matched rules:
  - `r07-pick-destination` p=85%: destination typed -> tap the first suggestion (the city itself)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | yes | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | yes | yes | YES |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | yes | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | no | no | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Book your stay - hotel search form (destination, dates, occupancy) | 85% | 100% | click (find text="${dst}"~icontains #0) |

**DECISION: s2** (85% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${dst}', 'match': 'icontains', 'class': 'android.view.View', 'child_index': 0}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 32 — state s2 (Book your stay - hotel search form (destination, dates, occupancy))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s13, s3, s4, s5
- Matched rules:
  - `r04-open-destination` p=80%: at the form, before any destination was typed -> open the destination picker
  - `r08-open-dates` p=90%: destination set (typed), back at the form -> open the date picker

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | yes | yes | YES |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | yes | YES |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | yes | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | no | yes | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Destination search entry (text field + suggestions) | 80% | 47% | click (find text="Text search"~exact) |
| s4 — Select dates - calendar picker (months, day cells, Confirm N nights) | 90% | 53% | click (find text="Check-in"~exact) |

**DECISION: s4** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Check-in'}` `text=None` `key=None` `move=None`

Expected: s4 → MATCH

### Case 33 — state s4 (Select dates - calendar picker (months, day cells, Confirm N nights))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s4a
- Matched rules:
  - `r09-tap-start-day` p=90%: date picker open -> tap the start day in its month

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | yes | yes | YES |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | no | no | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4a — Select dates - start day tapped (Check-in = Check-out = start) | 90% | 100% | click (find text="${startday}"~exact) |

**DECISION: s4a** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${startday}', 'class': 'android.widget.Button', 'ancestor_text': '${startmonthyear}'}` `text=None` `key=None` `move=None`

Expected: s4a → MATCH

### Case 34 — state s4a (Select dates - start day tapped (Check-in = Check-out = start))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s4b
- Matched rules:
  - `r10-tap-end-day` p=90%: start day tapped -> tap the end day in its month

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | yes | yes | YES |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | no | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | no | no | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4b — Select dates - range selected (Check-in start, Check-out end) | 90% | 100% | click (find text="${endday}"~exact) |

**DECISION: s4b** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${endday}', 'class': 'android.widget.Button', 'ancestor_text': '${endmonthyear}'}` `text=None` `key=None` `move=None`

Expected: s4b → MATCH

### Case 35 — state s4b (Select dates - range selected (Check-in start, Check-out end))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s2
- Matched rules:
  - `r11-confirm-dates` p=90%: the requested range is selected -> Confirm (N nights)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | yes | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | yes | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | yes | yes | YES |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | no | no | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Book your stay - hotel search form (destination, dates, occupancy) | 90% | 100% | click (find text="Confirm"~prefix) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Confirm', 'match': 'prefix'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 36 — state s2 (Book your stay - hotel search form (destination, dates, occupancy))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s13, s3, s4, s5
- Matched rules:
  - `r04-open-destination` p=80%: at the form, before any destination was typed -> open the destination picker
  - `r08-open-dates` p=90%: destination set (typed), back at the form -> open the date picker
  - `r12-search` p=95%: dates confirmed, back at the form -> tap Search

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | yes | yes | YES |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | yes | YES |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | yes | YES |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | no | yes | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Destination search entry (text field + suggestions) | 80% | 30% | click (find text="Text search"~exact) |
| s4 — Select dates - calendar picker (months, day cells, Confirm N nights) | 90% | 34% | click (find text="Check-in"~exact) |
| s5 — Hotel search results list (Tel Aviv, Dec 10-12) | 95% | 36% | click (find text="Search"~exact) |

**DECISION: s5** (95% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Search'}` `text=None` `key=None` `move=None`

Expected: s5 → MATCH

### Case 37 — state s5 (Hotel search results list (Tel Aviv, Dec 10-12))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s14, s6, s8
- Matched rules:
  - `r13-list-done` p=80%: the results list is shown for a list request -> goal reached
  - `r14-open-sort` p=90%: a sorted-list request at the results list -> open the sort sheet

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | yes | yes | yes | YES |
| `r14-open-sort` | 90% | yes | yes | yes | YES |
| `r15-pick-sort` | 96% | yes | no | no | - |
| `r16b-sort-applied` | 95% | yes | no | yes | - |
| `r17-open-hotel` | 85% | no | yes | yes | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 80% | 47% | stay (goal reached) |
| s6 — Sort sheet (Best match / Lowest price / Highest price / Top guest ratings / Stars) | 90% | 53% | click (find text="Sort"~exact) |

**DECISION: s6** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Sort'}` `text=None` `key=None` `move=None`

Expected: s6 → MATCH

### Case 38 — state s6 (Sort sheet (Best match / Lowest price / Highest price / Top guest ratings / Stars))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s5
- Matched rules:
  - `r12-search` p=95%: dates confirmed, back at the form -> tap Search
  - `r15-pick-sort` p=96%: sort sheet open -> tap the row of the chosen criterion (outranks the sort-applied finish so the sheet never closes itself)
  - `r16b-sort-applied` p=95%: the sort sheet ran and the list is shown again: the sort is applied -> goal reached (the sorted list is the results screen with a header the webview does not always expose, so the sort status lives in the plan history)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | yes | YES |
| `r13-list-done` | 80% | yes | no | yes | - |
| `r14-open-sort` | 90% | yes | no | no | - |
| `r15-pick-sort` | 96% | yes | yes | yes | YES |
| `r16b-sort-applied` | 95% | yes | yes | yes | YES |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s5 — Hotel search results list (Tel Aviv, Dec 10-12) | 96% | 50% | click (find text="${criteria}"~exact) |
| finish —  | 95% | 50% | stay (goal reached) |

**DECISION: s5** (96% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': '${criteria}', 'min_y': 1400}` `text=None` `key=None` `move=None`

Expected: s5 → MATCH

### Case 39 — state s5 (Hotel search results list (Tel Aviv, Dec 10-12))

- Command: `List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price`
- Options considered: finish, s14, s6, s8
- Matched rules:
  - `r13-list-done` p=80%: the results list is shown for a list request -> goal reached
  - `r14-open-sort` p=90%: a sorted-list request at the results list -> open the sort sheet
  - `r16b-sort-applied` p=95%: the sort sheet ran and the list is shown again: the sort is applied -> goal reached (the sorted list is the results screen with a header the webview does not always expose, so the sort status lives in the plan history)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | yes | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | yes | no | no | - |
| `r05-focus-destination` | 85% | yes | no | no | - |
| `r06-type-destination` | 85% | yes | no | no | - |
| `r07-pick-destination` | 85% | yes | no | no | - |
| `r08-open-dates` | 90% | yes | yes | no | - |
| `r09-tap-start-day` | 90% | yes | no | no | - |
| `r10-tap-end-day` | 90% | yes | no | no | - |
| `r11-confirm-dates` | 90% | yes | no | no | - |
| `r12-search` | 95% | yes | yes | no | - |
| `r13-list-done` | 80% | yes | yes | yes | YES |
| `r14-open-sort` | 90% | yes | yes | yes | YES |
| `r15-pick-sort` | 96% | yes | no | no | - |
| `r16b-sort-applied` | 95% | yes | yes | yes | YES |
| `r17-open-hotel` | 85% | no | yes | yes | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 51% | stay (goal reached) |
| s6 — Sort sheet (Best match / Lowest price / Highest price / Top guest ratings / Stars) | 90% | 49% | click (find text="Sort"~exact) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 40 — state s1 (Home (bottom tabs: Home / My Trips / Deals / More))

- Command: `List my hotel reservations`
- Options considered: finish, s12, s2
- Matched rules:
  - `r02-my-trips-res` p=90%: list my reservations at home -> open My Trips

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | no | yes | yes | - |
| `r02-my-trips-res` | 90% | yes | yes | yes | YES |
| `r03-my-trips-cancel` | 90% | no | yes | yes | - |
| `r04-open-destination` | 80% | no | no | no | - |
| `r05-focus-destination` | 85% | no | no | no | - |
| `r06-type-destination` | 85% | no | no | no | - |
| `r07-pick-destination` | 85% | no | no | yes | - |
| `r08-open-dates` | 90% | no | no | no | - |
| `r09-tap-start-day` | 90% | no | no | no | - |
| `r10-tap-end-day` | 90% | no | no | no | - |
| `r11-confirm-dates` | 90% | no | no | yes | - |
| `r12-search` | 95% | no | no | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | yes | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s12 — My Trips - empty (No bookings, no trips!) | 90% | 100% | click (find text="My Trips"~exact) |

**DECISION: s12** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'My Trips'}` `text=None` `key=None` `move=None`

Expected: s12 → MATCH

### Case 41 — state s12 (My Trips - empty (No bookings, no trips!))

- Command: `List my hotel reservations`
- Options considered: finish
- Matched rules:
  - `r23-reservations-shown` p=95%: My Trips shown -> goal reached: read the reservation list

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | no | no | no | - |
| `r02-my-trips-res` | 90% | yes | no | no | - |
| `r03-my-trips-cancel` | 90% | no | no | no | - |
| `r04-open-destination` | 80% | no | no | no | - |
| `r05-focus-destination` | 85% | no | no | no | - |
| `r06-type-destination` | 85% | no | no | no | - |
| `r07-pick-destination` | 85% | no | no | no | - |
| `r08-open-dates` | 90% | no | no | no | - |
| `r09-tap-start-day` | 90% | no | no | no | - |
| `r10-tap-end-day` | 90% | no | no | no | - |
| `r11-confirm-dates` | 90% | no | no | no | - |
| `r12-search` | 95% | no | no | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | yes | yes | yes | YES |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 42 — state s1 (Home (bottom tabs: Home / My Trips / Deals / More))

- Command: `Cancel the Maggie reservation`
- Options considered: finish, s12, s2
- Matched rules:
  - `r03-my-trips-cancel` p=90%: a cancel request at home -> open My Trips (the reservation list)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | no | yes | yes | - |
| `r02-my-trips-res` | 90% | no | yes | yes | - |
| `r03-my-trips-cancel` | 90% | yes | yes | yes | YES |
| `r04-open-destination` | 80% | no | no | no | - |
| `r05-focus-destination` | 85% | no | no | no | - |
| `r06-type-destination` | 85% | no | no | no | - |
| `r07-pick-destination` | 85% | no | no | yes | - |
| `r08-open-dates` | 90% | no | no | no | - |
| `r09-tap-start-day` | 90% | no | no | no | - |
| `r10-tap-end-day` | 90% | no | no | no | - |
| `r11-confirm-dates` | 90% | no | no | yes | - |
| `r12-search` | 95% | no | no | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s12 — My Trips - empty (No bookings, no trips!) | 90% | 100% | click (find text="My Trips"~exact) |

**DECISION: s12** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'My Trips'}` `text=None` `key=None` `move=None`

Expected: s12 → MATCH

### Case 43 — state s12 (My Trips - empty (No bookings, no trips!))

- Command: `Cancel the Maggie reservation`
- Options considered: finish
- Matched rules:
  - (none)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-form` | 90% | no | no | no | - |
| `r02-my-trips-res` | 90% | no | no | no | - |
| `r03-my-trips-cancel` | 90% | yes | no | no | - |
| `r04-open-destination` | 80% | no | no | no | - |
| `r05-focus-destination` | 85% | no | no | no | - |
| `r06-type-destination` | 85% | no | no | no | - |
| `r07-pick-destination` | 85% | no | no | no | - |
| `r08-open-dates` | 90% | no | no | no | - |
| `r09-tap-start-day` | 90% | no | no | no | - |
| `r10-tap-end-day` | 90% | no | no | no | - |
| `r11-confirm-dates` | 90% | no | no | no | - |
| `r12-search` | 95% | no | no | no | - |
| `r13-list-done` | 80% | no | no | yes | - |
| `r14-open-sort` | 90% | no | no | no | - |
| `r15-pick-sort` | 96% | no | no | no | - |
| `r16b-sort-applied` | 95% | no | no | yes | - |
| `r17-open-hotel` | 85% | no | no | no | - |
| `r19-choose-room` | 90% | no | no | no | - |
| `r20-book-room` | 90% | no | no | no | - |
| `r21-final-step` | 90% | no | no | no | - |
| `r22-payment-ready` | 95% | no | no | yes | - |
| `r23-reservations-shown` | 95% | no | yes | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|

**ASK MODEL** — no rule fired (teacher/SLM fallback)

Expected: ask_model → MATCH

## Model-fallback cases (where the concept hands over)

- Case 43 (Cancel the Maggie reservation): no rule fired — ask_model
