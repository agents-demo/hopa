# Anchor Decision Engine — Report

Generated 2026-11-23 06:36 UTC by `anchor_report.py`. App: `gmail`. Data: `graph.json` (13 states, 12 transitions), `rules.json` (15 rules), `cases.json` (17 cases). Threshold: 20%.

## How a decision is made

1. **Current state** = last element of `calls` (the UI history).
2. **Rules fire** when all three hold: the intent cue matches the command (`question_word` / `task_word` / `task_bigram`, any-of lists allowed), the progress cue matches the history (`last_call` / `history_has` / `no_calls`), and the rule's decision is among the case's `options` (available-option gate).
3. **Votes are max-aggregated** per next state.
4. **Chosen** = state with the highest RAW vote (ties keep rule order).
5. **Gate**: no rule fired, or highest raw vote < 20% → **ASK MODEL** (teacher/SLM fallback); nothing is executed blindly.
6. **Action selection**: the graph transition `current → chosen` supplies the operation + selector (`find` / `text` / `key` / `move.delta`); `anchor_replay.py` resolves the selector against the live uiautomator dump at runtime — no hard-coded coordinates.

## Summary matrix (per state, from the cases)

| Current state | Next-state scores | Outcome |
|---|---|---|
| s1 (Inbox (mail list, Compose button, search bar)) | s2 95% · s10 95% · ASK MODEL (2 cases) | mode-dependent |
| s2 (Compose - empty, To field focused) | s3 90% | s3 |
| s3 (Compose - recipient typed, suggestion list open) | s4 85% | s4 |
| s4 (Compose - recipient added as a chip, subject empty) | s5 90% | s5 |
| s5 (Compose - Subject field focused, empty) | s6 90% | s6 |
| s6 (Compose - subject typed) | s7 90% | s7 |
| s7 (Compose - body field focused, empty) | s8 90% | s8 |
| s8 (Compose - draft complete, waiting for a person to approve Send) | s9 90% · finish 15% · ASK MODEL (1 case) | mode-dependent |
| s9 (Sent - back in the mail list) | finish 95% | finish |
| s10 (Search - box focused, empty) | s11 90% | s11 |
| s11 (Search - query typed, quick results shown) | s12 90% | s12 |
| s12 (Search results list) | s13 85% | s13 |
| s13 (Email opened (conversation view)) | finish 95% | finish |

**Approval gate:** s8 → s9 (Send button) is outward-facing; the live driver stops there until a person approves (`--approve`).

## Case-by-case details

### Case 1 — state s1 (Inbox (mail list, Compose button, search bar))

- Command: `send an email to ${to} with subject ${subject} saying ${body}`
- Options considered: s10, s2
- Matched rules:
  - `r01-open-compose` p=95%: send/write command at the inbox -> tap Compose

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | yes | yes | yes | YES |
| `r02-type-recipient` | 90% | yes | no | no | - |
| `r03-pick-recipient` | 85% | yes | no | no | - |
| `r04-focus-subject` | 90% | yes | no | no | - |
| `r05-type-subject` | 90% | yes | no | no | - |
| `r06-focus-body` | 90% | yes | no | no | - |
| `r07-type-body` | 90% | yes | no | no | - |
| `r08-send` | 90% | yes | no | no | - |
| `r08b-write-only` | 15% | no | no | no | - |
| `r09-sent-done` | 95% | yes | no | no | - |
| `r10-open-search` | 95% | no | yes | yes | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s2 — Compose - empty, To field focused | 95% | 100% | click (find resource-id="com.google.android.gm:id/compose_button"~exact) |

**DECISION: s2** (95% ≥ 20%)

Action detail: `op=click` `find={'by': 'resource-id', 'value': 'com.google.android.gm:id/compose_button', 'match': 'exact'}` `text=None` `key=None` `move=None`

Expected: s2 → MATCH

### Case 2 — state s2 (Compose - empty, To field focused)

- Command: `send an email to ${to} with subject ${subject} saying ${body}`
- Options considered: finish, s3
- Matched rules:
  - `r02-type-recipient` p=90%: empty draft, To focused, command names a recipient ('to X') -> type it

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | yes | no | no | - |
| `r02-type-recipient` | 90% | yes | yes | yes | YES |
| `r03-pick-recipient` | 85% | yes | no | no | - |
| `r04-focus-subject` | 90% | yes | no | no | - |
| `r05-type-subject` | 90% | yes | no | no | - |
| `r06-focus-body` | 90% | yes | no | no | - |
| `r07-type-body` | 90% | yes | no | no | - |
| `r08-send` | 90% | yes | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | yes | no | yes | - |
| `r10-open-search` | 95% | no | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s3 — Compose - recipient typed, suggestion list open | 90% | 100% | set_text (type '${to}') |

