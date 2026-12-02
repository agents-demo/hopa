# Anchor Decision Engine — Report

Generated 2026-12-01 11:16 UTC by `anchor_report.py`. App: `calandar`. Data: `graph.json` (21 states, 37 transitions), `rules.json` (30 rules), `cases.json` (46 cases). Threshold: 20%.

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
| a1 (Creation menu open (Event, Task, Birthday)) | a2 95% | a2 |
| a2 (New event editor, title empty) | a3 95% | a3 |
| a3 (New event editor, title entered) | a8 90% · a4 80% | mode-dependent |
| a4 (Date picker, calendar mode) | a5 95% | a5 |
| a5 (Date picker, text mode, date not entered) | a6 95% | a6 |
| a6 (Date picker, text mode, date entered) | a3 95% | a3 |
| s1 (Month view - current month (home)) | s3 95% · s2 90% · a1 90% | mode-dependent |
| s2 (Navigation drawer open (views, calendars, Settings)) | s4 90% · s7 90% · s6 90% | mode-dependent |
| s3 (Month view - next month) | finish 95% | finish |
| s4 (Day view - today) | finish 95% · s5 90% | mode-dependent |
| s5 (Day view - tomorrow) | finish 95% | finish |
| s6 (Schedule (agenda) view) | finish 95% | finish |
| s7 (Week view - current week) | finish 95% · s8 90% | mode-dependent |
| s8 (Week view - next week) | finish 95% | finish |

## Case-by-case details

### Case 1 — state s1 (Month view - current month (home))

- Command: `Show me the second week of next month`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r01-next-month` p=95%: a next-month week requested at the month home -> drag the grid one month forward

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | yes | yes | yes | YES |
| `r02-next-month-shown` | 95% | yes | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Month view - next month | 95% | 100% | drag (drag [1000, 1000]->[100, 1000] 1000ms) |

**DECISION: s3** (95% ≥ 20%)

Action detail: `op=drag` `find=None` `text=None` `key=None` `move={'from': [1000, 1000], 'to': [100, 1000], 'duration_ms': 1000}`

Expected: s3 → MATCH

### Case 2 — state s3 (Month view - next month)

- Command: `Show me the second week of next month`
- Options considered: finish, s1, s11
- Matched rules:
  - `r02-next-month-shown` p=95%: the next-month grid is shown: all weeks of the month are on screen -> goal reached

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | yes | no | no | - |
| `r02-next-month-shown` | 95% | yes | yes | yes | YES |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 3 — state s1 (Month view - current month (home))

- Command: `Show me the fourth week of next month`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r01-next-month` p=95%: a next-month week requested at the month home -> drag the grid one month forward

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | yes | yes | yes | YES |
| `r02-next-month-shown` | 95% | yes | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Month view - next month | 95% | 100% | drag (drag [1000, 1000]->[100, 1000] 1000ms) |

**DECISION: s3** (95% ≥ 20%)

Action detail: `op=drag` `find=None` `text=None` `key=None` `move={'from': [1000, 1000], 'to': [100, 1000], 'duration_ms': 1000}`

Expected: s3 → MATCH

### Case 4 — state s3 (Month view - next month)

- Command: `Show me the fourth week of next month`
- Options considered: finish, s1, s11
- Matched rules:
  - `r02-next-month-shown` p=95%: the next-month grid is shown: all weeks of the month are on screen -> goal reached

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | yes | no | no | - |
| `r02-next-month-shown` | 95% | yes | yes | yes | YES |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 5 — state s1 (Month view - current month (home))

- Command: `Show me the first week of next month`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r01-next-month` p=95%: a next-month week requested at the month home -> drag the grid one month forward

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | yes | yes | yes | YES |
| `r02-next-month-shown` | 95% | yes | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Month view - next month | 95% | 100% | drag (drag [1000, 1000]->[100, 1000] 1000ms) |

**DECISION: s3** (95% ≥ 20%)

Action detail: `op=drag` `find=None` `text=None` `key=None` `move={'from': [1000, 1000], 'to': [100, 1000], 'duration_ms': 1000}`

Expected: s3 → MATCH

### Case 6 — state s3 (Month view - next month)

- Command: `Show me the first week of next month`
- Options considered: finish, s1, s11
- Matched rules:
  - `r02-next-month-shown` p=95%: the next-month grid is shown: all weeks of the month are on screen -> goal reached

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | yes | no | no | - |
| `r02-next-month-shown` | 95% | yes | yes | yes | YES |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 7 — state s1 (Month view - current month (home))

- Command: `Open calendar and show me the third week of next month`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r01-next-month` p=95%: a next-month week requested at the month home -> drag the grid one month forward

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | yes | yes | yes | YES |
| `r02-next-month-shown` | 95% | yes | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Month view - next month | 95% | 100% | drag (drag [1000, 1000]->[100, 1000] 1000ms) |