**DECISION: s3** (90% ≥ 20%)

Action detail: `op=set_text` `find=None` `text=${to}` `key=None` `move=None`

Expected: s3 → MATCH

### Case 3 — state s3 (Compose - recipient typed, suggestion list open)

- Command: `send an email to ${to} with subject ${subject} saying ${body}`
- Options considered: finish, s4
- Matched rules:
  - `r03-pick-recipient` p=85%: recipient typed -> tap the matching suggestion so it becomes a chip

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | yes | no | no | - |
| `r02-type-recipient` | 90% | yes | no | no | - |
| `r03-pick-recipient` | 85% | yes | yes | yes | YES |
| `r04-focus-subject` | 90% | yes | no | no | - |
| `r05-type-subject` | 90% | yes | no | no | - |
| `r06-focus-body` | 90% | yes | no | no | - |
| `r07-type-body` | 90% | yes | no | no | - |
| `r08-send` | 90% | yes | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | yes | no | yes | - |
| `r10-open-search` | 95% | no | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s4 — Compose - recipient added as a chip, subject empty | 85% | 100% | click (find resource-id="com.google.android.gm:id/peoplekit_listview_contact_method"~exact #0) |

**DECISION: s4** (85% ≥ 20%)

Action detail: `op=click` `find={'by': 'resource-id', 'value': 'com.google.android.gm:id/peoplekit_listview_contact_method', 'match': 'exact', 'child_index': 0, 'tap': 'clickable_ancestor'}` `text=None` `key=None` `move=None`

Expected: s4 → MATCH

### Case 4 — state s4 (Compose - recipient added as a chip, subject empty)

- Command: `send an email to ${to} with subject ${subject} saying ${body}`
- Options considered: finish, s5
- Matched rules:
  - `r04-focus-subject` p=90%: recipient set, command has a subject -> tap Subject

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | yes | no | no | - |
| `r02-type-recipient` | 90% | yes | no | no | - |
| `r03-pick-recipient` | 85% | yes | no | no | - |
| `r04-focus-subject` | 90% | yes | yes | yes | YES |
| `r05-type-subject` | 90% | yes | no | no | - |
| `r06-focus-body` | 90% | yes | no | no | - |
| `r07-type-body` | 90% | yes | no | no | - |
| `r08-send` | 90% | yes | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | yes | no | yes | - |
| `r10-open-search` | 95% | no | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s5 — Compose - Subject field focused, empty | 90% | 100% | click (find resource-id="com.google.android.gm:id/subject"~exact) |

**DECISION: s5** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'resource-id', 'value': 'com.google.android.gm:id/subject', 'match': 'exact'}` `text=None` `key=None` `move=None`

Expected: s5 → MATCH

### Case 5 — state s5 (Compose - Subject field focused, empty)

- Command: `send an email to ${to} with subject ${subject} saying ${body}`
- Options considered: finish, s6
- Matched rules:
  - `r05-type-subject` p=90%: Subject focused -> type the subject

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | yes | no | no | - |
| `r02-type-recipient` | 90% | yes | no | no | - |
| `r03-pick-recipient` | 85% | yes | no | no | - |
| `r04-focus-subject` | 90% | yes | no | no | - |
| `r05-type-subject` | 90% | yes | yes | yes | YES |
| `r06-focus-body` | 90% | yes | no | no | - |
| `r07-type-body` | 90% | yes | no | no | - |
| `r08-send` | 90% | yes | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | yes | no | yes | - |
| `r10-open-search` | 95% | no | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s6 — Compose - subject typed | 90% | 100% | set_text (type '${subject}') |

**DECISION: s6** (90% ≥ 20%)

Action detail: `op=set_text` `find=None` `text=${subject}` `key=None` `move=None`

Expected: s6 → MATCH

### Case 6 — state s6 (Compose - subject typed)

- Command: `send an email to ${to} with subject ${subject} saying ${body}`
- Options considered: finish, s7
- Matched rules:
  - `r06-focus-body` p=90%: subject typed, command has a message ('saying ...') -> tap the body

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | yes | no | no | - |
| `r02-type-recipient` | 90% | yes | no | no | - |
| `r03-pick-recipient` | 85% | yes | no | no | - |
| `r04-focus-subject` | 90% | yes | no | no | - |
| `r05-type-subject` | 90% | yes | no | no | - |
| `r06-focus-body` | 90% | yes | yes | yes | YES |
| `r07-type-body` | 90% | yes | no | no | - |
| `r08-send` | 90% | yes | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | yes | no | yes | - |
| `r10-open-search` | 95% | no | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s7 — Compose - body field focused, empty | 90% | 100% | click (find resource-id="editor"~exact) |

**DECISION: s7** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'resource-id', 'value': 'editor', 'match': 'exact'}` `text=None` `key=None` `move=None`