**DECISION: s3** (95% ≥ 20%)

Action detail: `op=drag` `find=None` `text=None` `key=None` `move={'from': [1000, 1000], 'to': [100, 1000], 'duration_ms': 1000}`

Expected: s3 → MATCH

### Case 8 — state s3 (Month view - next month)

- Command: `Open calendar and show me the third week of next month`
- Options considered: finish, s1, s11
- Matched rules:
  - `r02-next-month-shown` p=95%: the next-month grid is shown: all weeks of the month are on screen -> goal reached

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | yes | no | no | - |
| `r02-next-month-shown` | 95% | yes | yes | yes | YES |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 9 — state s1 (Month view - current month (home))

- Command: `Do I have any events today?`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r03-today-drawer` p=90%: today's events requested at the month home -> open the navigation drawer

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | yes | yes | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | yes | yes | yes | YES |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | yes | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | yes | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Navigation drawer open (views, calendars, Settings) | 90% | 100% | click (find desc="Show Calendar List and Settings drawer"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Show Calendar List and Settings drawer'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 10 — state s2 (Navigation drawer open (views, calendars, Settings))

- Command: `Do I have any events today?`
- Options considered: finish, s1, s13, s14, s4, s6, s7
- Matched rules:
  - `r09-today-day-view` p=90%: drawer open for today -> tap Day view (opens today)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | yes | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | yes | yes | yes | YES |
| `r10-tomorrow-day-view` | 90% | no | yes | yes | - |
| `r11-weekend-week-view` | 90% | no | yes | yes | - |
| `r12-this-week-week-view` | 90% | no | yes | yes | - |
| `r13-next-week-week-view` | 90% | no | yes | yes | - |
| `r14-next-event-schedule` | 90% | no | yes | yes | - |
| `r15-today-shown` | 95% | yes | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4 — Day view - today | 90% | 100% | click (find desc="Day view"~exact) |

**DECISION: s4** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Day view'}` `text=None` `key=None` `move=None`

Expected: s4 → MATCH

### Case 11 — state s4 (Day view - today)

- Command: `Do I have any events today?`
- Options considered: finish, s2, s5
- Matched rules:
  - `r15-today-shown` p=95%: day view of today shown -> goal reached: read the day's events

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | yes | no | yes | - |
| `r04-tomorrow-drawer` | 90% | no | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | no | no | yes | - |
| `r08-next-event-drawer` | 90% | no | no | yes | - |
| `r09-today-day-view` | 90% | yes | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | yes | yes | yes | YES |
| `r16-tomorrow-swipe` | 90% | no | yes | yes | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 12 — state s1 (Month view - current month (home))

- Command: `What's on my calendar today?`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r03-today-drawer` p=90%: today's events requested at the month home -> open the navigation drawer

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | yes | yes | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | yes | yes | yes | YES |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | yes | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | yes | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Navigation drawer open (views, calendars, Settings) | 90% | 100% | click (find desc="Show Calendar List and Settings drawer"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Show Calendar List and Settings drawer'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 13 — state s2 (Navigation drawer open (views, calendars, Settings))

- Command: `What's on my calendar today?`
- Options considered: finish, s1, s13, s14, s4, s6, s7
- Matched rules:
  - `r09-today-day-view` p=90%: drawer open for today -> tap Day view (opens today)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | yes | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | yes | yes | yes | YES |
| `r10-tomorrow-day-view` | 90% | no | yes | yes | - |
| `r11-weekend-week-view` | 90% | no | yes | yes | - |
| `r12-this-week-week-view` | 90% | no | yes | yes | - |
| `r13-next-week-week-view` | 90% | no | yes | yes | - |
| `r14-next-event-schedule` | 90% | no | yes | yes | - |
| `r15-today-shown` | 95% | yes | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4 — Day view - today | 90% | 100% | click (find desc="Day view"~exact) |

**DECISION: s4** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Day view'}` `text=None` `key=None` `move=None`

Expected: s4 → MATCH

### Case 14 — state s4 (Day view - today)

- Command: `What's on my calendar today?`
- Options considered: finish, s2, s5
- Matched rules:
  - `r15-today-shown` p=95%: day view of today shown -> goal reached: read the day's events

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | yes | no | yes | - |
| `r04-tomorrow-drawer` | 90% | no | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | no | no | yes | - |
| `r08-next-event-drawer` | 90% | no | no | yes | - |
| `r09-today-day-view` | 90% | yes | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | yes | yes | yes | YES |
| `r16-tomorrow-swipe` | 90% | no | yes | yes | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 15 — state s1 (Month view - current month (home))

- Command: `Do I have any events tomorrow?`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r04-tomorrow-drawer` p=90%: tomorrow's events requested at the month home -> open the navigation drawer

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | yes | yes | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | yes | yes | yes | YES |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | yes | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | yes | no | no | - |
| `r17-tomorrow-shown` | 95% | yes | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Navigation drawer open (views, calendars, Settings) | 90% | 100% | click (find desc="Show Calendar List and Settings drawer"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Show Calendar List and Settings drawer'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 16 — state s2 (Navigation drawer open (views, calendars, Settings))

- Command: `Do I have any events tomorrow?`
- Options considered: finish, s1, s13, s14, s4, s6, s7
- Matched rules:
  - `r10-tomorrow-day-view` p=90%: drawer open for tomorrow -> tap Day view (opens today first)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | yes | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | yes | yes | - |
| `r10-tomorrow-day-view` | 90% | yes | yes | yes | YES |
| `r11-weekend-week-view` | 90% | no | yes | yes | - |
| `r12-this-week-week-view` | 90% | no | yes | yes | - |
| `r13-next-week-week-view` | 90% | no | yes | yes | - |
| `r14-next-event-schedule` | 90% | no | yes | yes | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | yes | no | no | - |
| `r17-tomorrow-shown` | 95% | yes | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4 — Day view - today | 90% | 100% | click (find desc="Day view"~exact) |

**DECISION: s4** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Day view'}` `text=None` `key=None` `move=None`

Expected: s4 → MATCH

### Case 17 — state s4 (Day view - today)

- Command: `Do I have any events tomorrow?`
- Options considered: finish, s2, s5
- Matched rules:
  - `r16-tomorrow-swipe` p=90%: day view of today shown for a tomorrow request -> swipe one day forward

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | yes | - |
| `r04-tomorrow-drawer` | 90% | yes | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | no | no | yes | - |
| `r08-next-event-drawer` | 90% | no | no | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | yes | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | yes | yes | - |
| `r16-tomorrow-swipe` | 90% | yes | yes | yes | YES |
| `r17-tomorrow-shown` | 95% | yes | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s5 — Day view - tomorrow | 90% | 100% | drag (drag [900, 1200]->[150, 1200] 400ms) |

**DECISION: s5** (90% ≥ 20%)

Action detail: `op=drag` `find=None` `text=None` `key=None` `move={'from': [900, 1200], 'to': [150, 1200], 'duration_ms': 400}`

Expected: s5 → MATCH

### Case 18 — state s5 (Day view - tomorrow)

- Command: `Do I have any events tomorrow?`
- Options considered: finish, s2, s4
- Matched rules:
  - `r17-tomorrow-shown` p=95%: day view of tomorrow shown -> goal reached: read the day's events

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | yes | - |
| `r04-tomorrow-drawer` | 90% | yes | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | no | no | yes | - |
| `r08-next-event-drawer` | 90% | no | no | yes | - |
| `r09-today-day-view` | 90% | no | no | yes | - |
| `r10-tomorrow-day-view` | 90% | yes | no | yes | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | yes | no | no | - |
| `r17-tomorrow-shown` | 95% | yes | yes | yes | YES |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 19 — state s1 (Month view - current month (home))

- Command: `What's on my calendar tomorrow?`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r04-tomorrow-drawer` p=90%: tomorrow's events requested at the month home -> open the navigation drawer

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | yes | yes | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | yes | yes | yes | YES |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | yes | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | yes | no | no | - |
| `r17-tomorrow-shown` | 95% | yes | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Navigation drawer open (views, calendars, Settings) | 90% | 100% | click (find desc="Show Calendar List and Settings drawer"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Show Calendar List and Settings drawer'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 20 — state s2 (Navigation drawer open (views, calendars, Settings))

- Command: `What's on my calendar tomorrow?`
- Options considered: finish, s1, s13, s14, s4, s6, s7
- Matched rules:
  - `r10-tomorrow-day-view` p=90%: drawer open for tomorrow -> tap Day view (opens today first)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | yes | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | yes | yes | - |
| `r10-tomorrow-day-view` | 90% | yes | yes | yes | YES |
| `r11-weekend-week-view` | 90% | no | yes | yes | - |
| `r12-this-week-week-view` | 90% | no | yes | yes | - |
| `r13-next-week-week-view` | 90% | no | yes | yes | - |
| `r14-next-event-schedule` | 90% | no | yes | yes | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | yes | no | no | - |
| `r17-tomorrow-shown` | 95% | yes | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4 — Day view - today | 90% | 100% | click (find desc="Day view"~exact) |

**DECISION: s4** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Day view'}` `text=None` `key=None` `move=None`

Expected: s4 → MATCH

### Case 21 — state s4 (Day view - today)