Expected: s7 → MATCH

### Case 7 — state s7 (Compose - body field focused, empty)

- Command: `send an email to ${to} with subject ${subject} saying ${body}`
- Options considered: finish, s8
- Matched rules:
  - `r07-type-body` p=90%: body focused -> type the message

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | yes | no | no | - |
| `r02-type-recipient` | 90% | yes | no | no | - |
| `r03-pick-recipient` | 85% | yes | no | no | - |
| `r04-focus-subject` | 90% | yes | no | no | - |
| `r05-type-subject` | 90% | yes | no | no | - |
| `r06-focus-body` | 90% | yes | no | no | - |
| `r07-type-body` | 90% | yes | yes | yes | YES |
| `r08-send` | 90% | yes | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | yes | no | yes | - |
| `r10-open-search` | 95% | no | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s8 — Compose - draft complete, waiting for a person to approve Send | 90% | 100% | set_text (type '${body}') |

**DECISION: s8** (90% ≥ 20%)

Action detail: `op=set_text` `find=None` `text=${body}` `key=None` `move=None`

Expected: s8 → MATCH

### Case 8 — state s8 (Compose - draft complete, waiting for a person to approve Send)

- Command: `send an email to ${to} with subject ${subject} saying ${body}`
- Options considered: finish, s9
- Matched rules:
  - `r08-send` p=90%: draft complete and the command says send -> Send (the graph requires a person's approval first)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | yes | no | no | - |
| `r02-type-recipient` | 90% | yes | no | no | - |
| `r03-pick-recipient` | 85% | yes | no | no | - |
| `r04-focus-subject` | 90% | yes | no | no | - |
| `r05-type-subject` | 90% | yes | no | no | - |
| `r06-focus-body` | 90% | yes | no | no | - |
| `r07-type-body` | 90% | yes | no | no | - |
| `r08-send` | 90% | yes | yes | yes | YES |
| `r08b-write-only` | 15% | no | yes | yes | - |
| `r09-sent-done` | 95% | yes | no | yes | - |
| `r10-open-search` | 95% | no | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s9 — Sent - back in the mail list | 90% | 100% | click (find desc="Send"~exact) |

**DECISION: s9** (90% ≥ 20%)

Action detail: `op=click` `find={'by': 'desc', 'value': 'Send', 'match': 'exact'}` `text=None` `key=None` `move=None`

Expected: s9 → MATCH

### Case 9 — state s9 (Sent - back in the mail list)

- Command: `send an email to ${to} with subject ${subject} saying ${body}`
- Options considered: finish
- Matched rules:
  - `r09-sent-done` p=95%: back in the mail list after Send -> goal reached

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | yes | no | no | - |
| `r02-type-recipient` | 90% | yes | no | no | - |
| `r03-pick-recipient` | 85% | yes | no | no | - |
| `r04-focus-subject` | 90% | yes | no | no | - |
| `r05-type-subject` | 90% | yes | no | no | - |
| `r06-focus-body` | 90% | yes | no | no | - |
| `r07-type-body` | 90% | yes | no | no | - |
| `r08-send` | 90% | yes | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | yes | yes | yes | YES |
| `r10-open-search` | 95% | no | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 10 — state s8 (Compose - draft complete, waiting for a person to approve Send)

- Command: `write an email to ${to} with subject ${subject} saying ${body}`
- Options considered: finish, s9
- Matched rules:
  - `r08b-write-only` p=15%: write/compose without 'send' -> weak vote to stop at the draft; below the gate, so the model decides

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | yes | no | no | - |
| `r02-type-recipient` | 90% | yes | no | no | - |
| `r03-pick-recipient` | 85% | yes | no | no | - |
| `r04-focus-subject` | 90% | yes | no | no | - |
| `r05-type-subject` | 90% | yes | no | no | - |
| `r06-focus-body` | 90% | yes | no | no | - |
| `r07-type-body` | 90% | yes | no | no | - |
| `r08-send` | 90% | no | yes | yes | - |
| `r08b-write-only` | 15% | yes | yes | yes | YES |
| `r09-sent-done` | 95% | no | no | yes | - |
| `r10-open-search` | 95% | no | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 15% | 100% | stay (goal reached) |

**ASK MODEL** — max vote 15% < 20% (teacher/SLM fallback)

Expected: ask_model → MATCH

### Case 11 — state s1 (Inbox (mail list, Compose button, search bar))

- Command: `find the email from ${query}`
- Options considered: s10, s2
- Matched rules:
  - `r10-open-search` p=95%: find/search command at the inbox -> tap the search bar

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | no | yes | yes | - |
| `r02-type-recipient` | 90% | no | no | no | - |
| `r03-pick-recipient` | 85% | no | no | no | - |
| `r04-focus-subject` | 90% | no | no | no | - |
| `r05-type-subject` | 90% | no | no | no | - |
| `r06-focus-body` | 90% | no | no | no | - |
| `r07-type-body` | 90% | no | no | no | - |
| `r08-send` | 90% | no | no | no | - |
| `r08b-write-only` | 15% | no | no | no | - |
| `r09-sent-done` | 95% | no | no | no | - |
| `r10-open-search` | 95% | yes | yes | yes | YES |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | yes | no | no | - |
| `r13-open-first` | 85% | yes | no | no | - |
| `r14-opened-done` | 95% | yes | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s10 — Search - box focused, empty | 95% | 100% | click (find resource-id="com.google.android.gm:id/open_search"~exact) |

**DECISION: s10** (95% ≥ 20%)

Action detail: `op=click` `find={'by': 'resource-id', 'value': 'com.google.android.gm:id/open_search', 'match': 'exact'}` `text=None` `key=None` `move=None`

Expected: s10 → MATCH

### Case 12 — state s10 (Search - box focused, empty)

- Command: `find the email from ${query}`
- Options considered: finish, s11
- Matched rules:
  - `r11-type-query` p=90%: search focused, command names what to look for -> type it

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | no | no | no | - |
| `r02-type-recipient` | 90% | no | no | no | - |
| `r03-pick-recipient` | 85% | no | no | no | - |
| `r04-focus-subject` | 90% | no | no | no | - |
| `r05-type-subject` | 90% | no | no | no | - |
| `r06-focus-body` | 90% | no | no | no | - |
| `r07-type-body` | 90% | no | no | no | - |
| `r08-send` | 90% | no | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | no | no | yes | - |
| `r10-open-search` | 95% | yes | no | no | - |
| `r11-type-query` | 90% | yes | yes | yes | YES |
| `r12-submit-search` | 90% | yes | no | no | - |
| `r13-open-first` | 85% | yes | no | no | - |
| `r14-opened-done` | 95% | yes | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s11 — Search - query typed, quick results shown | 90% | 100% | set_text (type '${query}') |

**DECISION: s11** (90% ≥ 20%)

Action detail: `op=set_text` `find=None` `text=${query}` `key=None` `move=None`

Expected: s11 → MATCH

### Case 13 — state s11 (Search - query typed, quick results shown)

- Command: `find the email from ${query}`
- Options considered: finish, s12
- Matched rules:
  - `r12-submit-search` p=90%: query typed -> press Enter for the full results list

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | no | no | no | - |
| `r02-type-recipient` | 90% | no | no | no | - |
| `r03-pick-recipient` | 85% | no | no | no | - |
| `r04-focus-subject` | 90% | no | no | no | - |
| `r05-type-subject` | 90% | no | no | no | - |
| `r06-focus-body` | 90% | no | no | no | - |
| `r07-type-body` | 90% | no | no | no | - |
| `r08-send` | 90% | no | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | no | no | yes | - |
| `r10-open-search` | 95% | yes | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | yes | yes | yes | YES |
| `r13-open-first` | 85% | yes | no | no | - |
| `r14-opened-done` | 95% | yes | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s12 — Search results list | 90% | 100% | press (press ENTER) |

**DECISION: s12** (90% ≥ 20%)

Action detail: `op=press` `find=None` `text=None` `key=ENTER` `move=None`

Expected: s12 → MATCH

### Case 14 — state s12 (Search results list)

- Command: `find the email from ${query}`
- Options considered: finish, s13
- Matched rules:
  - `r13-open-first` p=85%: results listed (newest first) -> open the first email

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | no | no | no | - |
| `r02-type-recipient` | 90% | no | no | no | - |
| `r03-pick-recipient` | 85% | no | no | no | - |
| `r04-focus-subject` | 90% | no | no | no | - |
| `r05-type-subject` | 90% | no | no | no | - |
| `r06-focus-body` | 90% | no | no | no | - |
| `r07-type-body` | 90% | no | no | no | - |
| `r08-send` | 90% | no | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | no | no | yes | - |
| `r10-open-search` | 95% | yes | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | yes | no | no | - |
| `r13-open-first` | 85% | yes | yes | yes | YES |
| `r14-opened-done` | 95% | yes | no | yes | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| s13 — Email opened (conversation view) | 85% | 100% | click (find resource-id="com.google.android.gm:id/viewified_conversation_item_view"~exact #0) |

**DECISION: s13** (85% ≥ 20%)

Action detail: `op=click` `find={'by': 'resource-id', 'value': 'com.google.android.gm:id/viewified_conversation_item_view', 'match': 'exact', 'child_index': 0, 'tap': 'clickable_ancestor'}` `text=None` `key=None` `move=None`

Expected: s13 → MATCH

### Case 15 — state s13 (Email opened (conversation view))

- Command: `open the latest email from ${query}`
- Options considered: finish
- Matched rules:
  - `r14-opened-done` p=95%: email opened -> goal reached

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | no | no | no | - |
| `r02-type-recipient` | 90% | no | no | no | - |
| `r03-pick-recipient` | 85% | no | no | no | - |
| `r04-focus-subject` | 90% | no | no | no | - |
| `r05-type-subject` | 90% | no | no | no | - |
| `r06-focus-body` | 90% | no | no | no | - |
| `r07-type-body` | 90% | no | no | no | - |
| `r08-send` | 90% | no | no | no | - |
| `r08b-write-only` | 15% | no | no | yes | - |
| `r09-sent-done` | 95% | no | no | yes | - |
| `r10-open-search` | 95% | yes | no | no | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | yes | no | no | - |
| `r13-open-first` | 85% | yes | no | no | - |
| `r14-opened-done` | 95% | yes | yes | yes | YES |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|
| finish —  | 95% | 100% | stay (goal reached) |

**DECISION: finish** (95% ≥ 20%)

Expected: finish → MATCH

### Case 16 — state s1 (Inbox (mail list, Compose button, search bar))

- Command: `reply to the last email`
- Options considered: s10, s2
- Matched rules:
  - (none)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | no | yes | yes | - |
| `r02-type-recipient` | 90% | yes | no | no | - |
| `r03-pick-recipient` | 85% | yes | no | no | - |
| `r04-focus-subject` | 90% | no | no | no | - |
| `r05-type-subject` | 90% | no | no | no | - |
| `r06-focus-body` | 90% | no | no | no | - |
| `r07-type-body` | 90% | no | no | no | - |
| `r08-send` | 90% | no | no | no | - |
| `r08b-write-only` | 15% | no | no | no | - |
| `r09-sent-done` | 95% | no | no | no | - |
| `r10-open-search` | 95% | no | yes | yes | - |
| `r11-type-query` | 90% | no | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | yes | no | no | - |
| `r14-opened-done` | 95% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|

**ASK MODEL** — no rule fired (teacher/SLM fallback)

Expected: ask_model → MATCH

### Case 17 — state s1 (Inbox (mail list, Compose button, search bar))

- Command: `delete all emails from ${query}`
- Options considered: s10, s2
- Matched rules:
  - (none)

Rule-by-rule trace (intent / progress / in-options):

| Rule | p | intent | progress | in-options | fires |
|---|---|---|---|---|---|
| `r01-open-compose` | 95% | no | yes | yes | - |
| `r02-type-recipient` | 90% | no | no | no | - |
| `r03-pick-recipient` | 85% | no | no | no | - |
| `r04-focus-subject` | 90% | no | no | no | - |
| `r05-type-subject` | 90% | no | no | no | - |
| `r06-focus-body` | 90% | no | no | no | - |
| `r07-type-body` | 90% | no | no | no | - |
| `r08-send` | 90% | no | no | no | - |
| `r08b-write-only` | 15% | no | no | no | - |
| `r09-sent-done` | 95% | no | no | no | - |
| `r10-open-search` | 95% | no | yes | yes | - |
| `r11-type-query` | 90% | yes | no | no | - |
| `r12-submit-search` | 90% | no | no | no | - |
| `r13-open-first` | 85% | no | no | no | - |
| `r14-opened-done` | 95% | no | no | no | - |


| Next state | Raw vote | Normalized | Action |
|---|---|---|---|

**ASK MODEL** — no rule fired (teacher/SLM fallback)

Expected: ask_model → MATCH

## Model-fallback cases (where the concept hands over)

- Case 10 (write an email to ${to} with subject ${subject} saying ${body}): max vote 15% < 20% — ask_model
- Case 16 (reply to the last email): no rule fired — ask_model
- Case 17 (delete all emails from ${query}): no rule fired — ask_model