- Command: `What's on my calendar tomorrow?`
- Options considered: finish, s2, s5
- Matched rules:
  - `r16-tomorrow-swipe` p=90%: day view of today shown for a tomorrow request -> swipe one day forward

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | yes | - |
| `r04-tomorrow-drawer` | 90% | yes | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | no | no | yes | - |
| `r08-next-event-drawer` | 90% | no | no | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | yes | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | yes | yes | - |
| `r16-tomorrow-swipe` | 90% | yes | yes | yes | YES |
| `r17-tomorrow-shown` | 95% | yes | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s5 — Day view - tomorrow | 90% | 100% | drag (drag [900, 1200]->[150, 1200] 400ms) |

**DECISION: s5** (90% ≥ 20%)

Action detail: `op=drag` `find=None` `text=None` `key=None` `move={'from': [900, 1200], 'to': [150, 1200], 'duration_ms': 400}`

Expected: s5 → MATCH

### Case 22 — state s5 (Day view - tomorrow)

- Command: `What's on my calendar tomorrow?`
- Options considered: finish, s2, s4
- Matched rules:
  - `r17-tomorrow-shown` p=95%: day view of tomorrow shown -> goal reached: read the day's events

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | yes | - |
| `r04-tomorrow-drawer` | 90% | yes | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | no | no | yes | - |
| `r08-next-event-drawer` | 90% | no | no | yes | - |
| `r09-today-day-view` | 90% | no | no | yes | - |
| `r10-tomorrow-day-view` | 90% | yes | no | yes | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | yes | no | no | - |
| `r17-tomorrow-shown` | 95% | yes | yes | yes | YES |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 23 — state s1 (Month view - current month (home))

- Command: `Do I have any events this weekend?`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r05-weekend-drawer` p=90%: this weekend requested at the month home -> open the navigation drawer

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | yes | yes | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | yes | yes | yes | YES |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | yes | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | yes | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Navigation drawer open (views, calendars, Settings) | 90% | 100% | click (find desc="Show Calendar List and Settings drawer"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Show Calendar List and Settings drawer'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 24 — state s2 (Navigation drawer open (views, calendars, Settings))

- Command: `Do I have any events this weekend?`
- Options considered: finish, s1, s13, s14, s4, s6, s7
- Matched rules:
  - `r11-weekend-week-view` p=90%: drawer open for this weekend -> tap Week view (the weekend columns are on screen)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | yes | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | yes | yes | - |
| `r10-tomorrow-day-view` | 90% | no | yes | yes | - |
| `r11-weekend-week-view` | 90% | yes | yes | yes | YES |
| `r12-this-week-week-view` | 90% | no | yes | yes | - |
| `r13-next-week-week-view` | 90% | no | yes | yes | - |
| `r14-next-event-schedule` | 90% | no | yes | yes | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | yes | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s7 — Week view - current week | 90% | 100% | click (find desc="Week view"~exact) |

**DECISION: s7** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Week view'}` `text=None` `key=None` `move=None`

Expected: s7 → MATCH

### Case 25 — state s7 (Week view - current week)

- Command: `Do I have any events this weekend?`
- Options considered: finish, s2, s8
- Matched rules:
  - `r18-weekend-shown` p=95%: current week shown -> goal reached: the weekend columns are on screen

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | yes | - |
| `r04-tomorrow-drawer` | 90% | no | no | yes | - |
| `r05-weekend-drawer` | 90% | yes | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | no | no | yes | - |
| `r08-next-event-drawer` | 90% | no | no | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | yes | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | yes | yes | yes | YES |
| `r19-this-week-shown` | 95% | no | yes | yes | - |
| `r20-next-week-swipe` | 90% | no | yes | yes | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 26 — state s1 (Month view - current month (home))

- Command: `Show me this week's events?`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r06-this-week-drawer` p=90%: this week's events requested at the month home -> open the navigation drawer

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | yes | yes | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | yes | yes | yes | YES |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | yes | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | yes | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Navigation drawer open (views, calendars, Settings) | 90% | 100% | click (find desc="Show Calendar List and Settings drawer"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Show Calendar List and Settings drawer'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 27 — state s2 (Navigation drawer open (views, calendars, Settings))

- Command: `Show me this week's events?`
- Options considered: finish, s1, s13, s14, s4, s6, s7
- Matched rules:
  - `r12-this-week-week-view` p=90%: drawer open for this week -> tap Week view

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | yes | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | yes | yes | - |
| `r10-tomorrow-day-view` | 90% | no | yes | yes | - |
| `r11-weekend-week-view` | 90% | no | yes | yes | - |
| `r12-this-week-week-view` | 90% | yes | yes | yes | YES |
| `r13-next-week-week-view` | 90% | no | yes | yes | - |
| `r14-next-event-schedule` | 90% | no | yes | yes | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | yes | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s7 — Week view - current week | 90% | 100% | click (find desc="Week view"~exact) |

**DECISION: s7** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Week view'}` `text=None` `key=None` `move=None`

Expected: s7 → MATCH

### Case 28 — state s7 (Week view - current week)

- Command: `Show me this week's events?`
- Options considered: finish, s2, s8
- Matched rules:
  - `r19-this-week-shown` p=95%: current week shown -> goal reached: read the week's events

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | yes | - |
| `r04-tomorrow-drawer` | 90% | no | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | yes | no | yes | - |
| `r07-next-week-drawer` | 90% | no | no | yes | - |
| `r08-next-event-drawer` | 90% | no | no | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | yes | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | yes | yes | - |
| `r19-this-week-shown` | 95% | yes | yes | yes | YES |
| `r20-next-week-swipe` | 90% | no | yes | yes | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 29 — state s1 (Month view - current month (home))

- Command: `Show me events next week`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r07-next-week-drawer` p=90%: next week's events requested at the month home -> open the navigation drawer

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | yes | yes | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | yes | yes | yes | YES |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | yes | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | yes | no | no | - |
| `r21-next-week-shown` | 95% | yes | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Navigation drawer open (views, calendars, Settings) | 90% | 100% | click (find desc="Show Calendar List and Settings drawer"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Show Calendar List and Settings drawer'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 30 — state s2 (Navigation drawer open (views, calendars, Settings))

- Command: `Show me events next week`
- Options considered: finish, s1, s13, s14, s4, s6, s7
- Matched rules:
  - `r13-next-week-week-view` p=90%: drawer open for next week -> tap Week view (this week first)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | yes | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | yes | yes | - |
| `r10-tomorrow-day-view` | 90% | no | yes | yes | - |
| `r11-weekend-week-view` | 90% | no | yes | yes | - |
| `r12-this-week-week-view` | 90% | no | yes | yes | - |
| `r13-next-week-week-view` | 90% | yes | yes | yes | YES |
| `r14-next-event-schedule` | 90% | no | yes | yes | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | yes | no | no | - |
| `r21-next-week-shown` | 95% | yes | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s7 — Week view - current week | 90% | 100% | click (find desc="Week view"~exact) |

**DECISION: s7** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Week view'}` `text=None` `key=None` `move=None`

Expected: s7 → MATCH

### Case 31 — state s7 (Week view - current week)

- Command: `Show me events next week`
- Options considered: finish, s2, s8
- Matched rules:
  - `r20-next-week-swipe` p=90%: current week shown for a next-week request -> swipe one week forward

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | yes | - |
| `r04-tomorrow-drawer` | 90% | no | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | yes | no | yes | - |
| `r08-next-event-drawer` | 90% | no | no | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | yes | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | yes | yes | - |
| `r19-this-week-shown` | 95% | no | yes | yes | - |
| `r20-next-week-swipe` | 90% | yes | yes | yes | YES |
| `r21-next-week-shown` | 95% | yes | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s8 — Week view - next week | 90% | 100% | drag (drag [900, 1200]->[150, 1200] 400ms) |

**DECISION: s8** (90% ≥ 20%)

Action detail: `op=drag` `find=None` `text=None` `key=None` `move={'from': [900, 1200], 'to': [150, 1200], 'duration_ms': 400}`

Expected: s8 → MATCH

### Case 32 — state s8 (Week view - next week)

- Command: `Show me events next week`
- Options considered: finish, s2, s7
- Matched rules:
  - `r21-next-week-shown` p=95%: next week shown -> goal reached: read the week's events

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | yes | - |
| `r04-tomorrow-drawer` | 90% | no | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | yes | no | yes | - |
| `r08-next-event-drawer` | 90% | no | no | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | yes | - |
| `r12-this-week-week-view` | 90% | no | no | yes | - |
| `r13-next-week-week-view` | 90% | yes | no | yes | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | yes | no | no | - |
| `r21-next-week-shown` | 95% | yes | yes | yes | YES |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 33 — state s1 (Month view - current month (home))

- Command: `When is my next appointment?`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r08-next-event-drawer` p=90%: the next appointment/meeting requested at the month home -> open the navigation drawer

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | yes | yes | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | yes | yes | yes | YES |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | yes | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | yes | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Navigation drawer open (views, calendars, Settings) | 90% | 100% | click (find desc="Show Calendar List and Settings drawer"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Show Calendar List and Settings drawer'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 34 — state s2 (Navigation drawer open (views, calendars, Settings))

- Command: `When is my next appointment?`
- Options considered: finish, s1, s13, s14, s4, s6, s7
- Matched rules:
  - `r14-next-event-schedule` p=90%: drawer open for the next appointment/meeting -> tap Schedule view (the agenda lists what is next)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | yes | no | no | - |
| `r09-today-day-view` | 90% | no | yes | yes | - |
| `r10-tomorrow-day-view` | 90% | no | yes | yes | - |
| `r11-weekend-week-view` | 90% | no | yes | yes | - |
| `r12-this-week-week-view` | 90% | no | yes | yes | - |
| `r13-next-week-week-view` | 90% | no | yes | yes | - |
| `r14-next-event-schedule` | 90% | yes | yes | yes | YES |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | yes | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s6 — Schedule (agenda) view | 90% | 100% | click (find desc="Schedule view"~exact) |

**DECISION: s6** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Schedule view'}` `text=None` `key=None` `move=None`

Expected: s6 → MATCH

### Case 35 — state s6 (Schedule (agenda) view)

- Command: `When is my next appointment?`
- Options considered: finish, s12, s2
- Matched rules:
  - `r22-next-event-shown` p=95%: schedule (agenda) shown -> goal reached: the next appointment/meeting is the top of the list

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | yes | - |
| `r04-tomorrow-drawer` | 90% | no | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | no | no | yes | - |
| `r08-next-event-drawer` | 90% | yes | no | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | yes | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | yes | yes | yes | YES |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 36 — state s1 (Month view - current month (home))

- Command: `When is my next meeting?`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r08-next-event-drawer` p=90%: the next appointment/meeting requested at the month home -> open the navigation drawer

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | yes | yes | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | yes | yes | yes | YES |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | yes | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | yes | no | yes | - |
| `r23-add-event-fab` | 90% | no | yes | yes | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Navigation drawer open (views, calendars, Settings) | 90% | 100% | click (find desc="Show Calendar List and Settings drawer"~exact) |

**DECISION: s2** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Show Calendar List and Settings drawer'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 37 — state s2 (Navigation drawer open (views, calendars, Settings))

- Command: `When is my next meeting?`
- Options considered: finish, s1, s13, s14, s4, s6, s7
- Matched rules:
  - `r14-next-event-schedule` p=90%: drawer open for the next appointment/meeting -> tap Schedule view (the agenda lists what is next)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | yes | no | no | - |
| `r09-today-day-view` | 90% | no | yes | yes | - |
| `r10-tomorrow-day-view` | 90% | no | yes | yes | - |
| `r11-weekend-week-view` | 90% | no | yes | yes | - |
| `r12-this-week-week-view` | 90% | no | yes | yes | - |
| `r13-next-week-week-view` | 90% | no | yes | yes | - |
| `r14-next-event-schedule` | 90% | yes | yes | yes | YES |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | yes | no | yes | - |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s6 — Schedule (agenda) view | 90% | 100% | click (find desc="Schedule view"~exact) |

**DECISION: s6** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Schedule view'}` `text=None` `key=None` `move=None`

Expected: s6 → MATCH

### Case 38 — state s6 (Schedule (agenda) view)

- Command: `When is my next meeting?`
- Options considered: finish, s12, s2
- Matched rules:
  - `r22-next-event-shown` p=95%: schedule (agenda) shown -> goal reached: the next appointment/meeting is the top of the list

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | yes | - |
| `r04-tomorrow-drawer` | 90% | no | no | yes | - |
| `r05-weekend-drawer` | 90% | no | no | yes | - |
| `r06-this-week-drawer` | 90% | no | no | yes | - |
| `r07-next-week-drawer` | 90% | no | no | yes | - |
| `r08-next-event-drawer` | 90% | yes | no | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | yes | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | yes | yes | yes | YES |
| `r23-add-event-fab` | 90% | no | no | no | - |
| `r24-add-event-event-option` | 95% | no | no | no | - |
| `r25-add-event-title` | 95% | no | no | no | - |
| `r26-add-event-open-picker` | 80% | no | no | no | - |
| `r27-add-event-toggle` | 95% | no | no | no | - |
| `r28-add-event-type-date` | 95% | no | no | no | - |
| `r29-add-event-ok` | 95% | no | no | no | - |
| `r30-add-event-save` | 90% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 39 — state s1 (Month view - current month (home))

- Command: `Open calendar and add my birthday in 2/7/2027`
- Options considered: a1, finish, s2, s3, s9
- Matched rules:
  - `r23-add-event-fab` p=90%: an add-event request at the month home: tap the creation menu (FAB)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | yes | yes | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | yes | yes | - |
| `r04-tomorrow-drawer` | 90% | no | yes | yes | - |
| `r05-weekend-drawer` | 90% | no | yes | yes | - |
| `r06-this-week-drawer` | 90% | no | yes | yes | - |
| `r07-next-week-drawer` | 90% | no | yes | yes | - |
| `r08-next-event-drawer` | 90% | no | yes | yes | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | yes | yes | yes | YES |
| `r24-add-event-event-option` | 95% | yes | no | no | - |
| `r25-add-event-title` | 95% | yes | no | no | - |
| `r26-add-event-open-picker` | 80% | yes | no | no | - |
| `r27-add-event-toggle` | 95% | yes | no | no | - |
| `r28-add-event-type-date` | 95% | yes | no | no | - |
| `r29-add-event-ok` | 95% | yes | no | no | - |
| `r30-add-event-save` | 90% | yes | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| a1 — Creation menu open (Event, Task, Birthday) | 90% | 100% | click (find desc="Creation menu"~exact) |

**DECISION: a1** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Creation menu'}` `text=None` `key=None` `move=None`

Expected: a1 → MATCH

### Case 40 — state a1 (Creation menu open (Event, Task, Birthday))

- Command: `Open calendar and add my birthday in 2/7/2027`
- Options considered: a2, finish
- Matched rules:
  - `r24-add-event-event-option` p=95%: creation menu open: tap Event

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | yes | no | no | - |
| `r24-add-event-event-option` | 95% | yes | yes | yes | YES |
| `r25-add-event-title` | 95% | yes | no | no | - |
| `r26-add-event-open-picker` | 80% | yes | no | no | - |
| `r27-add-event-toggle` | 95% | yes | no | no | - |
| `r28-add-event-type-date` | 95% | yes | no | no | - |
| `r29-add-event-ok` | 95% | yes | no | no | - |
| `r30-add-event-save` | 90% | yes | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| a2 — New event editor, title empty | 95% | 100% | click (find text="Event"~exact) |

**DECISION: a2** (95% ≥ 20%)

Action detail: `op=click` `find={'by': 'text', 'value': 'Event', 'tap': 'clickable_ancestor'}` `text=None` `key=None` `move=None`

Expected: a2 → MATCH

### Case 41 — state a2 (New event editor, title empty)

- Command: `Open calendar and add my birthday in 2/7/2027`
- Options considered: a3, finish
- Matched rules:
  - `r25-add-event-title` p=95%: event editor open: type the title

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | yes | no | no | - |
| `r24-add-event-event-option` | 95% | yes | no | no | - |
| `r25-add-event-title` | 95% | yes | yes | yes | YES |
| `r26-add-event-open-picker` | 80% | yes | no | no | - |
| `r27-add-event-toggle` | 95% | yes | no | no | - |
| `r28-add-event-type-date` | 95% | yes | no | no | - |
| `r29-add-event-ok` | 95% | yes | no | yes | - |
| `r30-add-event-save` | 90% | yes | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| a3 — New event editor, title entered | 95% | 100% | set_text (type '${title}') |

**DECISION: a3** (95% ≥ 20%)

Action detail: `op=set_text` `find=None` `text=${title}` `key=None` `move=None`

Expected: a3 → MATCH

### Case 42 — state a3 (New event editor, title entered)

- Command: `Open calendar and add my birthday in 2/7/2027`
- Options considered: a4, a8, finish
- Matched rules:
  - `r26-add-event-open-picker` p=80%: title entered: tap the start date chip (the Save rule below outranks it after the picker ran)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | yes | no | no | - |
| `r24-add-event-event-option` | 95% | yes | no | no | - |
| `r25-add-event-title` | 95% | yes | no | no | - |
| `r26-add-event-open-picker` | 80% | yes | yes | yes | YES |
| `r27-add-event-toggle` | 95% | yes | no | no | - |
| `r28-add-event-type-date` | 95% | yes | no | no | - |
| `r29-add-event-ok` | 95% | yes | no | no | - |
| `r30-add-event-save` | 90% | yes | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| a4 — Date picker, calendar mode | 80% | 100% | click (find desc="Start date:"~prefix) |

**DECISION: a4** (80% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Start date:', 'match': 'prefix'}` `text=None` `key=None` `move=None`

Expected: a4 → MATCH

### Case 43 — state a4 (Date picker, calendar mode)

- Command: `Open calendar and add my birthday in 2/7/2027`
- Options considered: a5, finish
- Matched rules:
  - `r27-add-event-toggle` p=95%: date picker open: switch to the text input mode

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | yes | no | no | - |
| `r24-add-event-event-option` | 95% | yes | no | no | - |
| `r25-add-event-title` | 95% | yes | no | no | - |
| `r26-add-event-open-picker` | 80% | yes | no | no | - |
| `r27-add-event-toggle` | 95% | yes | yes | yes | YES |
| `r28-add-event-type-date` | 95% | yes | no | no | - |
| `r29-add-event-ok` | 95% | yes | no | no | - |
| `r30-add-event-save` | 90% | yes | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| a5 — Date picker, text mode, date not entered | 95% | 100% | click (find resource-id="com.google.android.calendar:id/mtrl_picker_header_toggle"~exact) |

**DECISION: a5** (95% ≥ 20%)

Action detail: `op=click` `find={'by': 'resource-id', 'value': 'com.google.android.calendar:id/mtrl_picker_header_toggle'}` `text=None` `key=None` `move=None`

Expected: a5 → MATCH

### Case 44 — state a5 (Date picker, text mode, date not entered)

- Command: `Open calendar and add my birthday in 2/7/2027`
- Options considered: a6, finish
- Matched rules:
  - `r28-add-event-type-date` p=95%: date text field open: type the date

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | yes | no | no | - |
| `r24-add-event-event-option` | 95% | yes | no | no | - |
| `r25-add-event-title` | 95% | yes | no | no | - |
| `r26-add-event-open-picker` | 80% | yes | no | no | - |
| `r27-add-event-toggle` | 95% | yes | no | no | - |
| `r28-add-event-type-date` | 95% | yes | yes | yes | YES |
| `r29-add-event-ok` | 95% | yes | no | no | - |
| `r30-add-event-save` | 90% | yes | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| a6 — Date picker, text mode, date entered | 95% | 100% | set_text (type '${date_input}') |

**DECISION: a6** (95% ≥ 20%)

Action detail: `op=set_text` `find=None` `text=${date_input}` `key=None` `move=None`

Expected: a6 → MATCH

### Case 45 — state a6 (Date picker, text mode, date entered)

- Command: `Open calendar and add my birthday in 2/7/2027`
- Options considered: a3, finish
- Matched rules:
  - `r29-add-event-ok` p=95%: date entered: confirm with OK (back to the editor)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | yes | no | no | - |
| `r24-add-event-event-option` | 95% | yes | no | no | - |
| `r25-add-event-title` | 95% | yes | no | yes | - |
| `r26-add-event-open-picker` | 80% | yes | no | no | - |
| `r27-add-event-toggle` | 95% | yes | no | no | - |
| `r28-add-event-type-date` | 95% | yes | no | no | - |
| `r29-add-event-ok` | 95% | yes | yes | yes | YES |
| `r30-add-event-save` | 90% | yes | yes | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| a3 — New event editor, title entered | 95% | 100% | click (find resource-id="com.google.android.calendar:id/confirm_button"~exact) |

**DECISION: a3** (95% ≥ 20%)

Action detail: `op=click` `find={'by': 'resource-id', 'value': 'com.google.android.calendar:id/confirm_button'}` `text=None` `key=None` `move=None`

Expected: a3 → MATCH

### Case 46 — state a3 (New event editor, title entered)

- Command: `Open calendar and add my birthday in 2/7/2027`
- Options considered: a4, a8, finish
- Matched rules:
  - `r26-add-event-open-picker` p=80%: title entered: tap the start date chip (the Save rule below outranks it after the picker ran)
  - `r30-add-event-save` p=90%: the date picker ran: Save the event

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-next-month` | 95% | no | no | no | - |
| `r02-next-month-shown` | 95% | no | no | yes | - |
| `r03-today-drawer` | 90% | no | no | no | - |
| `r04-tomorrow-drawer` | 90% | no | no | no | - |
| `r05-weekend-drawer` | 90% | no | no | no | - |
| `r06-this-week-drawer` | 90% | no | no | no | - |
| `r07-next-week-drawer` | 90% | no | no | no | - |
| `r08-next-event-drawer` | 90% | no | no | no | - |
| `r09-today-day-view` | 90% | no | no | no | - |
| `r10-tomorrow-day-view` | 90% | no | no | no | - |
| `r11-weekend-week-view` | 90% | no | no | no | - |
| `r12-this-week-week-view` | 90% | no | no | no | - |
| `r13-next-week-week-view` | 90% | no | no | no | - |
| `r14-next-event-schedule` | 90% | no | no | no | - |
| `r15-today-shown` | 95% | no | no | yes | - |
| `r16-tomorrow-swipe` | 90% | no | no | no | - |
| `r17-tomorrow-shown` | 95% | no | no | yes | - |
| `r18-weekend-shown` | 95% | no | no | yes | - |
| `r19-this-week-shown` | 95% | no | no | yes | - |
| `r20-next-week-swipe` | 90% | no | no | no | - |
| `r21-next-week-shown` | 95% | no | no | yes | - |
| `r22-next-event-shown` | 95% | no | no | yes | - |
| `r23-add-event-fab` | 90% | yes | no | no | - |
| `r24-add-event-event-option` | 95% | yes | no | no | - |
| `r25-add-event-title` | 95% | yes | no | no | - |
| `r26-add-event-open-picker` | 80% | yes | yes | yes | YES |
| `r27-add-event-toggle` | 95% | yes | no | no | - |
| `r28-add-event-type-date` | 95% | yes | no | no | - |
| `r29-add-event-ok` | 95% | yes | no | no | - |
| `r30-add-event-save` | 90% | yes | yes | yes | YES |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| a4 — Date picker, calendar mode | 80% | 47% | click (find desc="Start date:"~prefix) |
| a8 — Month view - event saved | 90% | 53% | click (find resource-id="com.google.android.calendar:id/save"~exact) |

**DECISION: a8** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'resource-id', 'value': 'com.google.android.calendar:id/save'}` `text=None` `key=None` `move=None`

Expected: a8 → MATCH

## Model-fallback cases (where the concept hands over)

