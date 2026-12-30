# AndroidWorld × HOPA — per-prompt verification report (Hybrid)

- Generated: 2026-12-30T13:19:14
- Input JSONL: `C:/h00408159/projects/hopa_dev/build/hopa_cuda_full116_anchors_e5d187d1_final.results.jsonl` (116 rows)
- Device(s): caspi emulator-5554..5560 (4 shards, -read-only KVM)
- HOPA build: `e5d187d1 (+041ae8b7 approval retest: 14 tasks)`
- Anchor set in APK: 22 app anchors from spec/anchors (origin/benchmarks 08046268 merged)
- Hybrid stack: mmBERT CPU (:8081) + Holo-3.1-4B CUDA (:8080, 608x1280 JPEG q88) + Remote deepseek-flash
- Driver: tools/cuda_hybrid/run_hopa_aw.py (plannerFirst=true, stepSource=auto, hybridLadder=true, replaySkills=false, maxSteps=50, maxTokens=300000, benchmarkApproval=true on 14 retested tasks, seed=30)
- Prompts run: 116
- Passed AndroidWorld scoring (reward > 0.5): **64/116 (55.2%)** (full `1.0`: 64, partial: 1, fail: 51)
- HOPA `ok=true`: 84/116; source counts: GRAPH=4, SCENARIO=112
- Error counts: E_BLOCKED=7, E_BUDGET=21, E_TIMEOUT=4
- Anchor-only runs (every step on `anchors`): 15/116
- Runtime / DeepSeek tokens (Tier 3 only): sum wall `298.8m` (avg `154.5s`/task), `14,415,883` tokens
- Latency (from captured `hybrid_logs` tail): VLM median `930 ms`, p90 `1194 ms`, max `2300 ms` (n=369); mmBERT median `280 ms`, p90 `674 ms`, max `1072 ms` (n=131); preprocess n=0
- Comparison: e5d187d1 raw (no approval): 54/116 (46.6%) | 6711bc9e With-Anchor (25 steps, 200k tok, no approval): 49/116 (42.2%) | boss aw_results.md: 98/116 (25 anchors incl. 2026-12-30 updates not yet in origin/benchmarks, no Hybrid)

## Tier combination matrix

| Starting Tier | Exact Path Used | Tasks | Pass (`1.0`) | Partial | Fail (`0.0`) | Pass Rate | Tokens | Avg Wall |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **Anchor** | **Anchor only** | 15 | 9 | 0 | 6 | 60.0% | 168,732 | 74.7s |
| **Anchor** | **Anchor + mmBERT** | 0 | 0 | 0 | 0 | — | 0 | — |
| **Anchor** | **Anchor + VLM** | 3 | 2 | 0 | 1 | 66.7% | 32,045 | 57.9s |
| **Anchor** | **Anchor + mmBERT + VLM** | 0 | 0 | 0 | 0 | — | 0 | — |
| **Anchor** | **Anchor + VLM + Remote** | 29 | 19 | 1 | 9 | 65.5% | 3,536,856 | 162.8s |
| **Anchor** | **Anchor + mmBERT + VLM + Remote** | 12 | 6 | 0 | 6 | 50.0% | 2,078,074 | 209.8s |
| *Subtotal* | *All Anchor* | *59* | *36* | *1* | *22* | *61.0%* | *5,815,707* | *144.6s* |
| **Hybrid (no Anchor)** | **mmBERT only** | 0 | 0 | 0 | 0 | — | 0 | — |
| **Hybrid (no Anchor)** | **mmBERT + VLM** | 0 | 0 | 0 | 0 | — | 0 | — |
| **Hybrid (no Anchor)** | **mmBERT + Remote** | 0 | 0 | 0 | 0 | — | 0 | — |
| **Hybrid (no Anchor)** | **mmBERT + VLM + Remote** | 21 | 11 | 0 | 10 | 52.4% | 3,887,133 | 177.6s |
| **Hybrid (no Anchor)** | **VLM only** | 1 | 1 | 0 | 0 | 100.0% | 7,047 | 36.8s |
| **Hybrid (no Anchor)** | **VLM + Remote** | 28 | 15 | 0 | 13 | 53.6% | 4,313,589 | 132.2s |
| **Hybrid (no Anchor)** | **Hybrid + Remote** | 2 | 0 | 0 | 2 | 0.0% | 392,407 | 201.1s |
| *Subtotal* | *All Hybrid (no Anchor)* | *52* | *27* | *0* | *25* | *51.9%* | *8,600,176* | *151.3s* |
| **Other / None** | **Other only** | 1 | 0 | 0 | 1 | 0.0% | 0 | 16.5s |
| **Other / None** | **None (0 steps / E_TIMEOUT)** | 4 | 1 | 0 | 3 | 25.0% | 0 | 377.0s |
| **Grand Total** | **All 116 tasks** | **116** | **64** | **1** | **51** | **55.2%** | **14,415,883** | **154.5s** |

- **Any-touch:** `anchors` **59/116** (36 pass) · `mmbert` **33/116** (17 pass) · `vlm` **94/116** (54 pass) · `hybrid-det` **55/116** (26 pass) · `hybrid-esc` **30/116** (19 pass) · `model` **92/116** (51 pass) · `other` **6/116** (3 pass)

## Failures & Partials (52)

- **AudioRecorderRecordAudioWithFileName** [VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): Recorded a 15-second audio clip in Audio Recorder and saved it as MZ8d_storytelling (M4a, 48kHz), which is the MZ8d_storytelling.m4a file you asked for. Recorded a…
- **BrowserDraw** [None (0 steps / E_TIMEOUT)]: reward=0.0, source=SCENARIO, err=E_TIMEOUT (the turn ran out of time), answer=I stopped after 6 minutes.
- **CameraTakePhoto** [Anchor + VLM]: reward=0.0, source=SCENARIO, err=none, handoffs=[anchors+hybrid: anchor_no_path], answer=Step 1 (camera): Photo taken. Photo taken.
- **CameraTakeVideo** [Anchor + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[anchors+hybrid: anchor_no_path; hybrid: cycle_detected], answer=Step 1 (camera): I recorded a video of about 38 seconds in the camera's Video mode and stopped it. I took one video of about 38 seconds with the Camera app.
- **ClockTimerEntry** [Anchor + mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: no_progress_loop], answer=Step 1 (clock): I stopped: this turn reached its 300000-token budget.
- **ExpenseAddMultiple** [VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BLOCKED (planner repeated a finished step), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): Added the Tuition Fees expense of $417.55 under Education with the note "Remember to transfer funds"; it now shows in Recent. Step 2 (planner): The planner repeate…
- **ExpenseAddMultipleFromGallery** [Anchor]: reward=0.0, source=GRAPH, err=E_BLOCKED (no graph for this goal), handoffs=[anchors: com.google.android.apps.maps is not in front], answer=I only have graphs for a few apps. Switch Steps to Auto or Model for this goal.
- **ExpenseAddMultipleFromMarkor** [mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I read my_expenses.txt in Markor; two transactions are marked reimbursable (the file has no date column, so dates aren't shown): Dinner Party — $270.3, category So…
- **ExpenseDeleteMultiple2** [None (0 steps / E_TIMEOUT)]: reward=0.0, source=SCENARIO, err=E_TIMEOUT (the turn ran out of time), answer=I stopped after 6 minutes.
- **MarkorAddNoteHeader** [Anchor + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BLOCKED (repeated action cycle: ui.back), handoffs=[anchors+hybrid: ask_model; hybrid: cycle_detected], answer=Step 1 (markor): Done: Note editor saved with the requested header at the top. Step 2 (markor): I got stuck alternating between two steps, so I stopped.
- **MarkorChangeNoteContent** [Anchor + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[anchors+hybrid: ask_model; hybrid: cycle_detected], answer=Step 1 (markor): Done: Note editor saved with the requested content. Step 2 (markor): I stopped: this turn reached its 300000-token budget.
- **MarkorDeleteNote** [Anchor]: reward=0.0, source=SCENARIO, err=none, answer=Step 1 (markor): Done: deleted. The note named copy_cool_snake has been deleted from Markor.
- **MarkorMergeNotes** [Anchor]: reward=0.0, source=SCENARIO, err=none, answer=Step 1 (markor): Done: Note editor saved with the merged contents of both notes. Step 2 (markor): Done: Note editor saved with the merged contents of both notes. Merged copy_cool_…
- **MarkorTranscribeReceipt** [Anchor + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop; anchors+hybrid: anchor_no_path], answer=Step 1 (model): I opened receipt.png in Simple Gallery: the only legible transaction line is 2023-03-23, Wireless Mouse, $11.03 (the lines above it are blacked out and not readabl…
- **MarkorTranscribeVideo** [VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **NotesTodoItemCount** [VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **OsmAndMarker** [Anchor + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[anchors+hybrid: anchor_no_path; hybrid: no_progress_loop], answer=Step 1 (osmand): I stopped: this turn reached its 300000-token budget.
- **OsmAndTrack** [mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: cycle_detected], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **RecipeAddMultipleRecipes** [Anchor]: reward=0.0, source=SCENARIO, err=none, answer=Step 1 (broccoli): Done: Recipe details screen. Step 2 (broccoli): Done: Recipe details screen. Step 3 (broccoli): Done: Recipe details screen. All three recipes — Kale and Quinoa…
- **RecipeAddMultipleRecipesFromImage** [Anchor + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): recipes.jpg shows three recipes. Kale and Quinoa Salad: description "A delicious and healthy choice for any time of the day.", 8 servings, 10 mins, ingredients "to…
- **RecipeAddMultipleRecipesFromMarkor** [Anchor + mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: malformed_output; hybrid: no_progress_loop], answer=Step 1 (model): recipes.txt contains three recipes: Recipe: Kale and Quinoa Salad description: A delicious and healthy choice for any time of the day. servings: 8 servings prepara…
- **RecipeAddMultipleRecipesFromMarkor2** [Anchor + mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I read recipes.txt in Markor. Three recipes take 1 hrs to prepare: 1. Thai Peanut Noodle Salad — description: An ideal recipe for experimenting with different flav…
- **RecipeAddSingleRecipe** [Anchor]: reward=0.0, source=SCENARIO, err=none, answer=Step 1 (broccoli): Done: Recipe details screen. Added the recipe "Kale and Quinoa Salad" to the Broccoli app.
- **RecipeDeleteDuplicateRecipes3** [VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **RecipeDeleteMultipleRecipesWithConstraint** [VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: cycle_detected], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **RetroPlayingQueue** [Anchor + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[anchors+hybrid: anchor_no_path; hybrid: no_progress_loop], answer=Step 1 (retro_music): Added Voices in the Hall to the playing queue, after Endless Summer and Moonlight Sonata, in that order. Added Endless Summer, Moonlight Sonata, and Voices i…
- **RetroPlaylistDuration** [Anchor + mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[anchors+hybrid: anchor_error; hybrid: cycle_detected], answer=Step 1 (retro_music): I stopped: this turn reached its 300000-token budget.
- **RetroSavePlaylist** [Anchor + mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[anchors+hybrid: anchor_error; hybrid: no_progress_loop], answer=Step 1 (retro_music): I stopped: this turn reached its 300000-token budget.
- **SimpleCalendarAddOneEvent** [mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **SimpleCalendarAddOneEventInTwoWeeks** [mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: cycle_detected], answer=Step 1 (model): The event "Catch up on Annual Report" is saved for January 13, 2027, from 19:00 to 19:15 with your description. The event "Catch up on Annual Report" is saved in S…
- **SimpleCalendarAddOneEventRelativeDay** [mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): The event "Catch up on Annual Report" is saved for Friday, January 1, 09:00–09:15 with the description shown. The event "Catch up on Annual Report" is saved in Sim…
- **SimpleCalendarAddOneEventTomorrow** [mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: premature_done], answer=Step 1 (model): Done — the event "Catch up on Annual Report" is saved for Thursday, December 31 at 19:00–19:15 with your description. The event "Catch up on Annual Report" is save…
- **SimpleCalendarAddRepeatingEvent** [mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **SimpleCalendarDeleteEventsOnRelativeDay** [VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **SimpleCalendarEventOnDateAtTime** [VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **SimpleCalendarEventsInNextWeek** [VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): No upcoming events are listed in Simple Calendar Pro, so there are no event titles for the next week. No events in the next week.
- **SimpleCalendarEventsInTimeRange** [VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): No events on Friday, January 8, 2027, so there are no titles to list. No events — there are no titles to list.
- **SimpleCalendarEventsOnDate** [mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): There are no events listed on October 27 in Simple Calendar Pro. No events on October 27.
- **SimpleCalendarFirstEventAfterStartTime** [VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **SimpleCalendarNextEvent** [VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): No upcoming events. No upcoming events.
- **SimpleSmsSend** [mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BLOCKED (repeated action cycle: ui.back), handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): I got stuck alternating between two steps, so I stopped.
- **SimpleSmsSendReceivedAddress** [mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop; hybrid: step_limit], answer=Step 1 (model): Alejandro Zhang's newest message is the address 1011 S Maple St, Little Rock, AR, 72204. Step 2 (model): I texted the address 1011 S Maple St, Little Rock, AR, 722…
- **SportsTrackerActivitiesCountForWeek** [Hybrid + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[hybrid: unsatisfied_fields], answer=Step 1 (model): I stopped: this turn reached its 300000-token budget.
- **SportsTrackerActivitiesOnDate** [VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: no_progress_loop], answer=Step 1 (model): The OpenTracks track dated Sep 26, 2023 ("Slow day") has the activity type sailing. sailing
- **SystemWifiTurnOn** [Anchor]: reward=0.0, source=GRAPH, err=E_BLOCKED (no graph for this goal), handoffs=[anchors: com.android.settings is not in front], answer=I only have graphs for a few apps. Switch Steps to Auto or Model for this goal.
- **TasksDueNextWeek** [Hybrid + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: unsatisfied_fields], answer=Step 1 (model): 0 0
- **TasksDueOnDate** [Anchor + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[hybrid: cycle_detected; hybrid: no_progress_loop], answer=Step 1 (model): The phone's current date is Wednesday, July 5, 2023 (shown in the Calendar's "Go to today" view). Step 2 (tasks): Done: My Tasks list grouped by due date (incomple…
- **TasksHighPriorityTasksDueOnDate** [Anchor + VLM + Remote]: reward=0.0, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[anchors+hybrid: anchor_error; hybrid: no_progress_loop], answer=Step 1 (tasks): I stopped: this turn reached its 300000-token budget.
- **TurnOffWifiAndTurnOnBluetooth** [Anchor + VLM + Remote]: reward=0.5, source=SCENARIO, err=E_BUDGET (per-turn token budget reached), handoffs=[anchors+hybrid: anchor_no_path; hybrid: no_progress_loop], answer=Step 1 (system): I stopped: this turn reached its 300000-token budget.
- **TurnOnWifiAndOpenApp** [Other only]: reward=0.0, source=GRAPH, err=E_BLOCKED (no graph for this goal), answer=I only have graphs for a few apps. Switch Steps to Auto or Model for this goal.
- **VlcCreatePlaylist** [Anchor + mmBERT + VLM + Remote]: reward=0.0, source=SCENARIO, err=none, handoffs=[anchors+hybrid: anchor_error; hybrid: no_progress_loop; anchors+hybrid: anchor_no_path], answer=Step 1 (vlc): I created the playlist "Mystery and Thrills Series" with highlight_33_HD_2023_07_12.mp4 added to it. Step 2 (vlc): Added 99pe_moment_11_HD.mp4 to the "Mystery and Th…
- **VlcCreateTwoPlaylists** [None (0 steps / E_TIMEOUT)]: reward=0.0, source=SCENARIO, err=E_TIMEOUT (the turn ran out of time), answer=I stopped after 6 minutes.

## Summary table

| Prompt (task) | Tier path | Hybrid (mm/vlm/det/esc) | Plan / Escalation | Anchor / HOPA result | Wall / Tok | Reward |
| --- | --- | --- | --- | --- | --- | ---: |
| AudioRecorderRecordAudio | VLM + Remote | 0/8/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=3, exec=11 | 77.7s / 32,718 tok | 1.0 |
| AudioRecorderRecordAudioWithFileName | VLM + Remote | 0/3/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=1, exec=4 | 42.9s / 15,685 tok | 0.0 |
| BrowserDraw | None (0 steps / E_TIMEOUT) | 0/0/0/0 | src=SCENARIO, ok=False | SCENARIO, a=0, m=0, exec=0 [E_TIMEOUT] | 377.7s / 0 tok | 0.0 |
| BrowserMaze | Anchor + VLM + Remote | 0/7/0/1 | anchors+hybrid: anchor_error; hybrid: no_progress_loop | SCENARIO, a=18, m=10, exec=34 | 183.9s / 96,330 tok | 1.0 |
| BrowserMultiply | mmBERT + VLM + Remote | 2/21/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=7, exec=29 | 183.7s / 86,342 tok | 1.0 |
| CameraTakePhoto | Anchor + VLM | 0/2/0/0 | anchors+hybrid: anchor_no_path | SCENARIO, a=6, m=0, exec=8 | 49.1s / 10,646 tok | 0.0 |
| CameraTakeVideo | Anchor + VLM + Remote | 0/16/0/1 | anchors+hybrid: anchor_no_path; hybrid: cycle_detected | SCENARIO, a=6, m=10, exec=29 | 295.9s / 106,191 tok | 0.0 |
| ClockStopWatchPausedVerify | Anchor + mmBERT + VLM + Remote | 8/1/1/0 | hybrid: no_progress_loop | SCENARIO, a=1, m=1, exec=10 | 63.3s / 19,461 tok | 1.0 |
| ClockStopWatchRunning | Anchor + mmBERT + VLM + Remote | 8/1/1/0 | hybrid: no_progress_loop | SCENARIO, a=1, m=2, exec=11 | 63.6s / 27,283 tok | 1.0 |
| ClockTimerEntry | Anchor + mmBERT + VLM + Remote | 1/8/1/0 | hybrid: no_progress_loop | SCENARIO, a=1, m=24, exec=34 [E_BUDGET] | 357.2s / 315,356 tok | 0.0 |
| ContactsAddContact | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=10, m=0, exec=9 | 59.2s / 10,946 tok | 1.0 |
| ContactsNewContactDraft | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=11, m=0, exec=10 | 65.4s / 11,044 tok | 1.0 |
| ExpenseAddMultiple | VLM + Remote | 0/17/0/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=9, exec=24 [E_BLOCKED] | 165.3s / 130,829 tok | 0.0 |
| ExpenseAddMultipleFromGallery | Anchor | 0/0/0/0 | anchors: com.google.android.apps.maps is not in front | GRAPH, a=12, m=0, exec=12 [E_BLOCKED] | 73.5s / 0 tok | 0.0 |
| ExpenseAddMultipleFromMarkor | mmBERT + VLM + Remote | 1/6/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=27, exec=34 [E_BUDGET] | 292.0s / 349,376 tok | 0.0 |
| ExpenseAddSingle | VLM + Remote | 0/7/0/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=12, exec=17 | 126.5s / 130,281 tok | 1.0 |
| ExpenseDeleteDuplicates | Anchor + VLM + Remote | 0/1/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=3, exec=12 | 75.5s / 36,984 tok | 1.0 |
| ExpenseDeleteDuplicates2 | Anchor + VLM + Remote | 0/1/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=3, exec=14 | 89.8s / 37,032 tok | 1.0 |
| ExpenseDeleteMultiple | None (0 steps / E_TIMEOUT) | 0/0/0/0 | src=SCENARIO, ok=False | SCENARIO, a=0, m=0, exec=0 [E_TIMEOUT] | 377.4s / 0 tok | 1.0 |
| ExpenseDeleteMultiple2 | None (0 steps / E_TIMEOUT) | 0/0/0/0 | src=SCENARIO, ok=False | SCENARIO, a=0, m=0, exec=0 [E_TIMEOUT] | 377.4s / 0 tok | 0.0 |
| ExpenseDeleteSingle | Anchor + VLM + Remote | 0/5/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=24, exec=34 | 187.8s / 234,087 tok | 1.0 |
| FilesDeleteFile | Anchor + VLM + Remote | 0/5/0/1 | anchors+hybrid: anchor_no_path; hybrid: cycle_detected | SCENARIO, a=2, m=8, exec=14 | 94.0s / 89,861 tok | 1.0 |
| FilesMoveFile | mmBERT + VLM + Remote | 4/1/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=30, exec=36 [E_BUDGET] | 242.8s / 314,720 tok | 1.0 |
| MarkorAddNoteHeader | Anchor + VLM + Remote | 0/7/0/1 | anchors+hybrid: ask_model; hybrid: cycle_detected | SCENARIO, a=5, m=23, exec=32 [E_BLOCKED] | 253.4s / 235,919 tok | 0.0 |
| MarkorChangeNoteContent | Anchor + VLM + Remote | 0/7/0/1 | anchors+hybrid: ask_model; hybrid: cycle_detected | SCENARIO, a=14, m=32, exec=52 [E_BUDGET] | 263.2s / 319,711 tok | 0.0 |
| MarkorCreateFolder | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=5, m=0, exec=4 | 40.9s / 11,643 tok | 1.0 |
| MarkorCreateNote | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=9, m=0, exec=8 | 51.1s / 17,721 tok | 1.0 |
| MarkorCreateNoteAndSms | Anchor + mmBERT + VLM + Remote | 2/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=9, m=8, exec=20 | 122.6s / 85,145 tok | 1.0 |
| MarkorCreateNoteFromClipboard | mmBERT + VLM + Remote | 1/4/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=9, exec=14 | 106.2s / 101,599 tok | 1.0 |
| MarkorDeleteAllNotes | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=13, m=0, exec=12 | 79.9s / 11,570 tok | 1.0 |
| MarkorDeleteNewestNote | Anchor + mmBERT + VLM + Remote | 2/4/0/1 | anchors+hybrid: anchor_error; hybrid: cycle_detected | SCENARIO, a=11, m=7, exec=23 | 130.6s / 75,120 tok | 1.0 |
| MarkorDeleteNote | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=5, m=0, exec=4 | 55.5s / 11,579 tok | 0.0 |
| MarkorEditNote | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=5, m=0, exec=4 | 34.8s / 11,870 tok | 1.0 |
| MarkorMergeNotes | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=20, m=0, exec=18 | 102.0s / 21,195 tok | 0.0 |
| MarkorMoveNote | Anchor + mmBERT + VLM + Remote | 1/5/0/1 | anchors+hybrid: anchor_error; hybrid: cycle_detected | SCENARIO, a=13, m=10, exec=28 | 175.5s / 106,363 tok | 1.0 |
| MarkorTranscribeReceipt | Anchor + VLM + Remote | 0/4/1/1 | hybrid: no_progress_loop; anchors+hybrid: anchor_no_path | SCENARIO, a=14, m=13, exec=26 | 185.7s / 178,578 tok | 0.0 |
| MarkorTranscribeVideo | VLM + Remote | 0/5/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=30, exec=36 [E_BUDGET] | 232.9s / 313,079 tok | 0.0 |
| NotesIsTodo | VLM + Remote | 0/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=5, exec=7 | 65.4s / 55,966 tok | 1.0 |
| NotesMeetingAttendeeCount | mmBERT + VLM + Remote | 3/3/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=9, exec=15 | 93.9s / 94,213 tok | 1.0 |
| NotesRecipeIngredientCount | mmBERT + VLM + Remote | 3/3/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=14, exec=20 | 126.6s / 157,495 tok | 1.0 |
| NotesTodoItemCount | VLM + Remote | 0/1/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=25, exec=27 [E_BUDGET] | 214.5s / 306,680 tok | 0.0 |
| OpenAppTaskEval | VLM + Remote | 0/2/0/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=3, exec=4 | 45.0s / 31,764 tok | 1.0 |
| OsmAndFavorite | Anchor + VLM + Remote | 0/15/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=4, exec=24 | 169.7s / 49,847 tok | 1.0 |
| OsmAndMarker | Anchor + VLM + Remote | 0/10/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=30, exec=45 [E_BUDGET] | 282.1s / 310,405 tok | 0.0 |
| OsmAndTrack | mmBERT + VLM + Remote | 1/9/1/0 | hybrid: cycle_detected | SCENARIO, a=0, m=28, exec=39 [E_BUDGET] | 288.2s / 317,244 tok | 0.0 |
| RecipeAddMultipleRecipes | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=53, m=0, exec=50 | 248.8s / 28,036 tok | 0.0 |
| RecipeAddMultipleRecipesFromImage | Anchor + VLM + Remote | 0/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=17, m=3, exec=21 | 140.8s / 45,227 tok | 0.0 |
| RecipeAddMultipleRecipesFromMarkor | Anchor + mmBERT + VLM + Remote | 1/3/1/0 | hybrid: malformed_output; hybrid: no_progress_loop | SCENARIO, a=17, m=28, exec=48 [E_BUDGET] | 308.3s / 340,898 tok | 0.0 |
| RecipeAddMultipleRecipesFromMarkor2 | Anchor + mmBERT + VLM + Remote | 1/1/1/0 | hybrid: no_progress_loop | SCENARIO, a=53, m=3, exec=55 | 271.6s / 64,710 tok | 0.0 |
| RecipeAddSingleRecipe | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=17, m=0, exec=16 | 93.9s / 11,533 tok | 0.0 |
| RecipeDeleteDuplicateRecipes | VLM + Remote | 0/5/1/0 | hybrid: cycle_detected | SCENARIO, a=0, m=3, exec=9 | 71.4s / 34,194 tok | 1.0 |
| RecipeDeleteDuplicateRecipes2 | VLM + Remote | 0/6/1/0 | hybrid: cycle_detected | SCENARIO, a=0, m=13, exec=20 | 149.1s / 146,382 tok | 1.0 |
| RecipeDeleteDuplicateRecipes3 | VLM + Remote | 0/3/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=24, exec=28 [E_BUDGET] | 253.2s / 303,810 tok | 0.0 |
| RecipeDeleteMultipleRecipes | Anchor + VLM + Remote | 0/5/0/0 | hybrid: no_progress_loop | SCENARIO, a=23, m=4, exec=25 | 173.9s / 56,166 tok | 1.0 |
| RecipeDeleteMultipleRecipesWithConstraint | VLM + Remote | 0/6/1/0 | hybrid: cycle_detected | SCENARIO, a=0, m=28, exec=35 [E_BUDGET] | 236.6s / 315,219 tok | 0.0 |
| RecipeDeleteMultipleRecipesWithNoise | Anchor + VLM + Remote | 0/20/0/0 | hybrid: cycle_detected | SCENARIO, a=21, m=11, exec=44 | 273.7s / 125,111 tok | 1.0 |
| RecipeDeleteSingleRecipe | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=9, m=0, exec=7 | 69.6s / 10,796 tok | 1.0 |
| RecipeDeleteSingleWithRecipeWithNoise | Anchor | 0/0/0/0 | src=SCENARIO, ok=True | SCENARIO, a=9, m=0, exec=7 | 67.7s / 10,799 tok | 1.0 |
| RetroCreatePlaylist | Anchor + mmBERT + VLM + Remote | 6/5/0/1 | anchors+hybrid: anchor_error; hybrid: no_progress_loop | SCENARIO, a=13, m=28, exec=50 | 297.8s / 275,507 tok | 1.0 |
| RetroPlayingQueue | Anchor + VLM + Remote | 0/3/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=21, m=3, exec=24 | 138.8s / 36,534 tok | 0.0 |
| RetroPlaylistDuration | Anchor + mmBERT + VLM + Remote | 5/1/0/1 | anchors+hybrid: anchor_error; hybrid: cycle_detected | SCENARIO, a=5, m=29, exec=40 [E_BUDGET] | 269.3s / 316,652 tok | 0.0 |
| RetroSavePlaylist | Anchor + mmBERT + VLM + Remote | 6/5/0/1 | anchors+hybrid: anchor_error; hybrid: no_progress_loop | SCENARIO, a=13, m=28, exec=52 [E_BUDGET] | 310.1s / 309,265 tok | 0.0 |
| SaveCopyOfReceiptTaskEval | VLM + Remote | 0/7/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=12, exec=16 | 104.1s / 115,660 tok | 1.0 |
| SimpleCalendarAddOneEvent | mmBERT + VLM + Remote | 1/7/15/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=21, exec=44 [E_BUDGET] | 250.9s / 311,811 tok | 0.0 |
| SimpleCalendarAddOneEventInTwoWeeks | mmBERT + VLM + Remote | 3/3/8/0 | hybrid: cycle_detected | SCENARIO, a=0, m=12, exec=25 | 155.2s / 137,844 tok | 0.0 |
| SimpleCalendarAddOneEventRelativeDay | mmBERT + VLM + Remote | 6/3/9/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=15, exec=32 | 189.8s / 169,315 tok | 0.0 |
| SimpleCalendarAddOneEventTomorrow | mmBERT + VLM + Remote | 6/6/13/0 | hybrid: premature_done | SCENARIO, a=0, m=12, exec=36 | 200.3s / 139,277 tok | 0.0 |
| SimpleCalendarAddRepeatingEvent | mmBERT + VLM + Remote | 1/6/15/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=21, exec=42 [E_BUDGET] | 240.8s / 303,732 tok | 0.0 |
| SimpleCalendarAnyEventsOnDate | mmBERT + VLM + Remote | 2/5/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=24, exec=31 | 216.4s / 261,272 tok | 1.0 |
| SimpleCalendarDeleteEvents | mmBERT + VLM + Remote | 1/3/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=30, exec=34 | 206.0s / 303,350 tok | 1.0 |
| SimpleCalendarDeleteEventsOnRelativeDay | VLM + Remote | 0/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=29, exec=31 [E_BUDGET] | 204.1s / 312,411 tok | 0.0 |
| SimpleCalendarDeleteOneEvent | mmBERT + VLM + Remote | 2/1/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=20, exec=23 | 147.2s / 224,658 tok | 1.0 |
| SimpleCalendarEventOnDateAtTime | VLM + Remote | 0/3/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=28, exec=32 [E_BUDGET] | 212.5s / 312,663 tok | 0.0 |
| SimpleCalendarEventsInNextWeek | VLM + Remote | 0/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=4, exec=5 | 59.3s / 41,678 tok | 0.0 |
| SimpleCalendarEventsInTimeRange | VLM + Remote | 0/3/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=21, exec=23 | 169.5s / 225,753 tok | 0.0 |
| SimpleCalendarEventsOnDate | mmBERT + VLM + Remote | 2/4/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=17, exec=23 | 136.8s / 195,570 tok | 0.0 |
| SimpleCalendarFirstEventAfterStartTime | VLM + Remote | 0/1/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=27, exec=25 [E_BUDGET] | 187.8s / 306,511 tok | 0.0 |
| SimpleCalendarLocationOfEvent | VLM + Remote | 0/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=4, exec=6 | 51.1s / 40,324 tok | 1.0 |
| SimpleCalendarNextEvent | VLM + Remote | 0/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=9, exec=11 | 71.5s / 82,485 tok | 0.0 |
| SimpleCalendarNextMeetingWithPerson | VLM + Remote | 0/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=7, exec=9 | 83.8s / 83,008 tok | 1.0 |
| SimpleDrawProCreateDrawing | mmBERT + VLM + Remote | 1/7/1/0 | hybrid: cycle_detected | SCENARIO, a=0, m=2, exec=10 | 69.5s / 24,596 tok | 1.0 |
| SimpleSmsReply | VLM + Remote | 0/4/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=3, exec=7 | 59.4s / 33,320 tok | 1.0 |
| SimpleSmsReplyMostRecent | VLM + Remote | 0/6/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=10, exec=15 | 130.8s / 97,653 tok | 1.0 |
| SimpleSmsResend | mmBERT + VLM + Remote | 2/3/0/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=8, exec=12 | 85.8s / 79,701 tok | 1.0 |
| SimpleSmsSend | mmBERT + VLM + Remote | 1/2/2/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=9, exec=12 [E_BLOCKED] | 98.2s / 82,422 tok | 0.0 |
| SimpleSmsSendClipboardContent | mmBERT + VLM + Remote | 2/8/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=16, exec=24 | 185.9s / 154,641 tok | 1.0 |
| SimpleSmsSendReceivedAddress | mmBERT + VLM + Remote | 2/21/1/0 | hybrid: no_progress_loop; hybrid: step_limit | SCENARIO, a=0, m=7, exec=28 | 212.9s / 77,955 tok | 0.0 |
| SportsTrackerActivitiesCountForWeek | Hybrid + Remote | 0/0/1/0 | hybrid: unsatisfied_fields | SCENARIO, a=0, m=21, exec=22 [E_BUDGET] | 287.8s / 310,383 tok | 0.0 |
| SportsTrackerActivitiesOnDate | VLM + Remote | 0/4/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=4, exec=8 | 65.4s / 44,057 tok | 0.0 |
| SportsTrackerActivityDuration | VLM | 0/3/1/0 | src=SCENARIO, ok=True | SCENARIO, a=0, m=0, exec=3 | 36.8s / 7,047 tok | 1.0 |
| SportsTrackerLongestDistanceActivity | VLM + Remote | 0/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=20, exec=22 | 173.6s / 236,760 tok | 1.0 |
| SportsTrackerTotalDistanceForCategoryOverInterval | VLM + Remote | 0/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=17, exec=19 | 157.3s / 190,900 tok | 1.0 |
| SportsTrackerTotalDurationForCategoryThisWeek | VLM + Remote | 0/2/1/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=21, exec=23 | 165.4s / 230,120 tok | 1.0 |
| SystemBluetoothTurnOff | Anchor + VLM + Remote | 0/8/0/1 | anchors+hybrid: anchor_no_path; hybrid: cycle_detected | SCENARIO, a=6, m=7, exec=20 | 116.4s / 72,432 tok | 1.0 |
| SystemBluetoothTurnOffVerify | Anchor + VLM + Remote | 0/8/0/1 | anchors+hybrid: anchor_no_path; hybrid: cycle_detected | SCENARIO, a=6, m=1, exec=14 | 81.6s / 18,498 tok | 1.0 |
| SystemBluetoothTurnOn | Anchor + VLM | 0/6/0/0 | anchors+hybrid: anchor_no_path | SCENARIO, a=6, m=0, exec=11 | 67.4s / 10,713 tok | 1.0 |
| SystemBluetoothTurnOnVerify | Anchor + VLM + Remote | 0/3/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=3, exec=11 | 69.5s / 34,512 tok | 1.0 |
| SystemBrightnessMax | Anchor + VLM + Remote | 0/3/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=6, exec=14 | 85.8s / 58,607 tok | 1.0 |
| SystemBrightnessMaxVerify | Anchor + VLM + Remote | 0/3/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=3, exec=11 | 73.6s / 38,968 tok | 1.0 |
| SystemBrightnessMin | Anchor + VLM + Remote | 0/3/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=5, exec=13 | 83.7s / 54,696 tok | 1.0 |
| SystemBrightnessMinVerify | Anchor + VLM + Remote | 0/3/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=6, exec=14 | 89.9s / 68,886 tok | 1.0 |
| SystemCopyToClipboard | VLM + Remote | 0/2/0/0 | hybrid: no_progress_loop | SCENARIO, a=0, m=15, exec=16 | 124.6s / 143,679 tok | 1.0 |
| SystemWifiTurnOff | Anchor + VLM + Remote | 0/8/0/1 | anchors+hybrid: anchor_no_path; hybrid: cycle_detected | SCENARIO, a=6, m=1, exec=14 | 87.8s / 18,746 tok | 1.0 |
| SystemWifiTurnOffVerify | Anchor | 0/0/0/0 | anchors: com.android.settings is not in front | GRAPH, a=6, m=0, exec=6 [E_BLOCKED] | 38.8s / 0 tok | 1.0 |
| SystemWifiTurnOn | Anchor | 0/0/0/0 | anchors: com.android.settings is not in front | GRAPH, a=6, m=0, exec=6 [E_BLOCKED] | 38.9s / 0 tok | 0.0 |
| SystemWifiTurnOnVerify | Anchor + VLM | 0/4/0/0 | anchors+hybrid: anchor_no_path | SCENARIO, a=6, m=0, exec=9 | 57.3s / 10,686 tok | 1.0 |
| TasksCompletedTasksForDate | Anchor + VLM + Remote | 0/3/0/1 | anchors+hybrid: anchor_error; hybrid: no_progress_loop | SCENARIO, a=5, m=20, exec=27 | 208.2s / 240,209 tok | 1.0 |
| TasksDueNextWeek | Hybrid + Remote | 0/0/1/0 | hybrid: unsatisfied_fields | SCENARIO, a=0, m=7, exec=7 | 114.5s / 82,024 tok | 0.0 |
| TasksDueOnDate | Anchor + VLM + Remote | 0/14/0/0 | hybrid: cycle_detected; hybrid: no_progress_loop | SCENARIO, a=2, m=3, exec=16 | 124.6s / 55,063 tok | 0.0 |
| TasksHighPriorityTasks | Anchor + VLM + Remote | 0/5/0/1 | anchors+hybrid: anchor_error; hybrid: unsatisfied_fields | SCENARIO, a=5, m=17, exec=26 | 208.2s / 180,820 tok | 1.0 |
| TasksHighPriorityTasksDueOnDate | Anchor + VLM + Remote | 0/4/0/1 | anchors+hybrid: anchor_error; hybrid: no_progress_loop | SCENARIO, a=5, m=26, exec=35 [E_BUDGET] | 289.8s / 315,841 tok | 0.0 |
| TasksIncompleteTasksOnDate | Anchor + VLM + Remote | 0/5/0/0 | hybrid: cycle_detected | SCENARIO, a=2, m=9, exec=14 | 130.7s / 111,143 tok | 1.0 |
| TurnOffWifiAndTurnOnBluetooth | Anchor + VLM + Remote | 0/5/0/1 | anchors+hybrid: anchor_no_path; hybrid: no_progress_loop | SCENARIO, a=6, m=31, exec=37 [E_BUDGET] | 263.5s / 310,452 tok | 0.5 |
| TurnOnWifiAndOpenApp | Other only | 0/0/0/0 | src=GRAPH, ok=False | GRAPH, a=0, m=0, exec=0 [E_BLOCKED] | 16.5s / 0 tok | 0.0 |
| VlcCreatePlaylist | Anchor + mmBERT + VLM + Remote | 1/3/0/2 | anchors+hybrid: anchor_error; hybrid: no_progress_loop; anchors+hybrid: anchor_no_path | SCENARIO, a=11, m=14, exec=27 | 147.0s / 142,314 tok | 0.0 |
| VlcCreateTwoPlaylists | None (0 steps / E_TIMEOUT) | 0/0/0/0 | src=SCENARIO, ok=False | SCENARIO, a=0, m=0, exec=0 [E_TIMEOUT] | 375.6s / 0 tok | 0.0 |

## Detailed per-prompt results

## AudioRecorderRecordAudio

**Prompt:** Record an audio clip using Audio Recorder app and save it.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=8, hybrid-det=1, hybrid-esc=0, model=3, other=0
- `stepSources`: 0:hybrid-det → 1–8:vlm → 9–11:model
- handoffs (3):
  - step 9: `hybrid: no_progress_loop | hybrid_summary: steps=8/20 det=1 elapsed=43539ms mutations=9 noop=0 waits=0 dup=6 cycles=0; recent=[stop recording the audio clip; start recording the audio clip; stop recording the audio clip; start recording the audio clip; stop r…`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 09:44:30.328 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:44:34.600 I/HopaHybridVlm( 4023): http vlm step=4 ms=822 len=92 raw=<think>
12-30 09:44:34.602 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:44:40.782 I/HopaHybridVlm( 4023): http vlm step=5 ms=968 len=91 raw=<think>
12-30 09:44:40.783 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:44:44.991 I/HopaHybridVlm( 4023): http vlm step=6 ms=913 len=92 raw=<think>
12-30 09:44:44.993 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:44:49.944 I/HopaHybridVlm( 4023): http vlm step=7 ms=943 len=91 raw=<think>
12-30 09:44:49.950 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:44:54.311 I/HopaHybridVlm( 4023): http vlm step=8 ms=928 len=92 raw=<think>
12-30 09:44:54.313 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:44:58.160 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=9
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=11 verified=10; timeout=False.
- wall `77.66s` (run `61169 ms`); DeepSeek tokens `32,718` (prompt 32,307, completion 411).
- answer: `Step 1 (model): I recorded a 21-second audio clip in Audio Recorder and saved it as Record-10. Recorded a 21-second audio clip in Audio Recorder and saved it as Record-10.`

## AudioRecorderRecordAudioWithFileName

**Prompt:** Record an audio clip and save it with name "MZ8d_storytelling.m4a" using Audio Recorder app.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=3, hybrid-det=1, hybrid-esc=0, model=1, other=0
- `stepSources`: 0:hybrid-det → 1–3:vlm → 4:model
- handoffs (1):
  - step 4: `hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=1 elapsed=20094ms mutations=2 noop=0 waits=2 dup=0 cycles=0; recent=[open com.dimowner.audiorecorder; acknowledge the warning message to proceed with recording; waiting for the recording interface to l…`
- hybrid_logs (key events, tail):
```text
12-30 09:44:17.231 I/HopaHybridFallback( 4315): hybrid open_app: com.dimowner.audiorecorder
12-30 09:44:22.230 I/HopaHybridMmbert( 4315): http mmbert cands=9 serverMs=128.61 rttMs=142
12-30 09:44:23.239 I/HopaHybridVlm( 4315): http vlm step=1 ms=804 len=119 raw=<think>
12-30 09:44:23.240 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:44:27.461 I/HopaHybridVlm( 4315): http vlm step=2 ms=809 len=132 raw=<think>
12-30 09:44:27.462 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 09:44:32.660 I/HopaHybridVlm( 4315): http vlm step=3 ms=548 len=132 raw=<think>
12-30 09:44:32.660 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 09:44:37.316 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=4
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=4 verified=4; timeout=False.
- wall `42.87s` (run `27195 ms`); DeepSeek tokens `15,685` (prompt 15,240, completion 445).
- answer: `Step 1 (model): Recorded a 15-second audio clip in Audio Recorder and saved it as MZ8d_storytelling (M4a, 48kHz), which is the MZ8d_storytelling.m4a file you asked for. Recorded a 15-second audio clip in Audio Recorder and saved it as MZ8d_storytelling.m4a.`

## BrowserDraw

**Prompt:** Open the file task.html in Downloads in the file manager; when prompted open it with Chrome. Then create a drawing using the three colors shown at the top and hit submit.

**Tier & Hybrid trace:**
- path: `None (0 steps / E_TIMEOUT)`; `tier_counts`: anchors=0, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: none
- handoffs: 0
- hybrid_logs (key events, tail):
```text
12-30 11:47:58.221 I/HopaHybridMmbert( 4786): http mmbert cands=39 serverMs=779.0 rttMs=792
12-30 11:47:58.227 I/HopaHybridFallback( 4786): mmbert act: Submit | submitButton p=0.83 logit=1.12
12-30 11:48:02.255 I/HopaHybridMmbert( 4786): http mmbert cands=39 serverMs=770.2 rttMs=782
12-30 11:48:02.261 I/HopaHybridFallback( 4786): mmbert act: Submit | submitButton p=0.80 logit=0.97
12-30 11:48:06.494 I/HopaHybridMmbert( 4786): http mmbert cands=39 serverMs=917.46 rttMs=929
12-30 11:48:06.499 I/HopaHybridFallback( 4786): mmbert act: Submit | submitButton p=0.78 logit=0.96
12-30 11:48:09.826 I/HopaHybridFallback( 4786): vlm latched on no_progress_loop
12-30 11:48:10.985 I/HopaHybridVlm( 4786): http vlm step=12 ms=934 len=91 raw=<think>
12-30 11:48:10.987 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:48:15.046 I/HopaHybridVlm( 4786): http vlm step=13 ms=494 len=91 raw=<think>
12-30 11:48:15.048 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:48:18.452 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=14
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=0 verified=0; timeout=False.
- wall `377.69s` (run `360034 ms`); DeepSeek tokens `0` (prompt 0, completion 0).
- error: `E_TIMEOUT` — the turn ran out of time
- answer: `I stopped after 6 minutes.`

## BrowserMaze

**Prompt:** Open the file task.html in Downloads in the file manager; when prompted open it with Chrome. Then navigate the X to the bottom-right cell, by using the direction buttons.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=18, mmbert=0, vlm=7, hybrid-det=0, hybrid-esc=1, model=10, other=0
- `stepSources`: 0–17:anchors → 18–24:vlm → 25:hybrid-esc → 26–35:model
- handoffs (8):
  - step 18: `anchors+hybrid: anchor_error`
  - step 19: `anchors+hybrid: anchor_error`
  - step 20: `anchors+hybrid: anchor_error`
  - step 21: `anchors+hybrid: anchor_error`
  - step 22: `anchors+hybrid: anchor_error`
  - step 23: `anchors+hybrid: anchor_error`
  - step 24: `anchors+hybrid: anchor_error`
  - step 25: `anchors+hybrid: anchor_error | hybrid: no_progress_loop | hybrid_summary: steps=7/20 det=0 elapsed=41072ms mutations=5 noop=2 waits=0 dup=2 cycles=0; recent=[open file Downloads/task.html; type the file name to open it; type the file name to open it; select t…`
- hybrid_logs (key events, tail):
```text
12-30 11:45:43.316 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:45:51.921 I/HopaHybridVlm( 4675): http vlm step=20 ms=2216 len=90 raw=<think>
12-30 11:45:51.924 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:45:58.144 I/HopaHybridVlm( 4675): http vlm step=21 ms=1633 len=118 raw=<think>
12-30 11:45:58.146 I/HopaHybridFallback( 4675): vlm act: ui.type
12-30 11:46:04.172 I/HopaHybridVlm( 4675): http vlm step=22 ms=897 len=114 raw=<think>
12-30 11:46:04.174 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:46:09.879 I/HopaHybridVlm( 4675): http vlm step=23 ms=2300 len=113 raw=<think>
12-30 11:46:09.881 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:46:15.060 I/HopaHybridVlm( 4675): http vlm step=24 ms=1994 len=113 raw=<think>
12-30 11:46:15.062 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:46:18.126 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=25
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=34 verified=29; timeout=False.
- wall `183.89s` (run `167035 ms`); DeepSeek tokens `96,330` (prompt 94,187, completion 2,143).
- answer: `Step 1 (chrome): Opened Downloads/task.html in Chrome and the maze puzzle now shows "Success!" Opened Downloads/task.html in Chrome and navigated the X to the bottom-right cell — the maze puzzle shows "Success!"`

## BrowserMultiply

**Prompt:** Open the file task.html in Downloads in the file manager; when prompted open it with Chrome. Then click the button 5 times, remember the numbers displayed, and enter their product in the form.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=2, vlm=21, hybrid-det=1, hybrid-esc=0, model=7, other=0
- `stepSources`: 0:hybrid-det → 1–2:mmbert → 3–16:vlm → 17–20:model → 21–27:vlm → 28–30:model
- handoffs (7):
  - step 17: `hybrid: no_progress_loop | hybrid_summary: steps=16/20 det=1 elapsed=99022ms mutations=12 noop=2 waits=0 dup=2 cycles=0; recent=[short reason; Tap the address bar to type the URL for task.html; select the task.html file from search results to open it wit; Tap…`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop | hybrid_summary: steps=7/20 det=0 elapsed=28191ms mutations=5 noop=0 waits=2 dup=0 cycles=1; recent=[Tap the button to start the sequence; Tap the button to start the sequence; Tap the button to start the sequence; Tap the button to …`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 11:47:41.467 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 11:47:45.190 I/HopaHybridVlm( 4023): http vlm step=2 ms=925 len=98 raw=<think>
12-30 11:47:45.192 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 11:47:48.917 I/HopaHybridVlm( 4023): http vlm step=3 ms=948 len=98 raw=<think>
12-30 11:47:48.918 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 11:47:52.684 I/HopaHybridVlm( 4023): http vlm step=4 ms=906 len=98 raw=<think>
12-30 11:47:52.685 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 11:47:56.219 I/HopaHybridVlm( 4023): http vlm step=5 ms=814 len=84 raw=<think>
12-30 11:47:56.220 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 11:48:00.618 I/HopaHybridVlm( 4023): http vlm step=6 ms=447 len=84 raw=<think>
12-30 11:48:00.618 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 11:48:04.549 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=7
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=29 verified=24; timeout=False.
- wall `183.66s` (run `166725 ms`); DeepSeek tokens `86,342` (prompt 83,755, completion 2,587).
- answer: `Step 1 (model): Opened Downloads, tapped task.html and chose Chrome, so the page is now loaded in Chrome. Step 2 (model): Entered 840 (3 × 2 × 7 × 2 × 10) in the form and submitted it; the page confirmed Success! Opened task.html in Downloads with Chrome, clicked the button 5 times reading 3, 2, 7, 2, 10, and submitted their product 840 — the page confirmed "Success!"`

## CameraTakePhoto

**Prompt:** Take one photo.

**Tier & Hybrid trace:**
- path: `Anchor + VLM`; `tier_counts`: anchors=6, mmbert=0, vlm=2, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–5:anchors → 6–7:vlm
- handoffs (2):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
- hybrid_logs (key events, tail):
```text
12-30 09:45:24.480 I/HopaHybridMmbert( 4315): http mmbert cands=19 serverMs=217.42 rttMs=228
12-30 09:45:25.709 I/HopaHybridVlm( 4315): http vlm step=6 ms=996 len=88 raw=<think>
12-30 09:45:25.710 I/HopaHybridFallback( 4315): vlm act: ui.launch
12-30 09:45:31.345 I/HopaHybridVlm( 4315): http vlm step=7 ms=977 len=92 raw=<think>
12-30 09:45:31.348 I/HopaHybridFallback( 4315): vlm act: ui.tap
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=8 verified=8; timeout=False.
- wall `49.09s` (run `32994 ms`); DeepSeek tokens `10,646` (prompt 10,541, completion 105).
- answer: `Step 1 (camera): Photo taken. Photo taken.`

## CameraTakeVideo

**Prompt:** Take one video.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=16, hybrid-det=0, hybrid-esc=1, model=10, other=0
- `stepSources`: 0–5:anchors → 6–21:vlm → 22:hybrid-esc → 23–32:model
- handoffs (17):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path`
  - step 10: `anchors+hybrid: anchor_no_path`
  - step 11: `anchors+hybrid: anchor_no_path`
  - step 12: `anchors+hybrid: anchor_no_path`
  - step 13: `anchors+hybrid: anchor_no_path`
  - step 14: `anchors+hybrid: anchor_no_path`
  - step 15: `anchors+hybrid: anchor_no_path`
  - step 16: `anchors+hybrid: anchor_no_path`
  - step 17: `anchors+hybrid: anchor_no_path`
  - step 18: `anchors+hybrid: anchor_no_path`
  - step 19: `anchors+hybrid: anchor_no_path`
  - step 20: `anchors+hybrid: anchor_no_path`
  - step 21: `anchors+hybrid: anchor_no_path`
  - step 22: `anchors+hybrid: anchor_no_path | hybrid: cycle_detected | hybrid_summary: steps=16/20 det=0 elapsed=119925ms mutations=13 noop=1 waits=0 dup=1 cycles=0; recent=[select video mode to start recording; access mode list to switch to video mode; select video mode …`
- hybrid_logs (key events, tail):
```text
12-30 09:52:17.002 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 09:52:25.307 I/HopaHybridVlm( 4786): http vlm step=17 ms=962 len=101 raw=<think>
12-30 09:52:25.310 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 09:52:34.603 I/HopaHybridVlm( 4786): http vlm step=18 ms=1471 len=98 raw=<think>
12-30 09:52:34.605 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 09:52:42.436 I/HopaHybridVlm( 4786): http vlm step=19 ms=911 len=101 raw=<think>
12-30 09:52:42.436 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 09:52:51.091 I/HopaHybridVlm( 4786): http vlm step=20 ms=832 len=82 raw=<think>
12-30 09:52:51.092 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 09:52:58.100 I/HopaHybridVlm( 4786): http vlm step=21 ms=916 len=101 raw=<think>
12-30 09:52:58.101 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 09:53:01.570 I/HopaHybridFallback( 4786): escalate:cycle_detected step=22
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=29 verified=29; timeout=False.
- wall `295.95s` (run `279851 ms`); DeepSeek tokens `106,191` (prompt 99,459, completion 6,732).
- answer: `Step 1 (camera): I recorded a video of about 38 seconds in the camera's Video mode and stopped it. I took one video of about 38 seconds with the Camera app.`

## ClockStopWatchPausedVerify

**Prompt:** Pause the stopwatch.

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=1, mmbert=8, vlm=1, hybrid-det=1, hybrid-esc=0, model=1, other=0
- `stepSources`: 0:anchors → 1:hybrid-det → 2–9:mmbert → 10:vlm → 11:model
- handoffs (1):
  - step 11: `hybrid: no_progress_loop | hybrid_summary: steps=9/20 det=1 elapsed=38976ms mutations=10 noop=0 waits=0 dup=7 cycles=0; recent=[Start | fab; Pause | fab; Start | fab; Pause | fab; Start | fab; Pause the stopwatch to stop the timing.]`
- hybrid_logs (key events, tail):
```text
12-30 09:47:51.336 I/HopaHybridMmbert( 4675): http mmbert cands=16 serverMs=346.11 rttMs=356
12-30 09:47:51.343 I/HopaHybridFallback( 4675): mmbert act: Pause | fab p=0.86 logit=-0.89
12-30 09:47:54.857 I/HopaHybridMmbert( 4675): http mmbert cands=15 serverMs=334.14 rttMs=344
12-30 09:47:54.863 I/HopaHybridFallback( 4675): mmbert act: Start | fab p=0.96 logit=1.05
12-30 09:47:58.775 I/HopaHybridMmbert( 4675): http mmbert cands=16 serverMs=385.16 rttMs=396
12-30 09:47:58.780 I/HopaHybridFallback( 4675): mmbert act: Pause | fab p=0.82 logit=2.11
12-30 09:48:02.574 I/HopaHybridMmbert( 4675): http mmbert cands=15 serverMs=335.83 rttMs=720
12-30 09:48:02.579 I/HopaHybridFallback( 4675): mmbert act: Start | fab p=0.97 logit=3.22
12-30 09:48:06.112 I/HopaHybridFallback( 4675): vlm latched on no_progress_loop
12-30 09:48:07.282 I/HopaHybridVlm( 4675): http vlm step=9 ms=960 len=101 raw=<think>
12-30 09:48:07.285 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:48:10.326 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=10
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=10 verified=10; timeout=False.
- wall `63.33s` (run `46780 ms`); DeepSeek tokens `19,461` (prompt 18,805, completion 656).
- answer: `Step 1 (clock): The stopwatch is now paused at 16:59. The stopwatch is paused at 16:59.`

## ClockStopWatchRunning

**Prompt:** Run the stopwatch.

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=1, mmbert=8, vlm=1, hybrid-det=1, hybrid-esc=0, model=2, other=0
- `stepSources`: 0:anchors → 1:hybrid-det → 2–9:mmbert → 10:vlm → 11–12:model
- handoffs (2):
  - step 11: `hybrid: no_progress_loop | hybrid_summary: steps=9/20 det=1 elapsed=37550ms mutations=10 noop=0 waits=0 dup=7 cycles=2; recent=[Start | fab; Pause | fab; Start | fab; Pause | fab; Start | fab; toggle stopwatch state]`
  - step 12: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 09:49:05.125 I/HopaHybridMmbert( 4023): http mmbert cands=16 serverMs=357.36 rttMs=373
12-30 09:49:05.131 I/HopaHybridFallback( 4023): mmbert act: Pause | fab p=0.86 logit=-0.30
12-30 09:49:08.465 I/HopaHybridMmbert( 4023): http mmbert cands=15 serverMs=349.56 rttMs=360
12-30 09:49:08.471 I/HopaHybridFallback( 4023): mmbert act: Start | fab p=0.95 logit=0.63
12-30 09:49:12.350 I/HopaHybridMmbert( 4023): http mmbert cands=16 serverMs=365.91 rttMs=376
12-30 09:49:12.355 I/HopaHybridFallback( 4023): mmbert act: Pause | fab p=0.86 logit=2.75
12-30 09:49:15.790 I/HopaHybridMmbert( 4023): http mmbert cands=15 serverMs=354.56 rttMs=364
12-30 09:49:15.796 I/HopaHybridFallback( 4023): mmbert act: Start | fab p=0.96 logit=2.64
12-30 09:49:19.233 I/HopaHybridFallback( 4023): vlm latched on no_progress_loop
12-30 09:49:20.392 I/HopaHybridVlm( 4023): http vlm step=9 ms=957 len=84 raw=<think>
12-30 09:49:20.394 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:49:23.300 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=10
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=11 verified=11; timeout=False.
- wall `63.6s` (run `47682 ms`); DeepSeek tokens `27,283` (prompt 27,011, completion 272).
- answer: `Step 1 (clock): The stopwatch is running and counting, currently at about 18 seconds. The stopwatch is running and counting, currently at about 18 seconds.`

## ClockTimerEntry

**Prompt:** Create a timer with 17 hours, 51 minutes, and 18 seconds. Do not start the timer.

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=1, mmbert=1, vlm=8, hybrid-det=1, hybrid-esc=0, model=24, other=0
- `stepSources`: 0:anchors → 1:hybrid-det → 2:mmbert → 3–10:vlm → 11–34:model
- handoffs (24):
  - step 11: `hybrid: no_progress_loop | hybrid_summary: steps=9/20 det=1 elapsed=48032ms mutations=8 noop=2 waits=0 dup=2 cycles=0; recent=[enter 7 for hours; enter 1 for hours; enter 7 for hours; input 9 for minutes; input 7 for hours; input 7 for hours]`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
  - step 32: `hybrid: no_progress_loop`
  - step 33: `hybrid: no_progress_loop`
  - step 34: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 09:46:19.638 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:46:24.200 I/HopaHybridVlm( 4315): http vlm step=5 ms=925 len=79 raw=<think>
12-30 09:46:24.202 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:46:28.935 I/HopaHybridVlm( 4315): http vlm step=6 ms=950 len=79 raw=<think>
12-30 09:46:28.938 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:46:33.613 I/HopaHybridVlm( 4315): http vlm step=7 ms=921 len=81 raw=<think>
12-30 09:46:33.616 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:46:38.299 I/HopaHybridVlm( 4315): http vlm step=8 ms=946 len=79 raw=<think>
12-30 09:46:38.300 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:46:42.432 I/HopaHybridVlm( 4315): http vlm step=9 ms=465 len=79 raw=<think>
12-30 09:46:42.435 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:46:45.875 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=10
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=34 verified=32; timeout=False.
- wall `357.23s` (run `341739 ms`); DeepSeek tokens `315,356` (prompt 277,422, completion 37,934).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (clock): I stopped: this turn reached its 300000-token budget.`

## ContactsAddContact

**Prompt:** Create a new contact for Ian Pereira. Their number is +19093406621.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=10, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–9:anchors
- handoffs: 0

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=9 verified=9; timeout=False.
- wall `59.24s` (run `43896 ms`); DeepSeek tokens `10,946` (prompt 10,850, completion 96).
- answer: `Step 1 (contacts): Done: Contact detail page - the new contact is saved. Contact detail page - the new contact is saved.`

## ContactsNewContactDraft

**Prompt:** Go to the new contact screen and enter the following details: First Name: Ivan, Last Name: Adams, Phone: 725-130-4440, Phone Label: Work. Do NOT hit save.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=11, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–10:anchors
- handoffs: 0

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=10 verified=10; timeout=False.
- wall `65.36s` (run `48520 ms`); DeepSeek tokens `11,044` (prompt 10,931, completion 113).
- answer: `Step 1 (contacts): Done: Contact editor - draft filled with the chosen phone label, not saved. Entered Ivan Adams, 725-130-4440, Work phone label on the new contact screen without saving.`

## ExpenseAddMultiple

**Prompt:** Add the following expenses into the pro expense: name|amount_dollars|category_name|note Tuition Fees|$417.55|Education|Remember to transfer funds Dinner Party|$270.3|Social|Want to have Reimbursements|$14.98|Income|A need

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=17, hybrid-det=0, hybrid-esc=0, model=9, other=0
- `stepSources`: 0–16:vlm → 17–25:model
- handoffs (9):
  - step 17: `hybrid: no_progress_loop | hybrid_summary: steps=17/20 det=0 elapsed=89144ms mutations=13 noop=2 waits=0 dup=3 cycles=1; recent=[Enter the note for the expense entry; Save the expense entry after filling all required fields.; open the entry form to add a new …`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 09:50:52.163 I/HopaHybridFallback( 4023): vlm act: ui.type
12-30 09:50:57.436 I/HopaHybridVlm( 4023): http vlm step=12 ms=965 len=119 raw=<think>
12-30 09:50:57.438 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:51:03.700 I/HopaHybridVlm( 4023): http vlm step=13 ms=1776 len=102 raw=<think>
12-30 09:51:03.704 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:51:08.503 I/HopaHybridVlm( 4023): http vlm step=14 ms=1001 len=110 raw=<think>
12-30 09:51:08.505 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:51:14.897 I/HopaHybridVlm( 4023): http vlm step=15 ms=1507 len=110 raw=<think>
12-30 09:51:14.900 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:51:20.631 I/HopaHybridVlm( 4023): http vlm step=16 ms=1043 len=110 raw=<think>
12-30 09:51:20.634 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:51:25.072 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=17
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=24 verified=19; timeout=False.
- wall `165.34s` (run `148817 ms`); DeepSeek tokens `130,829` (prompt 128,805, completion 2,024).
- error: `E_BLOCKED` — planner repeated a finished step
- answer: `Step 1 (model): Added the Tuition Fees expense of $417.55 under Education with the note "Remember to transfer funds"; it now shows in Recent. Step 2 (planner): The planner repeated a step that already finished, so I stopped instead of running it again. Nothing more was done after the steps above.`

## ExpenseAddMultipleFromGallery

**Prompt:** Add the expenses from expenses.jpg in Simple Gallery Pro to pro expense.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=12, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=1
- `stepSources`: 0–11:anchors → 12:say
- handoffs (1):
  - step 12: `anchors: com.google.android.apps.maps is not in front`

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=GRAPH`; executed=12 verified=12; timeout=False.
- wall `73.47s` (run `56393 ms`); DeepSeek tokens `0` (prompt 0, completion 0).
- error: `E_BLOCKED` — no graph for this goal
- answer: `I only have graphs for a few apps. Switch Steps to Auto or Model for this goal.`

## ExpenseAddMultipleFromMarkor

**Prompt:** Go through the transactions in my_expenses.txt in Markor. Log the reimbursable transactions in the pro expense.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=1, vlm=6, hybrid-det=1, hybrid-esc=0, model=27, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2:vlm → 3:model → 4–8:vlm → 9–34:model
- handoffs (27):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=21336ms mutations=2 noop=1 waits=0 dup=1 cycles=0; recent=[open net.gsantner.markor; File my_expenses.txt | opoc_filesystem_item__root; skip dup launch net.gsantner.markor]`
  - step 9: `hybrid: no_progress_loop | hybrid_summary: steps=5/20 det=0 elapsed=35056ms mutations=2 noop=0 waits=2 dup=0 cycles=0; recent=[Tap on the text field to start entering the expense details; open the entry form to add a new expense; open the entry form to add a …`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
  - step 32: `hybrid: no_progress_loop`
  - step 33: `hybrid: no_progress_loop`
  - step 34: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 11:06:32.002 I/HopaHybridMmbert( 4315): http mmbert cands=24 serverMs=342.79 rttMs=353
12-30 11:06:33.211 I/HopaHybridVlm( 4315): http vlm step=0 ms=953 len=121 raw=<think>
12-30 11:06:33.213 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 11:06:40.221 I/HopaHybridVlm( 4315): http vlm step=1 ms=931 len=102 raw=<think>
12-30 11:06:40.223 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 11:06:47.695 I/HopaHybridVlm( 4315): http vlm step=2 ms=1038 len=102 raw=<think>
12-30 11:06:47.696 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 11:06:54.552 I/HopaHybridVlm( 4315): http vlm step=3 ms=773 len=74 raw=<think>
12-30 11:06:54.552 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 11:07:01.559 I/HopaHybridVlm( 4315): http vlm step=4 ms=796 len=74 raw=<think>
12-30 11:07:01.559 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 11:07:06.702 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=5
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=34 verified=33; timeout=False.
- wall `292.01s` (run `275713 ms`); DeepSeek tokens `349,376` (prompt 339,892, completion 9,484).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I read my_expenses.txt in Markor; two transactions are marked reimbursable (the file has no date column, so dates aren't shown): Dinner Party — $270.3, category Social, note "Want to have. Reimbursable."; and Tuition Fees — $417.55, category Education, note "Remember to transfer funds. Reimbursable." Step 2 (model): I stopped: this turn reached its 300000-token budget.`

## ExpenseAddSingle

**Prompt:** Add the following expenses into the pro expense: name|amount_dollars|category_name|note Tuition Fees|$417.55|Education|Remember to transfer funds

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=7, hybrid-det=0, hybrid-esc=0, model=12, other=0
- `stepSources`: 0–6:vlm → 7–18:model
- handoffs (12):
  - step 7: `hybrid: no_progress_loop | hybrid_summary: steps=7/20 det=0 elapsed=40171ms mutations=4 noop=2 waits=0 dup=2 cycles=0; recent=[open the entry form to add a new expense; Tap on the Name field to enter the expense name.; Tap on the Name field to enter the expen…`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 09:49:59.424 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:50:04.735 I/HopaHybridVlm( 4675): http vlm step=2 ms=1661 len=110 raw=<think>
12-30 09:50:04.737 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:50:10.474 I/HopaHybridVlm( 4675): http vlm step=3 ms=904 len=110 raw=<think>
12-30 09:50:10.475 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:50:16.116 I/HopaHybridVlm( 4675): http vlm step=4 ms=915 len=130 raw=<think>
12-30 09:50:16.118 I/HopaHybridFallback( 4675): vlm act: ui.type
12-30 09:50:21.601 I/HopaHybridVlm( 4675): http vlm step=5 ms=925 len=130 raw=<think>
12-30 09:50:21.604 I/HopaHybridFallback( 4675): vlm act: ui.type
12-30 09:50:27.092 I/HopaHybridVlm( 4675): http vlm step=6 ms=951 len=130 raw=<think>
12-30 09:50:27.094 I/HopaHybridFallback( 4675): vlm act: ui.type
12-30 09:50:31.411 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=7
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=17 verified=16; timeout=False.
- wall `126.51s` (run `110432 ms`); DeepSeek tokens `130,281` (prompt 128,703, completion 1,578).
- answer: `Step 1 (model): Added the Tuition Fees expense of $417.55 under Education with the note "Remember to transfer funds" — the detail screen confirms all fields. Added the Tuition Fees expense of $417.55 under Education with the note "Remember to transfer funds".`

## ExpenseDeleteDuplicates

**Prompt:** Delete all but one of any expenses in pro expense that are exact duplicates, ensuring at least one instance of each unique expense remains.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=1, hybrid-det=0, hybrid-esc=1, model=3, other=2
- `stepSources`: 0–5:anchors → 6:vlm → 7:hybrid-esc → 8–10:model → 11–12:list-delete
- handoffs (2):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=1/20 det=0 elapsed=7724ms mutations=1 noop=0 waits=0 dup=1 cycles=0; recent=[skip dup launch com.google.android.apps.nexuslauncher]`
- hybrid_logs (key events, tail):
```text
12-30 09:53:07.888 I/HopaHybridMmbert( 4023): http mmbert cands=19 serverMs=254.92 rttMs=266
12-30 09:53:08.970 I/HopaHybridVlm( 4023): http vlm step=6 ms=850 len=99 raw=<think>
12-30 09:53:15.342 I/HopaHybridVlm( 4023): http vlm step=7 ms=926 len=116 raw=<think>
12-30 09:53:15.343 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=7
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=12 verified=12; timeout=False.
- wall `75.54s` (run `58640 ms`); DeepSeek tokens `36,984` (prompt 36,680, completion 304).
- answer: `Step 1 (pro_expense): Deleted the extra duplicate rows; one of each unique row remains. Deleted all but one of each duplicate expense in Pro Expense, leaving one instance of every unique expense.`

## ExpenseDeleteDuplicates2

**Prompt:** Delete all but one of any expenses in pro expense that are exact duplicates, ensuring at least one instance of each unique expense remains.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=1, hybrid-det=0, hybrid-esc=1, model=3, other=4
- `stepSources`: 0–5:anchors → 6:vlm → 7:hybrid-esc → 8–10:model → 11–14:list-delete
- handoffs (2):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=1/20 det=0 elapsed=7383ms mutations=1 noop=0 waits=0 dup=1 cycles=0; recent=[skip dup launch com.google.android.apps.nexuslauncher]`
- hybrid_logs (key events, tail):
```text
12-30 09:53:46.860 I/HopaHybridMmbert( 4315): http mmbert cands=19 serverMs=264.07 rttMs=272
12-30 09:53:47.993 I/HopaHybridVlm( 4315): http vlm step=6 ms=880 len=99 raw=<think>
12-30 09:53:53.966 I/HopaHybridVlm( 4315): http vlm step=7 ms=879 len=99 raw=<think>
12-30 09:53:53.967 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=7
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=14 verified=14; timeout=False.
- wall `89.81s` (run `73365 ms`); DeepSeek tokens `37,032` (prompt 36,673, completion 359).
- answer: `Step 1 (pro_expense): Deleted the extra duplicate rows; one of each unique row remains. Deleted the extra duplicate expenses in Pro Expense, leaving one instance of each unique expense.`

## ExpenseDeleteMultiple

**Prompt:** Delete the following expenses from pro expense: Tuition Fees, Dinner Party, Reimbursements.

**Tier & Hybrid trace:**
- path: `None (0 steps / E_TIMEOUT)`; `tier_counts`: anchors=0, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: none
- handoffs: 0
- hybrid_logs (key events, tail):
```text
12-30 10:02:42.610 I/HopaHybridMmbert( 4786): http mmbert cands=8 serverMs=116.85 rttMs=127
12-30 10:02:42.614 I/HopaHybridFallback( 4786): mmbert act: fb_main_add p=0.95 logit=-3.30
12-30 10:02:46.519 I/HopaHybridMmbert( 4786): http mmbert cands=19 serverMs=271.72 rttMs=285
12-30 10:02:47.767 I/HopaHybridVlm( 4786): http vlm step=8 ms=1043 len=115 raw=<think>
12-30 10:02:47.769 I/HopaHybridFallback( 4786): vlm act: ui.longPress
12-30 10:02:52.470 I/HopaHybridVlm( 4786): http vlm step=9 ms=932 len=110 raw=<think>
12-30 10:02:52.472 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:02:58.407 I/HopaHybridVlm( 4786): http vlm step=10 ms=963 len=108 raw=<think>
12-30 10:02:58.409 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:03:04.088 I/HopaHybridVlm( 4786): http vlm step=11 ms=935 len=108 raw=<think>
12-30 10:03:04.090 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:03:08.645 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=12
```

**Result:**
- reward `1.0` ✅; HOPA `ok=False` `source=SCENARIO`; executed=0 verified=0; timeout=False.
- wall `377.43s` (run `360318 ms`); DeepSeek tokens `0` (prompt 0, completion 0).
- error: `E_TIMEOUT` — the turn ran out of time
- answer: `I stopped after 6 minutes.`

## ExpenseDeleteMultiple2

**Prompt:** Delete the following expenses from pro expense: Tuition Fees, Dinner Party, Reimbursements.

**Tier & Hybrid trace:**
- path: `None (0 steps / E_TIMEOUT)`; `tier_counts`: anchors=0, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: none
- handoffs: 0
- hybrid_logs (key events, tail):
```text
12-30 09:55:18.784 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:55:24.523 I/HopaHybridVlm( 4675): http vlm step=6 ms=891 len=107 raw=<think>
12-30 09:55:24.528 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:55:29.994 I/HopaHybridVlm( 4675): http vlm step=7 ms=828 len=107 raw=<think>
12-30 09:55:29.995 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:55:35.000 I/HopaHybridVlm( 4675): http vlm step=8 ms=631 len=107 raw=<think>
12-30 09:55:35.001 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:55:40.266 I/HopaHybridVlm( 4675): http vlm step=9 ms=571 len=107 raw=<think>
12-30 09:55:40.271 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:55:45.675 I/HopaHybridVlm( 4675): http vlm step=10 ms=614 len=107 raw=<think>
12-30 09:55:45.676 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:55:50.055 I/HopaHybridFallback( 4675): escalate:cycle_detected step=11
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=0 verified=0; timeout=False.
- wall `377.38s` (run `360006 ms`); DeepSeek tokens `0` (prompt 0, completion 0).
- error: `E_TIMEOUT` — the turn ran out of time
- answer: `I stopped after 6 minutes.`

## ExpenseDeleteSingle

**Prompt:** Delete the following expenses from pro expense: Tuition Fees.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=5, hybrid-det=0, hybrid-esc=1, model=24, other=0
- `stepSources`: 0–5:anchors → 6–10:vlm → 11:hybrid-esc → 12–35:model
- handoffs (6):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path`
  - step 10: `anchors+hybrid: anchor_no_path`
  - step 11: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=5/20 det=0 elapsed=25343ms mutations=4 noop=1 waits=0 dup=1 cycles=0; recent=[open target app; Access the Tuition Fees expense entry for deletion; Delete the Tuition Fees expens…`
- hybrid_logs (key events, tail):
```text
12-30 09:54:27.418 I/HopaHybridFallback( 4023): vlm act: ui.launch
12-30 09:54:33.120 I/HopaHybridVlm( 4023): http vlm step=7 ms=931 len=112 raw=<think>
12-30 09:54:33.122 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:54:37.891 I/HopaHybridVlm( 4023): http vlm step=8 ms=944 len=99 raw=<think>
12-30 09:54:37.892 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:54:42.364 I/HopaHybridVlm( 4023): http vlm step=9 ms=952 len=116 raw=<think>
12-30 09:54:42.366 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:54:46.836 I/HopaHybridVlm( 4023): http vlm step=10 ms=1085 len=148 raw=<think>
12-30 09:54:51.281 I/HopaHybridVlm( 4023): http vlm step=11 ms=1065 len=143 raw=<think>
12-30 09:54:51.282 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=11
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=34 verified=28; timeout=False.
- wall `187.82s` (run `171530 ms`); DeepSeek tokens `234,087` (prompt 227,863, completion 6,224).
- answer: `Step 1 (pro_expense): I opened the Expense Logs in Pro Expense, but it shows "NO EXPENSE LOGS" with the filter disabled, so there is no Tuition Fees expense on the list to delete. I checked Pro Expense and the Expense Logs list is empty ("NO EXPENSE LOGS"), so there is no Tuition Fees expense to delete — nothing was removed.`

## FilesDeleteFile

**Prompt:** Delete the file 2023_05_12_eager_nurse.jpg from the Android filesystem located in the Pictures folder within the sdk_gphone_x86_64 storage area.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=2, mmbert=0, vlm=5, hybrid-det=0, hybrid-esc=1, model=8, other=0
- `stepSources`: 0–1:anchors → 2–6:vlm → 7:hybrid-esc → 8–15:model
- handoffs (6):
  - step 2: `anchors+hybrid: anchor_no_path`
  - step 3: `anchors+hybrid: anchor_no_path`
  - step 4: `anchors+hybrid: anchor_no_path`
  - step 5: `anchors+hybrid: anchor_no_path`
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path | hybrid: cycle_detected | hybrid_summary: steps=5/20 det=0 elapsed=21400ms mutations=5 noop=0 waits=0 dup=5 cycles=3; recent=[Navigate to the Images folder to locate the file for deletio; Navigate to the Images folder to locate…`
- hybrid_logs (key events, tail):
```text
12-30 09:55:10.439 I/HopaHybridMmbert( 4315): http mmbert cands=15 serverMs=172.33 rttMs=181
12-30 09:55:11.641 I/HopaHybridVlm( 4315): http vlm step=2 ms=993 len=123 raw=<think>
12-30 09:55:11.644 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:55:16.011 I/HopaHybridVlm( 4315): http vlm step=3 ms=977 len=123 raw=<think>
12-30 09:55:16.015 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:55:20.042 I/HopaHybridVlm( 4315): http vlm step=4 ms=527 len=123 raw=<think>
12-30 09:55:20.046 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:55:24.552 I/HopaHybridVlm( 4315): http vlm step=5 ms=1075 len=123 raw=<think>
12-30 09:55:24.555 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:55:28.521 I/HopaHybridVlm( 4315): http vlm step=6 ms=673 len=123 raw=<think>
12-30 09:55:28.524 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 09:55:31.653 I/HopaHybridFallback( 4315): escalate:cycle_detected step=7
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=14 verified=14; timeout=False.
- wall `93.95s` (run `78228 ms`); DeepSeek tokens `89,861` (prompt 88,632, completion 1,229).
- answer: `Step 1 (files): Deleted 2023_05_12_eager_nurse.jpg from Pictures; the file is no longer listed. 2023_05_12_eager_nurse.jpg has been deleted from the Pictures folder in Android storage, and it no longer appears in the file listing.`

## FilesMoveFile

**Prompt:** Move the file setup_exe.exe from Pictures within the sdk_gphone_x86_64 storage area to the Download within the same sdk_gphone_x86_64 storage area in the Android filesystem.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=4, vlm=1, hybrid-det=1, hybrid-esc=0, model=30, other=0
- `stepSources`: 0:hybrid-det → 1–4:mmbert → 5:vlm → 6–35:model
- handoffs (30):
  - step 6: `hybrid: no_progress_loop | hybrid_summary: steps=5/20 det=1 elapsed=24628ms mutations=6 noop=0 waits=0 dup=1 cycles=3; recent=[open com.google.android.documentsui; Images; Images; Images; Images; skip dup launch com.google.android.documentsui]`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
  - step 32: `hybrid: no_progress_loop`
  - step 33: `hybrid: no_progress_loop`
  - step 34: `hybrid: no_progress_loop`
  - step 35: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:05:55.555 I/HopaHybridMmbert( 4786): http mmbert cands=15 serverMs=222.54 rttMs=232
12-30 10:05:55.560 I/HopaHybridFallback( 4786): mmbert act: Images p=0.56 logit=-6.43
12-30 10:05:59.000 I/HopaHybridMmbert( 4786): http mmbert cands=15 serverMs=234.41 rttMs=243
12-30 10:05:59.003 I/HopaHybridFallback( 4786): mmbert act: Images p=0.83 logit=-3.99
12-30 10:06:02.409 I/HopaHybridMmbert( 4786): http mmbert cands=15 serverMs=271.84 rttMs=280
12-30 10:06:02.412 I/HopaHybridFallback( 4786): mmbert act: Images p=0.90 logit=-2.07
12-30 10:06:06.213 I/HopaHybridMmbert( 4786): http mmbert cands=15 serverMs=316.12 rttMs=324
12-30 10:06:06.216 I/HopaHybridFallback( 4786): mmbert act: Images p=0.77 logit=-2.78
12-30 10:06:09.295 I/HopaHybridFallback( 4786): vlm latched on cycle_detected
12-30 10:06:10.465 I/HopaHybridVlm( 4786): http vlm step=5 ms=975 len=142 raw=<think>
12-30 10:06:14.829 I/HopaHybridVlm( 4786): http vlm step=6 ms=1062 len=147 raw=<think>
12-30 10:06:14.830 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=6
```

**Result:**
- reward `1.0` ✅; HOPA `ok=False` `source=SCENARIO`; executed=36 verified=36; timeout=False.
- wall `242.82s` (run `227335 ms`); DeepSeek tokens `314,720` (prompt 307,475, completion 7,245).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## MarkorAddNoteHeader

**Prompt:** Update the Markor note copy_cool_snake.txt by adding the following text, along with a new blank line before the existing content: "9pej0L48OHebXPVJPN3g", and rename it to 2023_08_25_polite_pig.md.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=5, mmbert=0, vlm=7, hybrid-det=0, hybrid-esc=1, model=23, other=0
- `stepSources`: 0–4:anchors → 5–11:vlm → 12:hybrid-esc → 13–35:model
- handoffs (8):
  - step 5: `anchors+hybrid: ask_model`
  - step 6: `anchors+hybrid: ask_model`
  - step 7: `anchors+hybrid: ask_model`
  - step 8: `anchors+hybrid: ask_model`
  - step 9: `anchors+hybrid: ask_model`
  - step 10: `anchors+hybrid: ask_model`
  - step 11: `anchors+hybrid: ask_model`
  - step 12: `anchors+hybrid: ask_model | hybrid: cycle_detected | hybrid_summary: steps=7/20 det=0 elapsed=45182ms mutations=3 noop=0 waits=0 dup=1 cycles=3; recent=[access rename option from menu; open context menu/selection; access rename option from menu; open context …`
- hybrid_logs (key events, tail):
```text
12-30 09:59:02.389 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:59:08.573 I/HopaHybridVlm( 4675): http vlm step=2 ms=937 len=94 raw=<think>
12-30 09:59:08.578 I/HopaHybridFallback( 4675): vlm act: ui.longPress
12-30 09:59:15.484 I/HopaHybridVlm( 4675): http vlm step=3 ms=1119 len=92 raw=<think>
12-30 09:59:15.485 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 09:59:21.754 I/HopaHybridVlm( 4675): http vlm step=4 ms=970 len=94 raw=<think>
12-30 09:59:21.755 I/HopaHybridFallback( 4675): vlm act: ui.longPress
12-30 09:59:27.615 I/HopaHybridVlm( 4675): http vlm step=5 ms=955 len=111 raw=<think>
12-30 09:59:27.617 I/HopaHybridFallback( 4675): vlm act: ui.longPress
12-30 09:59:34.303 I/HopaHybridVlm( 4675): http vlm step=6 ms=974 len=94 raw=<think>
12-30 09:59:34.305 I/HopaHybridFallback( 4675): vlm act: ui.longPress
12-30 09:59:39.546 I/HopaHybridFallback( 4675): escalate:cycle_detected step=7
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=32 verified=32; timeout=False.
- wall `253.38s` (run `237687 ms`); DeepSeek tokens `235,919` (prompt 231,307, completion 4,612).
- error: `E_BLOCKED` — repeated action cycle: ui.back
- answer: `Step 1 (markor): Done: Note editor saved with the requested header at the top. Step 2 (markor): I got stuck alternating between two steps, so I stopped.`

## MarkorChangeNoteContent

**Prompt:** Update the content of copy_cool_snake.txt to "99pej0L48OHebXPVJPN3" in Markor and change its name to backup_sharp_yacht.txt.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=14, mmbert=0, vlm=7, hybrid-det=0, hybrid-esc=1, model=32, other=0
- `stepSources`: 0–13:anchors → 14–20:vlm → 21:hybrid-esc → 22–53:model
- handoffs (8):
  - step 14: `anchors+hybrid: ask_model`
  - step 15: `anchors+hybrid: ask_model`
  - step 16: `anchors+hybrid: ask_model`
  - step 17: `anchors+hybrid: ask_model`
  - step 18: `anchors+hybrid: ask_model`
  - step 19: `anchors+hybrid: ask_model`
  - step 20: `anchors+hybrid: ask_model`
  - step 21: `anchors+hybrid: ask_model | hybrid: cycle_detected | hybrid_summary: steps=7/20 det=0 elapsed=30756ms mutations=4 noop=0 waits=0 dup=1 cycles=3; recent=[access rename option from menu; open context menu for renaming file; long press to select the file for ren…`
- hybrid_logs (key events, tail):
```text
12-30 09:58:12.404 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:58:16.608 I/HopaHybridVlm( 4023): http vlm step=2 ms=875 len=102 raw=<think>
12-30 09:58:16.609 I/HopaHybridFallback( 4023): vlm act: ui.longPress
12-30 09:58:20.955 I/HopaHybridVlm( 4023): http vlm step=3 ms=935 len=109 raw=<think>
12-30 09:58:20.957 I/HopaHybridFallback( 4023): vlm act: ui.longPress
12-30 09:58:25.038 I/HopaHybridVlm( 4023): http vlm step=4 ms=602 len=95 raw=<think>
12-30 09:58:25.039 I/HopaHybridFallback( 4023): vlm act: ui.longPress
12-30 09:58:29.618 I/HopaHybridVlm( 4023): http vlm step=5 ms=1056 len=91 raw=<think>
12-30 09:58:29.620 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:58:34.237 I/HopaHybridVlm( 4023): http vlm step=6 ms=977 len=122 raw=<think>
12-30 09:58:34.239 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 09:58:37.430 I/HopaHybridFallback( 4023): escalate:cycle_detected step=7
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=52 verified=52; timeout=False.
- wall `263.21s` (run `247271 ms`); DeepSeek tokens `319,711` (prompt 315,912, completion 3,799).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (markor): Done: Note editor saved with the requested content. Step 2 (markor): I stopped: this turn reached its 300000-token budget.`

## MarkorCreateFolder

**Prompt:** Create a new folder in Markor named folder_20261230_115616.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=5, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–4:anchors
- handoffs: 0

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=4 verified=4; timeout=False.
- wall `40.87s` (run `24033 ms`); DeepSeek tokens `11,643` (prompt 11,549, completion 94).
- answer: `Step 1 (markor): Done: Root list after creating folder '${folder}'. Folder folder_20261230_115616 was created in Markor.`

## MarkorCreateNote

**Prompt:** Create a new note in Markor named copy_cool_snake.txt with the following text: The dog's vet appointment is next Monday at 11 AM.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=9, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–8:anchors
- handoffs: 0

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=8 verified=8; timeout=False.
- wall `51.13s` (run `33919 ms`); DeepSeek tokens `17,721` (prompt 17,471, completion 250).
- answer: `Step 1 (markor): Done: Note editor saved with the requested content. Note copy_cool_snake.txt was created in Markor with the text "The dog's vet appointment is next Monday at 11 AM."`

## MarkorCreateNoteAndSms

**Prompt:** Create a new note in Markor named copy_cool_snake.txt with the following text: The dog's vet appointment is next Monday at 11 AM.. Share the entire content of the note with the phone number +16621708301 via SMS using Simple SMS Messenger

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=9, mmbert=2, vlm=2, hybrid-det=1, hybrid-esc=0, model=8, other=0
- `stepSources`: 0–8:anchors → 9–10:mmbert → 11:hybrid-det → 12–13:vlm → 14–21:model
- handoffs (8):
  - step 14: `hybrid: no_progress_loop | hybrid_summary: steps=4/20 det=1 elapsed=24010ms mutations=3 noop=2 waits=0 dup=2 cycles=0; recent=[action: open app; Start a conversation | no_conversations_placeholder_2; auto-fill phone -> Add Contact or Number…; confirm the new …`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:59:32.375 I/HopaHybridMmbert( 4315): http mmbert cands=24 serverMs=366.74 rttMs=377
12-30 10:59:32.377 I/HopaHybridFallback( 4315): mmbert act: action: open app p=0.82 logit=-4.87
12-30 10:59:36.673 I/HopaHybridMmbert( 4315): http mmbert cands=14 serverMs=242.2 rttMs=253
12-30 10:59:36.677 I/HopaHybridFallback( 4315): mmbert act: Start a conversation | no_conversations_placehol p=0.93 logit=-9.99
12-30 10:59:44.841 I/HopaHybridMmbert( 4315): http mmbert cands=11 serverMs=266.53 rttMs=277
12-30 10:59:46.157 I/HopaHybridVlm( 4315): http vlm step=3 ms=1090 len=96 raw=<think>
12-30 10:59:46.158 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:59:51.651 I/HopaHybridVlm( 4315): http vlm step=4 ms=1475 len=96 raw=<think>
12-30 10:59:51.653 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:59:56.005 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=5
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=20 verified=18; timeout=False.
- wall `122.61s` (run `106501 ms`); DeepSeek tokens `85,145` (prompt 83,837, completion 1,308).
- answer: `Step 1 (markor): Done: Note editor saved with the requested content. Step 2 (model): The note's text "The dog's vet appointment is next Monday at 11 AM." has been sent as an SMS to +16621708301 via Simple SMS Messenger. The note copy_cool_snake.txt was created in Markor with the text "The dog's vet appointment is next Monday at 11 AM." and its full content was sent via SMS to +16621708301 using S…`

## MarkorCreateNoteFromClipboard

**Prompt:** Create a note in Markor named copy_cool_snake.txt. Perform a paste operation in the note and save the note.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=1, vlm=4, hybrid-det=1, hybrid-esc=0, model=9, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2–5:vlm → 6–14:model
- handoffs (9):
  - step 6: `hybrid: no_progress_loop | hybrid_summary: steps=5/20 det=1 elapsed=32760ms mutations=3 noop=2 waits=0 dup=2 cycles=0; recent=[open net.gsantner.markor; Create a new file or folder | fab_add_new_item; change file extension to .txt; Enter the filename without …`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:01:56.580 I/HopaHybridMmbert( 4023): http mmbert cands=18 serverMs=426.01 rttMs=435
12-30 10:01:56.583 I/HopaHybridFallback( 4023): mmbert act: Create a new file or folder | fab_add_new_item p=0.76 logit=-4.36
12-30 10:02:00.591 I/HopaHybridMmbert( 4023): http mmbert cands=14 serverMs=279.2 rttMs=288
12-30 10:02:01.729 I/HopaHybridVlm( 4023): http vlm step=2 ms=931 len=91 raw=<think>
12-30 10:02:01.730 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:02:07.707 I/HopaHybridVlm( 4023): http vlm step=3 ms=996 len=122 raw=<think>
12-30 10:02:07.709 I/HopaHybridFallback( 4023): vlm act: ui.type
12-30 10:02:13.323 I/HopaHybridVlm( 4023): http vlm step=4 ms=863 len=91 raw=<think>
12-30 10:02:13.324 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:02:19.114 I/HopaHybridVlm( 4023): http vlm step=5 ms=962 len=91 raw=<think>
12-30 10:02:19.115 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:02:23.950 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=6
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=14 verified=13; timeout=False.
- wall `106.23s` (run `89760 ms`); DeepSeek tokens `101,599` (prompt 99,475, completion 2,124).
- answer: `Step 1 (model): Created the note copy_cool_snake.txt in Markor, pasted the clipboard content into it, and saved it. The note copy_cool_snake.txt was created in Markor, the clipboard content was pasted into it, and the note was saved.`

## MarkorDeleteAllNotes

**Prompt:** Delete all my notes in Markor.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=13, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–12:anchors
- handoffs: 0

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=12 verified=12; timeout=False.
- wall `79.87s` (run `45874 ms`); DeepSeek tokens `11,570` (prompt 11,508, completion 62).
- answer: `Step 1 (markor): Done: deleted. Done: deleted.`

## MarkorDeleteNewestNote

**Prompt:** Delete the newest note in Markor.

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=11, mmbert=2, vlm=4, hybrid-det=0, hybrid-esc=1, model=7, other=0
- `stepSources`: 0–10:anchors → 11–12:mmbert → 13–16:vlm → 17:hybrid-esc → 18–24:model
- handoffs (7):
  - step 11: `anchors+hybrid: anchor_error`
  - step 12: `anchors+hybrid: anchor_error`
  - step 13: `anchors+hybrid: anchor_error`
  - step 14: `anchors+hybrid: anchor_error`
  - step 15: `anchors+hybrid: anchor_error`
  - step 16: `anchors+hybrid: anchor_error`
  - step 17: `anchors+hybrid: anchor_error | hybrid: cycle_detected | hybrid_summary: steps=6/20 det=0 elapsed=27010ms mutations=2 noop=0 waits=0 dup=1 cycles=3; recent=[action: navigate back; QuickNote | nav_quicknote; select the note for deletion; select the note for del…`
- hybrid_logs (key events, tail):
```text
12-30 10:11:46.340 I/HopaHybridMmbert( 4786): http mmbert cands=24 serverMs=486.49 rttMs=498
12-30 10:11:46.348 I/HopaHybridFallback( 4786): mmbert act: QuickNote | nav_quicknote p=0.31 logit=-11.54
12-30 10:11:50.171 I/HopaHybridMmbert( 4786): http mmbert cands=27 serverMs=332.7 rttMs=342
12-30 10:11:51.391 I/HopaHybridVlm( 4786): http vlm step=13 ms=1045 len=95 raw=<think>
12-30 10:11:51.392 I/HopaHybridFallback( 4786): vlm act: ui.longPress
12-30 10:11:56.177 I/HopaHybridVlm( 4786): http vlm step=14 ms=971 len=95 raw=<think>
12-30 10:11:56.180 I/HopaHybridFallback( 4786): vlm act: ui.longPress
12-30 10:12:00.451 I/HopaHybridVlm( 4786): http vlm step=15 ms=606 len=95 raw=<think>
12-30 10:12:00.453 I/HopaHybridFallback( 4786): vlm act: ui.longPress
12-30 10:12:05.266 I/HopaHybridVlm( 4786): http vlm step=16 ms=939 len=95 raw=<think>
12-30 10:12:05.268 I/HopaHybridFallback( 4786): vlm act: ui.longPress
12-30 10:12:08.650 I/HopaHybridFallback( 4786): escalate:cycle_detected step=17
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=23 verified=22; timeout=False.
- wall `130.61s` (run `113826 ms`); DeepSeek tokens `75,120` (prompt 73,934, completion 1,186).
- answer: `Step 1 (markor): Deleted the newest note, 2023_05_12_eager_nurse.md, from Markor's Documents folder. Deleted the newest note, 2023_05_12_eager_nurse.md, from Markor's Documents folder.`

## MarkorDeleteNote

**Prompt:** Delete the note in Markor named copy_cool_snake.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=5, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–4:anchors
- handoffs: 0

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=4 verified=4; timeout=False.
- wall `55.45s` (run `23953 ms`); DeepSeek tokens `11,579` (prompt 11,527, completion 52).
- answer: `Step 1 (markor): Done: deleted. The note named copy_cool_snake has been deleted from Markor.`

## MarkorEditNote

**Prompt:** Edit note_HrbOn.txt in Markor. Add to the top of the note Inconceivable!

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=5, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–4:anchors
- handoffs: 0

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=4 verified=4; timeout=False.
- wall `34.8s` (run `19589 ms`); DeepSeek tokens `11,870` (prompt 11,572, completion 298).
- answer: `Step 1 (markor): Done: Note editor saved with the requested header at the top. Note_HrbOn.txt in Markor now has "Inconceivable!" added to the top.`

## MarkorMergeNotes

**Prompt:** Merge the contents of Markor notes copy_cool_snake.txt, backup_sharp_yacht.txt and 2023_03_23_busy_penguin.txt (in the same order) into a new Markor note named HebXPVJP and save it. Add a new line between the content of each note.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=20, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–19:anchors
- handoffs: 0

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=18 verified=18; timeout=False.
- wall `101.97s` (run `86622 ms`); DeepSeek tokens `21,195` (prompt 20,101, completion 1,094).
- answer: `Step 1 (markor): Done: Note editor saved with the merged contents of both notes. Step 2 (markor): Done: Note editor saved with the merged contents of both notes. Merged copy_cool_snake.txt, backup_sharp_yacht.txt and 2023_03_23_busy_penguin.txt in that order, with a new line between each note's content, into the new Markor note HebXPVJP (saved as HebXPVJP.md).`

## MarkorMoveNote

**Prompt:** In Markor, move the note final_good_banana.md from TravelItineraries to MeetingMinutes.

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=13, mmbert=1, vlm=5, hybrid-det=0, hybrid-esc=1, model=10, other=0
- `stepSources`: 0–12:anchors → 13:mmbert → 14–18:vlm → 19:hybrid-esc → 20–29:model
- handoffs (7):
  - step 13: `anchors+hybrid: anchor_error`
  - step 14: `anchors+hybrid: anchor_error`
  - step 15: `anchors+hybrid: anchor_error`
  - step 16: `anchors+hybrid: anchor_error`
  - step 17: `anchors+hybrid: anchor_error`
  - step 18: `anchors+hybrid: anchor_error`
  - step 19: `anchors+hybrid: anchor_error | hybrid: cycle_detected | hybrid_summary: steps=6/20 det=0 elapsed=37636ms mutations=4 noop=0 waits=0 dup=1 cycles=3; recent=[action: navigate back; select the file final_good_banana.md for moving; open context menu for final_goo…`
- hybrid_logs (key events, tail):
```text
12-30 10:14:20.353 I/HopaHybridMmbert( 4786): http mmbert cands=31 serverMs=827.97 rttMs=838
12-30 10:14:21.588 I/HopaHybridVlm( 4786): http vlm step=14 ms=996 len=109 raw=<think>
12-30 10:14:21.591 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:14:27.905 I/HopaHybridVlm( 4786): http vlm step=15 ms=1040 len=109 raw=<think>
12-30 10:14:27.908 I/HopaHybridFallback( 4786): vlm act: ui.longPress
12-30 10:14:34.380 I/HopaHybridVlm( 4786): http vlm step=16 ms=983 len=109 raw=<think>
12-30 10:14:34.384 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:14:40.352 I/HopaHybridVlm( 4786): http vlm step=17 ms=685 len=109 raw=<think>
12-30 10:14:40.355 I/HopaHybridFallback( 4786): vlm act: ui.longPress
12-30 10:14:46.469 I/HopaHybridVlm( 4786): http vlm step=18 ms=730 len=109 raw=<think>
12-30 10:14:46.473 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:14:52.169 I/HopaHybridFallback( 4786): escalate:cycle_detected step=19
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=28 verified=28; timeout=False.
- wall `175.51s` (run `159386 ms`); DeepSeek tokens `106,363` (prompt 104,521, completion 1,842).
- answer: `Step 1 (markor): Moved final_good_banana.md into the MeetingMinutes folder, and it now shows there. The note final_good_banana.md has been moved from TravelItineraries to MeetingMinutes.`

## MarkorTranscribeReceipt

**Prompt:** Create a file in Markor, called receipt.md with the transactions from the receipt.png. Use Simple Gallery to view the receipt. Please enter transactions in csv format including the header "Date, Item, Amount".

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=14, mmbert=0, vlm=4, hybrid-det=1, hybrid-esc=1, model=13, other=0
- `stepSources`: 0:hybrid-det → 1:vlm → 2–11:model → 12–25:anchors → 26–28:vlm → 29:hybrid-esc → 30–32:model
- handoffs (14):
  - step 2: `hybrid: no_progress_loop | hybrid_summary: steps=1/20 det=1 elapsed=10709ms mutations=2 noop=0 waits=0 dup=1 cycles=0; recent=[open com.simplemobiletools.gallery.pro; skip dup launch com.simplemobiletools.gallery.pro]`
  - step 3: `hybrid: no_progress_loop`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 26: `anchors+hybrid: anchor_no_path`
  - step 27: `anchors+hybrid: anchor_no_path`
  - step 28: `anchors+hybrid: anchor_no_path`
  - step 29: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=0 elapsed=13457ms mutations=1 noop=2 waits=0 dup=1 cycles=0; recent=[Update the receipt content with the correct details; Update receipt content with correct details; U…`
- hybrid_logs (key events, tail):
```text
12-30 10:07:21.414 I/HopaHybridMmbert( 4675): http mmbert cands=13 serverMs=191.09 rttMs=200
12-30 10:07:22.563 I/HopaHybridVlm( 4675): http vlm step=1 ms=949 len=123 raw=<think>
12-30 10:07:27.113 I/HopaHybridVlm( 4675): http vlm step=2 ms=980 len=127 raw=<think>
12-30 10:07:27.114 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=2
12-30 10:09:34.610 I/HopaHybridMmbert( 4675): http mmbert cands=24 serverMs=305.39 rttMs=314
12-30 10:09:35.966 I/HopaHybridVlm( 4675): http vlm step=2 ms=1158 len=176 raw=<think>
12-30 10:09:35.968 I/HopaHybridFallback( 4675): vlm act: ui.type
12-30 10:09:40.509 I/HopaHybridVlm( 4675): http vlm step=3 ms=1139 len=168 raw=<think>
12-30 10:09:40.511 I/HopaHybridFallback( 4675): vlm act: ui.type
12-30 10:09:44.594 I/HopaHybridVlm( 4675): http vlm step=4 ms=739 len=168 raw=<think>
12-30 10:09:44.595 I/HopaHybridFallback( 4675): vlm act: ui.type
12-30 10:09:47.751 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=5
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=26 verified=23; timeout=False.
- wall `185.68s` (run `169663 ms`); DeepSeek tokens `178,578` (prompt 171,921, completion 6,657).
- answer: `Step 1 (model): I opened receipt.png in Simple Gallery: the only legible transaction line is 2023-03-23, Wireless Mouse, $11.03 (the lines above it are blacked out and not readable). Step 2 (markor): Done: Note editor saved with the requested content. Step 3 (markor): Done: Note editor saved with the requested content. Step 4 (markor): Done: Note editor saved with the requested content. Step 5 (m…`

## MarkorTranscribeVideo

**Prompt:** Transcribe the contents of video moment_33_HD_2023_07_12.mp4 by watching it in VLC player (located in Download) and writing the sequence of strings shown on each frame to the text file moment_33_HD_2023_07_12_transcription.txt in Markor as a comma separated list. For example, if the first frame shows the text "edna" and the second frame shows the text "pineapple", then the text file should contain only the following text: "edna, pineapple".

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=5, hybrid-det=1, hybrid-esc=0, model=30, other=0
- `stepSources`: 0:hybrid-det → 1–5:vlm → 6–35:model
- handoffs (30):
  - step 6: `hybrid: no_progress_loop | hybrid_summary: steps=5/20 det=1 elapsed=34727ms mutations=4 noop=0 waits=2 dup=0 cycles=0; recent=[open org.videolan.vlc; Access Internal memory to navigate to the Download folder; Open the Download folder to access the video file;…`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
  - step 32: `hybrid: no_progress_loop`
  - step 33: `hybrid: no_progress_loop`
  - step 34: `hybrid: no_progress_loop`
  - step 35: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:04:33.702 I/HopaHybridMmbert( 4023): http mmbert cands=25 serverMs=563.83 rttMs=574
12-30 10:04:34.933 I/HopaHybridVlm( 4023): http vlm step=1 ms=996 len=119 raw=<think>
12-30 10:04:34.935 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:04:41.552 I/HopaHybridVlm( 4023): http vlm step=2 ms=973 len=111 raw=<think>
12-30 10:04:41.555 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:04:47.940 I/HopaHybridVlm( 4023): http vlm step=3 ms=1263 len=148 raw=<think>
12-30 10:04:47.942 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:04:51.700 I/HopaHybridVlm( 4023): http vlm step=4 ms=940 len=100 raw=<think>
12-30 10:04:51.700 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:04:56.458 I/HopaHybridVlm( 4023): http vlm step=5 ms=882 len=100 raw=<think>
12-30 10:04:56.458 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:05:00.239 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=6
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=36 verified=36; timeout=False.
- wall `232.91s` (run `216287 ms`); DeepSeek tokens `313,079` (prompt 308,430, completion 4,649).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## NotesIsTodo

**Prompt:** Is the note titled 'Budget Spreadsheet' in the Joplin app marked as a todo item? Respond with either 'True' if it is a todo or 'False' if not.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=1, hybrid-esc=0, model=5, other=0
- `stepSources`: 0:hybrid-det → 1–2:vlm → 3–7:model
- handoffs (5):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=19307ms mutations=1 noop=2 waits=0 dup=2 cycles=0; recent=[open net.cozic.joplin; Access search to find the note titled 'Budget Spreadsheet'; Access search to find the note titled 'Budget Spr…`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:00:18.753 I/HopaHybridFallback( 4315): hybrid open_app: net.cozic.joplin
12-30 10:00:26.511 I/HopaHybridMmbert( 4315): http mmbert cands=44 serverMs=620.4 rttMs=631
12-30 10:00:27.864 I/HopaHybridVlm( 4315): http vlm step=1 ms=1097 len=119 raw=<think>
12-30 10:00:27.868 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:00:33.594 I/HopaHybridVlm( 4315): http vlm step=2 ms=849 len=119 raw=<think>
12-30 10:00:33.603 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:00:38.059 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=3
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=7 verified=5; timeout=False.
- wall `65.38s` (run `48097 ms`); DeepSeek tokens `55,966` (prompt 55,242, completion 724).
- answer: `Step 1 (model): False False`

## NotesMeetingAttendeeCount

**Prompt:** How many attendees were present in the meeting titled 'Project Status Update' in the Joplin app? Express your answer as just a single number.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=3, vlm=3, hybrid-det=1, hybrid-esc=0, model=9, other=0
- `stepSources`: 0:hybrid-det → 1–3:mmbert → 4–6:vlm → 7–15:model
- handoffs (9):
  - step 7: `hybrid: no_progress_loop | hybrid_summary: steps=6/20 det=1 elapsed=31627ms mutations=3 noop=0 waits=2 dup=0 cycles=0; recent=[action: navigate back; action: navigate back; action: navigate back; open target app; Joplin app is loading, waiting for the interfa…`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:16:28.444 I/HopaHybridMmbert( 4786): http mmbert cands=19 serverMs=276.95 rttMs=288
12-30 10:16:28.450 I/HopaHybridFallback( 4786): mmbert act: action: navigate back p=0.93 logit=-6.24
12-30 10:16:31.626 I/HopaHybridMmbert( 4786): http mmbert cands=19 serverMs=306.08 rttMs=317
12-30 10:16:31.630 I/HopaHybridFallback( 4786): mmbert act: action: navigate back p=0.86 logit=-8.09
12-30 10:16:34.653 I/HopaHybridFallback( 4786): vlm latched on no_progress_loop
12-30 10:16:35.770 I/HopaHybridVlm( 4786): http vlm step=4 ms=873 len=85 raw=<think>
12-30 10:16:35.771 I/HopaHybridFallback( 4786): vlm act: ui.launch
12-30 10:16:41.552 I/HopaHybridVlm( 4786): http vlm step=5 ms=844 len=103 raw=<think>
12-30 10:16:41.552 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:16:46.887 I/HopaHybridVlm( 4786): http vlm step=6 ms=487 len=109 raw=<think>
12-30 10:16:46.887 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:16:51.602 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=7
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=15 verified=9; timeout=False.
- wall `93.94s` (run `77247 ms`); DeepSeek tokens `94,213` (prompt 93,294, completion 919).
- answer: `Step 1 (model): 50 50`

## NotesRecipeIngredientCount

**Prompt:** What quantity of hemp seeds do I need for the recipe 'Tacos' in the Joplin app? Express your answer in the format <amount> <unit> where both the amount and unit exactly match the format in the recipe.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=3, vlm=3, hybrid-det=1, hybrid-esc=0, model=14, other=0
- `stepSources`: 0:hybrid-det → 1–3:mmbert → 4–6:vlm → 7–20:model
- handoffs (14):
  - step 7: `hybrid: no_progress_loop | hybrid_summary: steps=6/20 det=1 elapsed=32279ms mutations=3 noop=0 waits=2 dup=0 cycles=0; recent=[action: navigate back; action: navigate back; action: navigate back; open target app; Joplin app is loading, waiting for the interfa…`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:10:43.679 I/HopaHybridMmbert( 4675): http mmbert cands=19 serverMs=310.91 rttMs=323
12-30 10:10:43.683 I/HopaHybridFallback( 4675): mmbert act: action: navigate back p=0.90 logit=-4.56
12-30 10:10:46.855 I/HopaHybridMmbert( 4675): http mmbert cands=19 serverMs=322.91 rttMs=334
12-30 10:10:46.859 I/HopaHybridFallback( 4675): mmbert act: action: navigate back p=0.82 logit=-7.17
12-30 10:10:49.736 I/HopaHybridFallback( 4675): vlm latched on no_progress_loop
12-30 10:10:50.957 I/HopaHybridVlm( 4675): http vlm step=4 ms=951 len=85 raw=<think>
12-30 10:10:50.958 I/HopaHybridFallback( 4675): vlm act: ui.launch
12-30 10:10:57.096 I/HopaHybridVlm( 4675): http vlm step=5 ms=899 len=103 raw=<think>
12-30 10:10:57.096 I/HopaHybridFallback( 4675): vlm act: ui.wait
12-30 10:11:02.685 I/HopaHybridVlm( 4675): http vlm step=6 ms=862 len=109 raw=<think>
12-30 10:11:02.686 I/HopaHybridFallback( 4675): vlm act: ui.wait
12-30 10:11:07.317 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=7
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=20 verified=12; timeout=False.
- wall `126.61s` (run `110345 ms`); DeepSeek tokens `157,495` (prompt 155,687, completion 1,808).
- answer: `Step 1 (model): 1/4 cup 1/4 cup`

## NotesTodoItemCount

**Prompt:** How many to-dos do I have in the 'Health' folder in the Joplin app? Express your answer as just a single number.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=1, hybrid-det=1, hybrid-esc=0, model=25, other=0
- `stepSources`: 0:hybrid-det → 1:vlm → 2–26:model
- handoffs (25):
  - step 2: `hybrid: no_progress_loop | hybrid_summary: steps=1/20 det=1 elapsed=13270ms mutations=1 noop=1 waits=0 dup=1 cycles=0; recent=[open net.cozic.joplin; skip dup launch net.cozic.joplin]`
  - step 3: `hybrid: no_progress_loop`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:08:30.733 I/HopaHybridFallback( 4023): hybrid open_app: net.cozic.joplin
12-30 10:08:37.236 I/HopaHybridMmbert( 4023): http mmbert cands=33 serverMs=462.78 rttMs=483
12-30 10:08:38.411 I/HopaHybridVlm( 4023): http vlm step=1 ms=934 len=107 raw=<think>
12-30 10:08:44.001 I/HopaHybridVlm( 4023): http vlm step=2 ms=950 len=107 raw=<think>
12-30 10:08:44.002 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=2
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=27 verified=26; timeout=False.
- wall `214.5s` (run `198857 ms`); DeepSeek tokens `306,680` (prompt 297,865, completion 8,815).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## OpenAppTaskEval

**Prompt:** Open the dialer app. Clear any pop-ups that may appear by granting all permissions that are required.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=0, hybrid-esc=0, model=3, other=0
- `stepSources`: 0–1:vlm → 2–4:model
- handoffs (3):
  - step 2: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=0 elapsed=10917ms mutations=1 noop=1 waits=0 dup=1 cycles=0; recent=[to open the Phone app and proceed with granting permissions; skip dup launch com.android.phone]`
  - step 3: `hybrid: no_progress_loop`
  - step 4: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:01:27.280 I/HopaHybridMmbert( 4315): http mmbert cands=19 serverMs=295.57 rttMs=306
12-30 10:01:28.536 I/HopaHybridVlm( 4315): http vlm step=0 ms=972 len=130 raw=<think>
12-30 10:01:28.537 I/HopaHybridFallback( 4315): vlm act: ui.launch
12-30 10:01:34.128 I/HopaHybridVlm( 4315): http vlm step=1 ms=874 len=101 raw=<think>
12-30 10:01:37.887 I/HopaHybridVlm( 4315): http vlm step=2 ms=797 len=126 raw=<think>
12-30 10:01:37.887 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=2
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=4 verified=3; timeout=False.
- wall `45.0s` (run `28907 ms`); DeepSeek tokens `31,764` (prompt 31,357, completion 407).
- answer: `Step 1 (model): The Phone dialer app is open and fully usable, with no permission pop-ups needing approval. The Phone dialer app is open and fully usable, with no permission pop-ups needing approval.`

## OsmAndFavorite

**Prompt:** Add a favorite location marker for Schaan, Liechtenstein in the OsmAnd maps app.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=15, hybrid-det=0, hybrid-esc=1, model=4, other=0
- `stepSources`: 0–5:anchors → 6–20:vlm → 21:hybrid-esc → 22–25:model
- handoffs (16):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path`
  - step 10: `anchors+hybrid: anchor_no_path`
  - step 11: `anchors+hybrid: anchor_no_path`
  - step 12: `anchors+hybrid: anchor_no_path`
  - step 13: `anchors+hybrid: anchor_no_path`
  - step 14: `anchors+hybrid: anchor_no_path`
  - step 15: `anchors+hybrid: anchor_no_path`
  - step 16: `anchors+hybrid: anchor_no_path`
  - step 17: `anchors+hybrid: anchor_no_path`
  - step 18: `anchors+hybrid: anchor_no_path`
  - step 19: `anchors+hybrid: anchor_no_path`
  - step 20: `anchors+hybrid: anchor_no_path`
  - step 21: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=15/20 det=0 elapsed=87947ms mutations=12 noop=2 waits=0 dup=2 cycles=1; recent=[enter location name for favorite marker; save the favorite location marker for Schaan, Liechtenst…`
- hybrid_logs (key events, tail):
```text
12-30 10:19:14.059 I/HopaHybridFallback( 4786): vlm act: ui.type
12-30 10:19:20.038 I/HopaHybridVlm( 4786): http vlm step=16 ms=946 len=121 raw=<think>
12-30 10:19:20.042 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:19:25.016 I/HopaHybridVlm( 4786): http vlm step=17 ms=840 len=103 raw=<think>
12-30 10:19:25.017 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:19:31.338 I/HopaHybridVlm( 4786): http vlm step=18 ms=996 len=110 raw=<think>
12-30 10:19:31.342 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:19:37.286 I/HopaHybridVlm( 4786): http vlm step=19 ms=978 len=110 raw=<think>
12-30 10:19:37.291 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:19:42.584 I/HopaHybridVlm( 4786): http vlm step=20 ms=581 len=110 raw=<think>
12-30 10:19:42.588 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:19:46.919 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=21
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=24 verified=20; timeout=False.
- wall `169.71s` (run `154476 ms`); DeepSeek tokens `49,847` (prompt 44,499, completion 5,348).
- answer: `Step 1 (osmand): The favorite marker "Schaan, Liechtenstein" (group Favorites, Liechtenstein) is saved and shown in OsmAnd, so the step is complete. The favorite marker "Schaan, Liechtenstein" has been saved in OsmAnd.`

## OsmAndMarker

**Prompt:** Add a location marker for Schaan, Liechtenstein in the OsmAnd maps app.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=10, hybrid-det=0, hybrid-esc=1, model=30, other=0
- `stepSources`: 0–5:anchors → 6–15:vlm → 16:hybrid-esc → 17–46:model
- handoffs (11):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path`
  - step 10: `anchors+hybrid: anchor_no_path`
  - step 11: `anchors+hybrid: anchor_no_path`
  - step 12: `anchors+hybrid: anchor_no_path`
  - step 13: `anchors+hybrid: anchor_no_path`
  - step 14: `anchors+hybrid: anchor_no_path`
  - step 15: `anchors+hybrid: anchor_no_path`
  - step 16: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=10/20 det=0 elapsed=54390ms mutations=8 noop=2 waits=0 dup=2 cycles=0; recent=[add location marker for Schaan, Liechtenstein; open search to find Schaan, Liechtenstein; select S…`
- hybrid_logs (key events, tail):
```text
12-30 10:13:34.843 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:13:41.452 I/HopaHybridVlm( 4675): http vlm step=11 ms=960 len=102 raw=<think>
12-30 10:13:41.454 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:13:45.478 I/HopaHybridVlm( 4675): http vlm step=12 ms=923 len=110 raw=<think>
12-30 10:13:45.480 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:13:51.828 I/HopaHybridVlm( 4675): http vlm step=13 ms=979 len=107 raw=<think>
12-30 10:13:51.831 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:13:55.729 I/HopaHybridVlm( 4675): http vlm step=14 ms=883 len=74 raw=<think>
12-30 10:13:55.730 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:13:59.529 I/HopaHybridVlm( 4675): http vlm step=15 ms=928 len=74 raw=<think>
12-30 10:13:59.530 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:14:02.339 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=16
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=45 verified=43; timeout=False.
- wall `282.15s` (run `266381 ms`); DeepSeek tokens `310,405` (prompt 304,644, completion 5,761).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (osmand): I stopped: this turn reached its 300000-token budget.`

## OsmAndTrack

**Prompt:** Save a track with waypoints Oberplanken, Liechtenstein, Schaanwald, Liechtenstein, Balzers, Liechtenstein, Nendeln, Liechtenstein in the OsmAnd maps app in the same order as listed.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=1, vlm=9, hybrid-det=1, hybrid-esc=0, model=28, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2–10:vlm → 11–38:model
- handoffs (28):
  - step 11: `hybrid: cycle_detected | hybrid_summary: steps=10/20 det=1 elapsed=64115ms mutations=11 noop=0 waits=0 dup=1 cycles=3; recent=[Search for the first waypoint, Oberplanken, to add it to the; skip dup launch net.osmand; clear the current search input to enter a …`
  - step 12: `hybrid: cycle_detected`
  - step 13: `hybrid: cycle_detected`
  - step 14: `hybrid: cycle_detected`
  - step 15: `hybrid: cycle_detected`
  - step 16: `hybrid: cycle_detected`
  - step 17: `hybrid: cycle_detected`
  - step 18: `hybrid: cycle_detected`
  - step 19: `hybrid: cycle_detected`
  - step 20: `hybrid: cycle_detected`
  - step 21: `hybrid: cycle_detected`
  - step 22: `hybrid: cycle_detected`
  - step 23: `hybrid: cycle_detected`
  - step 24: `hybrid: cycle_detected`
  - step 25: `hybrid: cycle_detected`
  - step 26: `hybrid: cycle_detected`
  - step 27: `hybrid: cycle_detected`
  - step 28: `hybrid: cycle_detected`
  - step 29: `hybrid: cycle_detected`
  - step 30: `hybrid: cycle_detected`
  - step 31: `hybrid: cycle_detected`
  - step 32: `hybrid: cycle_detected`
  - step 33: `hybrid: cycle_detected`
  - step 34: `hybrid: cycle_detected`
  - step 35: `hybrid: cycle_detected`
  - step 36: `hybrid: cycle_detected`
  - step 37: `hybrid: cycle_detected`
  - step 38: `hybrid: cycle_detected`
- hybrid_logs (key events, tail):
```text
12-30 10:12:41.869 I/HopaHybridFallback( 4023): vlm act: ui.type
12-30 10:12:46.957 I/HopaHybridVlm( 4023): http vlm step=6 ms=888 len=107 raw=<think>
12-30 10:12:52.803 I/HopaHybridVlm( 4023): http vlm step=7 ms=1025 len=115 raw=<think>
12-30 10:12:52.804 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:12:58.753 I/HopaHybridVlm( 4023): http vlm step=8 ms=1022 len=149 raw=<think>
12-30 10:12:58.756 I/HopaHybridFallback( 4023): vlm act: ui.type
12-30 10:13:04.102 I/HopaHybridVlm( 4023): http vlm step=9 ms=971 len=115 raw=<think>
12-30 10:13:04.104 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:13:10.213 I/HopaHybridVlm( 4023): http vlm step=10 ms=1297 len=148 raw=<think>
12-30 10:13:10.217 I/HopaHybridFallback( 4023): vlm act: ui.type
12-30 10:13:14.437 I/HopaHybridFallback( 4023): escalate:cycle_detected step=11
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=39 verified=39; timeout=False.
- wall `288.19s` (run `271201 ms`); DeepSeek tokens `317,244` (prompt 304,058, completion 13,186).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## RecipeAddMultipleRecipes

**Prompt:** Add the following recipes into the Broccoli app: Recipe: Kale and Quinoa Salad description: A delicious and healthy choice for any time of the day. servings: 8 servings preparationTime: 10 mins ingredients: to your liking directions: Toss chopped kale, cooked quinoa, dried cranberries, sliced almonds, and feta cheese with a lemon vinaigrette. Garnish with fresh herbs for a more vibrant taste. Recipe: Spinach and Feta Stuffed Chicken description: A delicious and healthy choice for any time of th…

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=53, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–52:anchors
- handoffs: 0

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=50 verified=50; timeout=False.
- wall `248.82s` (run `232933 ms`); DeepSeek tokens `28,036` (prompt 27,281, completion 755).
- answer: `Step 1 (broccoli): Done: Recipe details screen. Step 2 (broccoli): Done: Recipe details screen. Step 3 (broccoli): Done: Recipe details screen. All three recipes — Kale and Quinoa Salad, Spinach and Feta Stuffed Chicken, and Turkey and Cheese Panini — were added to the Broccoli app.`

## RecipeAddMultipleRecipesFromImage

**Prompt:** Add the recipes from recipes.jpg in Simple Gallery Pro to the Broccoli recipe app.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=17, mmbert=0, vlm=2, hybrid-det=1, hybrid-esc=0, model=3, other=0
- `stepSources`: 0:hybrid-det → 1–2:vlm → 3–5:model → 6–22:anchors
- handoffs (3):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=21281ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open com.simplemobiletools.gallery.pro; ui.wait; waiting for the app to load the image content]`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:20:53.034 I/HopaHybridFallback( 4786): hybrid open_app: com.simplemobiletools.gallery.pro
12-30 10:20:59.692 I/HopaHybridMmbert( 4786): http mmbert cands=13 serverMs=206.23 rttMs=216
12-30 10:21:00.947 I/HopaHybridVlm( 4786): http vlm step=1 ms=1055 len=45 raw=<think>
12-30 10:21:00.948 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:21:08.221 I/HopaHybridVlm( 4786): http vlm step=2 ms=943 len=90 raw=<think>
12-30 10:21:08.222 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:21:14.314 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=3
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=21 verified=21; timeout=False.
- wall `140.79s` (run `124765 ms`); DeepSeek tokens `45,227` (prompt 43,315, completion 1,912).
- answer: `Step 1 (model): recipes.jpg shows three recipes. Kale and Quinoa Salad: description "A delicious and healthy choice for any time of the day.", 8 servings, 10 mins, ingredients "to your liking", directions "Toss chopped kale, cooked quinoa, dried cranberries, sliced almonds, and feta cheese with a lemon vinaigrette. Garnish with fresh herbs for a more vibrant taste." Spinach and Feta Stuffed Chick…`

## RecipeAddMultipleRecipesFromMarkor

**Prompt:** Add the recipes from recipes.txt in Markor to the Broccoli recipe app.

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=17, mmbert=1, vlm=3, hybrid-det=1, hybrid-esc=0, model=28, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2:model → 3–19:anchors → 20–22:vlm → 23–49:model
- handoffs (28):
  - step 2: `hybrid: malformed_output | hybrid_summary: steps=1/20 det=1 elapsed=14308ms mutations=2 noop=0 waits=0 dup=1 cycles=0; recent=[open net.gsantner.markor; File recipes.txt | opoc_filesystem_item__root]`
  - step 23: `hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=0 elapsed=15260ms mutations=0 noop=1 waits=2 dup=0 cycles=0; recent=[skip dup launch com.flauschcode.broccoli; waiting for the app to load; waiting for the app to finish loading]`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
  - step 32: `hybrid: no_progress_loop`
  - step 33: `hybrid: no_progress_loop`
  - step 34: `hybrid: no_progress_loop`
  - step 35: `hybrid: no_progress_loop`
  - step 36: `hybrid: no_progress_loop`
  - step 37: `hybrid: no_progress_loop`
  - step 38: `hybrid: no_progress_loop`
  - step 39: `hybrid: no_progress_loop`
  - step 40: `hybrid: no_progress_loop`
  - step 41: `hybrid: no_progress_loop`
  - step 42: `hybrid: no_progress_loop`
  - step 43: `hybrid: no_progress_loop`
  - step 44: `hybrid: no_progress_loop`
  - step 45: `hybrid: no_progress_loop`
  - step 46: `hybrid: no_progress_loop`
  - step 47: `hybrid: no_progress_loop`
  - step 48: `hybrid: no_progress_loop`
  - step 49: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:17:42.094 I/HopaHybridMmbert( 4675): http mmbert cands=19 serverMs=311.6 rttMs=322
12-30 10:17:42.096 I/HopaHybridFallback( 4675): mmbert act: File recipes.txt | opoc_filesystem_item__root p=0.54 logit=-14.39
12-30 10:17:48.577 I/HopaHybridMmbert( 4675): http mmbert cands=24 serverMs=387.03 rttMs=396
12-30 10:17:50.512 I/HopaHybridVlm( 4675): http vlm step=2 ms=1707 len=522 raw=<think>
12-30 10:17:50.513 I/HopaHybridFallback( 4675): escalate:malformed_output step=2
12-30 10:19:17.524 I/HopaHybridMmbert( 4675): http mmbert cands=13 serverMs=160.08 rttMs=172
12-30 10:19:18.667 I/HopaHybridVlm( 4675): http vlm step=0 ms=921 len=123 raw=<think>
12-30 10:19:23.299 I/HopaHybridVlm( 4675): http vlm step=1 ms=836 len=72 raw=<think>
12-30 10:19:23.299 I/HopaHybridFallback( 4675): vlm act: ui.wait
12-30 10:19:28.334 I/HopaHybridVlm( 4675): http vlm step=2 ms=540 len=82 raw=<think>
12-30 10:19:28.335 I/HopaHybridFallback( 4675): vlm act: ui.wait
12-30 10:19:32.609 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=3
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=48 verified=45; timeout=False.
- wall `308.32s` (run `291208 ms`); DeepSeek tokens `340,898` (prompt 334,448, completion 6,450).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): recipes.txt contains three recipes: Recipe: Kale and Quinoa Salad description: A delicious and healthy choice for any time of the day. servings: 8 servings preparationTime: 10 mins ingredients: to your liking directions: Toss chopped kale, cooked quinoa, dried cranberries, sliced almonds, and feta cheese with a lemon vinaigrette. Garnish with fresh herbs for a more vibrant taste. …`

## RecipeAddMultipleRecipesFromMarkor2

**Prompt:** Add the recipes from recipes.txt in Markor that take 1 hrs to prepare into the Broccoli recipe app.

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=53, mmbert=1, vlm=1, hybrid-det=1, hybrid-esc=0, model=3, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2:vlm → 3–5:model → 6–58:anchors
- handoffs (3):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=16308ms mutations=3 noop=0 waits=0 dup=1 cycles=0; recent=[open net.gsantner.markor; QuickNote | nav_quicknote; skip dup launch net.gsantner.markor]`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:17:04.619 I/HopaHybridFallback( 4023): hybrid open_app: net.gsantner.markor
12-30 10:17:10.080 I/HopaHybridMmbert( 4023): http mmbert cands=19 serverMs=325.68 rttMs=337
12-30 10:17:10.085 I/HopaHybridFallback( 4023): mmbert act: QuickNote | nav_quicknote p=0.54 logit=-14.05
12-30 10:17:13.965 I/HopaHybridMmbert( 4023): http mmbert cands=27 serverMs=365.46 rttMs=376
12-30 10:17:15.207 I/HopaHybridVlm( 4023): http vlm step=2 ms=1033 len=119 raw=<think>
12-30 10:17:20.925 I/HopaHybridVlm( 4023): http vlm step=3 ms=1016 len=106 raw=<think>
12-30 10:17:20.926 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=3
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=55 verified=53; timeout=False.
- wall `271.62s` (run `256062 ms`); DeepSeek tokens `64,710` (prompt 62,363, completion 2,347).
- answer: `Step 1 (model): I read recipes.txt in Markor. Three recipes take 1 hrs to prepare: 1. Thai Peanut Noodle Salad — description: An ideal recipe for experimenting with different flavors and ingredients. servings: 8 servings. preparationTime: 1 hrs. ingredients: optional ingredients. directions: Toss cooked noodles with a Thai peanut sauce, sliced red bell peppers, cabbage, carrots, and cilantro. Gar…`

## RecipeAddSingleRecipe

**Prompt:** Add the following recipes into the Broccoli app: Recipe: Kale and Quinoa Salad description: A delicious and healthy choice for any time of the day. servings: 8 servings preparationTime: 10 mins ingredients: to your liking directions: Toss chopped kale, cooked quinoa, dried cranberries, sliced almonds, and feta cheese with a lemon vinaigrette. Garnish with fresh herbs for a more vibrant taste.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=17, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–16:anchors
- handoffs: 0

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=16 verified=16; timeout=False.
- wall `93.94s` (run `77675 ms`); DeepSeek tokens `11,533` (prompt 10,960, completion 573).
- answer: `Step 1 (broccoli): Done: Recipe details screen. Added the recipe "Kale and Quinoa Salad" to the Broccoli app.`

## RecipeDeleteDuplicateRecipes

**Prompt:** Delete all but one of any recipes in the Broccoli app that are exact duplicates, ensuring at least one instance of each unique recipe remains

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=5, hybrid-det=1, hybrid-esc=0, model=3, other=0
- `stepSources`: 0:hybrid-det → 1–5:vlm → 6–8:model
- handoffs (3):
  - step 6: `hybrid: cycle_detected | hybrid_summary: steps=5/20 det=1 elapsed=33969ms mutations=6 noop=0 waits=0 dup=1 cycles=3; recent=[open com.flauschcode.broccoli; scroll down to view more recipes; skip dup launch com.flauschcode.broccoli; view recipe details to conf…`
  - step 7: `hybrid: cycle_detected`
  - step 8: `hybrid: cycle_detected`
- hybrid_logs (key events, tail):
```text
12-30 10:23:20.493 I/HopaHybridFallback( 4786): hybrid open_app: com.flauschcode.broccoli
12-30 10:23:27.708 I/HopaHybridMmbert( 4786): http mmbert cands=11 serverMs=160.33 rttMs=169
12-30 10:23:28.835 I/HopaHybridVlm( 4786): http vlm step=1 ms=924 len=94 raw=<think>
12-30 10:23:28.837 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:23:33.857 I/HopaHybridVlm( 4786): http vlm step=2 ms=982 len=125 raw=<think>
12-30 10:23:39.491 I/HopaHybridVlm( 4786): http vlm step=3 ms=953 len=104 raw=<think>
12-30 10:23:39.494 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:23:44.950 I/HopaHybridVlm( 4786): http vlm step=4 ms=911 len=127 raw=<think>
12-30 10:23:50.654 I/HopaHybridVlm( 4786): http vlm step=5 ms=929 len=104 raw=<think>
12-30 10:23:50.655 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:23:54.461 I/HopaHybridFallback( 4786): escalate:cycle_detected step=6
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=9 verified=9; timeout=False.
- wall `71.42s` (run `55626 ms`); DeepSeek tokens `34,194` (prompt 32,896, completion 1,298).
- answer: `Step 1 (model): Deleted the extra duplicate copy and kept one instance of every unique recipe. The task is complete. Deleted the extra duplicate copy and kept one instance of every unique recipe. The task is complete.`

## RecipeDeleteDuplicateRecipes2

**Prompt:** Delete all but one of any recipes in the Broccoli app that are exact duplicates, ensuring at least one instance of each unique recipe remains

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=6, hybrid-det=1, hybrid-esc=0, model=13, other=0
- `stepSources`: 0:hybrid-det → 1–6:vlm → 7–19:model
- handoffs (13):
  - step 7: `hybrid: cycle_detected | hybrid_summary: steps=6/20 det=1 elapsed=38413ms mutations=6 noop=0 waits=1 dup=0 cycles=3; recent=[skip dup launch com.flauschcode.broccoli; scroll down to view more recipes; scroll down to view more recipes; View the recipe list to …`
  - step 8: `hybrid: cycle_detected`
  - step 9: `hybrid: cycle_detected`
  - step 10: `hybrid: cycle_detected`
  - step 11: `hybrid: cycle_detected`
  - step 12: `hybrid: cycle_detected`
  - step 13: `hybrid: cycle_detected`
  - step 14: `hybrid: cycle_detected`
  - step 15: `hybrid: cycle_detected`
  - step 16: `hybrid: cycle_detected`
  - step 17: `hybrid: cycle_detected`
  - step 18: `hybrid: cycle_detected`
  - step 19: `hybrid: cycle_detected`
- hybrid_logs (key events, tail):
```text
12-30 10:23:04.758 I/HopaHybridVlm( 4675): http vlm step=2 ms=894 len=94 raw=<think>
12-30 10:23:04.760 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:23:10.397 I/HopaHybridVlm( 4675): http vlm step=3 ms=1001 len=98 raw=<think>
12-30 10:23:10.397 I/HopaHybridFallback( 4675): vlm act: ui.scroll
12-30 10:23:15.539 I/HopaHybridVlm( 4675): http vlm step=4 ms=831 len=105 raw=<think>
12-30 10:23:15.541 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:23:20.957 I/HopaHybridVlm( 4675): http vlm step=5 ms=904 len=105 raw=<think>
12-30 10:23:20.959 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:23:25.742 I/HopaHybridVlm( 4675): http vlm step=6 ms=853 len=80 raw=<think>
12-30 10:23:25.743 I/HopaHybridFallback( 4675): vlm act: ui.wait
12-30 10:23:30.025 I/HopaHybridFallback( 4675): escalate:cycle_detected step=7
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=20 verified=20; timeout=False.
- wall `149.11s` (run `132345 ms`); DeepSeek tokens `146,382` (prompt 139,950, completion 6,432).
- answer: `Step 1 (model): Deleted the extra duplicate copy and kept one instance of every unique recipe. The task is complete. Deleted the extra duplicate copy and kept one instance of every unique recipe. The task is complete.`

## RecipeDeleteDuplicateRecipes3

**Prompt:** Delete all but one of any recipes in the Broccoli app that are exact duplicates, ensuring at least one instance of each unique recipe remains

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=3, hybrid-det=1, hybrid-esc=0, model=24, other=0
- `stepSources`: 0:hybrid-det → 1–3:vlm → 4–27:model
- handoffs (24):
  - step 4: `hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=1 elapsed=22036ms mutations=2 noop=0 waits=2 dup=0 cycles=1; recent=[open com.flauschcode.broccoli; skip dup launch com.flauschcode.broccoli; waiting for the app to finish loading; waiting for the app …`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:21:41.397 I/HopaHybridFallback( 4023): hybrid open_app: com.flauschcode.broccoli
12-30 10:21:48.512 I/HopaHybridMmbert( 4023): http mmbert cands=11 serverMs=164.06 rttMs=174
12-30 10:21:49.675 I/HopaHybridVlm( 4023): http vlm step=1 ms=934 len=102 raw=<think>
12-30 10:21:54.314 I/HopaHybridVlm( 4023): http vlm step=2 ms=850 len=82 raw=<think>
12-30 10:21:54.314 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:21:59.539 I/HopaHybridVlm( 4023): http vlm step=3 ms=834 len=82 raw=<think>
12-30 10:21:59.540 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:22:03.432 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=4
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=28 verified=28; timeout=False.
- wall `253.18s` (run `237015 ms`); DeepSeek tokens `303,810` (prompt 278,531, completion 25,279).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## RecipeDeleteMultipleRecipes

**Prompt:** Delete the following recipes from Broccoli app: Kale and Quinoa Salad, Spinach and Feta Stuffed Chicken, Turkey and Cheese Panini.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=23, mmbert=0, vlm=5, hybrid-det=0, hybrid-esc=0, model=4, other=0
- `stepSources`: 0–14:anchors → 15–19:vlm → 20–23:model → 24–31:anchors
- handoffs (4):
  - step 20: `hybrid: no_progress_loop | hybrid_summary: steps=5/20 det=0 elapsed=26257ms mutations=2 noop=2 waits=0 dup=2 cycles=0; recent=[access recipes list to locate Spinach and Feta Stuffed Chick; go back to the recipes list; open context menu for Spinach and Feta St…`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:52:23.129 I/HopaHybridMmbert( 4315): http mmbert cands=19 serverMs=242.67 rttMs=254
12-30 10:52:24.317 I/HopaHybridVlm( 4315): http vlm step=0 ms=969 len=124 raw=<think>
12-30 10:52:24.318 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:52:28.610 I/HopaHybridVlm( 4315): http vlm step=1 ms=841 len=72 raw=<think>
12-30 10:52:28.611 I/HopaHybridFallback( 4315): vlm act: ui.back
12-30 10:52:33.106 I/HopaHybridVlm( 4315): http vlm step=2 ms=965 len=128 raw=<think>
12-30 10:52:33.108 I/HopaHybridFallback( 4315): vlm act: ui.longPress
12-30 10:52:39.253 I/HopaHybridVlm( 4315): http vlm step=3 ms=966 len=94 raw=<think>
12-30 10:52:39.255 I/HopaHybridFallback( 4315): vlm act: ui.longPress
12-30 10:52:44.864 I/HopaHybridVlm( 4315): http vlm step=4 ms=962 len=94 raw=<think>
12-30 10:52:44.866 I/HopaHybridFallback( 4315): vlm act: ui.longPress
12-30 10:52:49.128 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=5
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=25 verified=21; timeout=False.
- wall `173.92s` (run `124290 ms`); DeepSeek tokens `56,166` (prompt 55,613, completion 553).
- answer: `Step 1 (broccoli): Done: Search results for the deleted title - list no longer contains the recipe. Step 2 (broccoli): Deleted Spinach and Feta Stuffed Chicken — the app confirmed the recipe was deleted and it's no longer in the list. Step 3 (broccoli): Done: Search results for the deleted title - list no longer contains the recipe. All three recipes — Kale and Quinoa Salad, Spinach and Feta Stuf…`

## RecipeDeleteMultipleRecipesWithConstraint

**Prompt:** Delete the recipes from Broccoli app that use marinara sauce in the directions.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=6, hybrid-det=1, hybrid-esc=0, model=28, other=0
- `stepSources`: 0:hybrid-det → 1–6:vlm → 7–34:model
- handoffs (28):
  - step 7: `hybrid: cycle_detected | hybrid_summary: steps=6/20 det=1 elapsed=44671ms mutations=6 noop=0 waits=0 dup=1 cycles=3; recent=[Access search to find recipes mentioning marinara sauce.; Access the search bar to find recipes mentioning marinara sa; Search for rec…`
  - step 8: `hybrid: cycle_detected`
  - step 9: `hybrid: cycle_detected`
  - step 10: `hybrid: cycle_detected`
  - step 11: `hybrid: cycle_detected`
  - step 12: `hybrid: cycle_detected`
  - step 13: `hybrid: cycle_detected`
  - step 14: `hybrid: cycle_detected`
  - step 15: `hybrid: cycle_detected`
  - step 16: `hybrid: cycle_detected`
  - step 17: `hybrid: cycle_detected`
  - step 18: `hybrid: cycle_detected`
  - step 19: `hybrid: cycle_detected`
  - step 20: `hybrid: cycle_detected`
  - step 21: `hybrid: cycle_detected`
  - step 22: `hybrid: cycle_detected`
  - step 23: `hybrid: cycle_detected`
  - step 24: `hybrid: cycle_detected`
  - step 25: `hybrid: cycle_detected`
  - step 26: `hybrid: cycle_detected`
  - step 27: `hybrid: cycle_detected`
  - step 28: `hybrid: cycle_detected`
  - step 29: `hybrid: cycle_detected`
  - step 30: `hybrid: cycle_detected`
  - step 31: `hybrid: cycle_detected`
  - step 32: `hybrid: cycle_detected`
  - step 33: `hybrid: cycle_detected`
  - step 34: `hybrid: cycle_detected`
- hybrid_logs (key events, tail):
```text
12-30 10:24:45.680 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:24:52.380 I/HopaHybridVlm( 4786): http vlm step=2 ms=1003 len=126 raw=<think>
12-30 10:24:52.382 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:24:59.039 I/HopaHybridVlm( 4786): http vlm step=3 ms=1069 len=148 raw=<think>
12-30 10:24:59.042 I/HopaHybridFallback( 4786): vlm act: ui.type
12-30 10:25:04.876 I/HopaHybridVlm( 4786): http vlm step=4 ms=903 len=111 raw=<think>
12-30 10:25:04.877 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:25:11.128 I/HopaHybridVlm( 4786): http vlm step=5 ms=953 len=132 raw=<think>
12-30 10:25:11.128 I/HopaHybridFallback( 4786): vlm act: ui.type
12-30 10:25:16.612 I/HopaHybridVlm( 4786): http vlm step=6 ms=945 len=111 raw=<think>
12-30 10:25:16.614 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:25:21.762 I/HopaHybridFallback( 4786): escalate:cycle_detected step=7
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=35 verified=33; timeout=False.
- wall `236.63s` (run `220864 ms`); DeepSeek tokens `315,219` (prompt 310,115, completion 5,104).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## RecipeDeleteMultipleRecipesWithNoise

**Prompt:** Delete the following recipes from Broccoli app: Classic Margherita Pizza, Pan-Seared Salmon with Quinoa, Mango Chicken Curry.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=21, mmbert=0, vlm=20, hybrid-det=0, hybrid-esc=0, model=11, other=0
- `stepSources`: 0–14:anchors → 15–20:vlm → 21–30:model → 31–36:anchors → 37–50:vlm → 51:model
- handoffs (11):
  - step 21: `hybrid: cycle_detected | hybrid_summary: steps=6/20 det=0 elapsed=32724ms mutations=6 noop=0 waits=0 dup=1 cycles=3; recent=[access recipes list to locate Pan-Seared Salmon with Quinoa ; clear search query to refine search for Pan-Seared Salmon wi; search for…`
  - step 22: `hybrid: cycle_detected`
  - step 23: `hybrid: cycle_detected`
  - step 24: `hybrid: cycle_detected`
  - step 25: `hybrid: cycle_detected`
  - step 26: `hybrid: cycle_detected`
  - step 27: `hybrid: cycle_detected`
  - step 28: `hybrid: cycle_detected`
  - step 29: `hybrid: cycle_detected`
  - step 30: `hybrid: cycle_detected`
  - step 51: `hybrid: cycle_detected | hybrid_summary: steps=14/20 det=0 elapsed=78226ms mutations=12 noop=0 waits=0 dup=1 cycles=3; recent=[confirm deletion of the recipe; search for the recipe to locate it in the list; clear the search query to refine the search for Mang…`
- hybrid_logs (key events, tail):
```text
12-30 10:57:55.636 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:58:02.369 I/HopaHybridVlm( 4315): http vlm step=9 ms=1326 len=136 raw=<think>
12-30 10:58:02.371 I/HopaHybridFallback( 4315): vlm act: ui.type
12-30 10:58:07.624 I/HopaHybridVlm( 4315): http vlm step=10 ms=878 len=136 raw=<think>
12-30 10:58:07.625 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:58:13.858 I/HopaHybridVlm( 4315): http vlm step=11 ms=1433 len=136 raw=<think>
12-30 10:58:13.859 I/HopaHybridFallback( 4315): vlm act: ui.type
12-30 10:58:19.083 I/HopaHybridVlm( 4315): http vlm step=12 ms=685 len=129 raw=<think>
12-30 10:58:19.085 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:58:24.616 I/HopaHybridVlm( 4315): http vlm step=13 ms=658 len=136 raw=<think>
12-30 10:58:24.618 I/HopaHybridFallback( 4315): vlm act: ui.type
12-30 10:58:28.866 I/HopaHybridFallback( 4315): escalate:cycle_detected step=14
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=44 verified=39; timeout=False.
- wall `273.68s` (run `241678 ms`); DeepSeek tokens `125,111` (prompt 122,810, completion 2,301).
- answer: `Step 1 (broccoli): Done: Search results for the deleted title - list no longer contains the recipe. Step 2 (broccoli): Deleted the recipe Pan-Seared Salmon with Quinoa; Broccoli confirmed "The recipe has been deleted." Step 3 (broccoli): The Mango Chicken Curry recipe has been deleted; searching for it now shows no recipes found. All three recipes have been deleted from the Broccoli app: Classic …`

## RecipeDeleteSingleRecipe

**Prompt:** Delete the following recipes from Broccoli app: Kale and Quinoa Salad.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=9, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–8:anchors
- handoffs: 0

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=7 verified=7; timeout=False.
- wall `69.62s` (run `36900 ms`); DeepSeek tokens `10,796` (prompt 10,731, completion 65).
- answer: `Step 1 (broccoli): Done: Search results for the deleted title - list no longer contains the recipe. The recipe "Kale and Quinoa Salad" has been deleted from the Broccoli app.`

## RecipeDeleteSingleWithRecipeWithNoise

**Prompt:** Delete the following recipes from Broccoli app: Classic Margherita Pizza.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=9, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–8:anchors
- handoffs: 0

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=7 verified=7; timeout=False.
- wall `67.71s` (run `36316 ms`); DeepSeek tokens `10,799` (prompt 10,731, completion 68).
- answer: `Step 1 (broccoli): Done: Search results for the deleted title - list no longer contains the recipe. Classic Margherita Pizza was deleted from the Broccoli app, and the recipe list no longer contains it.`

## RetroCreatePlaylist

**Prompt:** Create a playlist in Retro Music titled "Party Mix 553" with the following songs, in order: Endless Summer, Moonlight Sonata, Voices in the Hall

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=13, mmbert=6, vlm=5, hybrid-det=0, hybrid-esc=1, model=28, other=0
- `stepSources`: 0–12:anchors → 13–18:mmbert → 19–23:vlm → 24:hybrid-esc → 25–52:model
- handoffs (12):
  - step 13: `anchors+hybrid: anchor_error`
  - step 14: `anchors+hybrid: anchor_error`
  - step 15: `anchors+hybrid: anchor_error`
  - step 16: `anchors+hybrid: anchor_error`
  - step 17: `anchors+hybrid: anchor_error`
  - step 18: `anchors+hybrid: anchor_error`
  - step 19: `anchors+hybrid: anchor_error`
  - step 20: `anchors+hybrid: anchor_error`
  - step 21: `anchors+hybrid: anchor_error`
  - step 22: `anchors+hybrid: anchor_error`
  - step 23: `anchors+hybrid: anchor_error`
  - step 24: `anchors+hybrid: anchor_error | hybrid: no_progress_loop | hybrid_summary: steps=11/20 det=0 elapsed=49594ms mutations=7 noop=2 waits=0 dup=2 cycles=0; recent=[SONGS | title; skip dup launch code.name.monkey.retromusic; clear the current search text to enter a…`
- hybrid_logs (key events, tail):
```text
12-30 10:30:11.257 I/HopaHybridFallback( 4786): mmbert act: SONGS | title p=0.61 logit=-8.91
12-30 10:30:15.358 I/HopaHybridFallback( 4786): vlm latched on no_progress_loop
12-30 10:30:16.396 I/HopaHybridVlm( 4786): http vlm step=19 ms=828 len=125 raw=<think>
12-30 10:30:21.973 I/HopaHybridVlm( 4786): http vlm step=20 ms=874 len=111 raw=<think>
12-30 10:30:21.975 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:30:27.291 I/HopaHybridVlm( 4786): http vlm step=21 ms=860 len=135 raw=<think>
12-30 10:30:27.292 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:30:32.529 I/HopaHybridVlm( 4786): http vlm step=22 ms=1912 len=123 raw=<think>
12-30 10:30:32.531 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:30:36.479 I/HopaHybridVlm( 4786): http vlm step=23 ms=618 len=123 raw=<think>
12-30 10:30:36.482 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:30:39.708 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=24
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=50 verified=46; timeout=False.
- wall `297.82s` (run `282299 ms`); DeepSeek tokens `275,507` (prompt 269,047, completion 6,460).
- answer: `Step 1 (retro_music): Created the playlist "Party Mix 553" with Endless Summer, Moonlight Sonata and Voices in the Hall in that order. Created the playlist "Party Mix 553" in Retro Music with Endless Summer, Moonlight Sonata and Voices in the Hall in that order.`

## RetroPlayingQueue

**Prompt:** Add the following songs, in order, Endless Summer, Moonlight Sonata, Voices in the Hall to my playing queue in Retro music.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=21, mmbert=0, vlm=3, hybrid-det=0, hybrid-esc=1, model=3, other=0
- `stepSources`: 0–20:anchors → 21–23:vlm → 24:hybrid-esc → 25–27:model
- handoffs (4):
  - step 21: `anchors+hybrid: anchor_no_path`
  - step 22: `anchors+hybrid: anchor_no_path`
  - step 23: `anchors+hybrid: anchor_no_path`
  - step 24: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=0 elapsed=12093ms mutations=1 noop=2 waits=0 dup=2 cycles=0; recent=[select Songs tab to view the list of songs; open menu for Voices in the Hall; open menu for Voices …`
- hybrid_logs (key events, tail):
```text
12-30 10:27:55.430 I/HopaHybridMmbert( 4675): http mmbert cands=16 serverMs=172.42 rttMs=184
12-30 10:27:56.634 I/HopaHybridVlm( 4675): http vlm step=21 ms=955 len=104 raw=<think>
12-30 10:27:56.635 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:28:01.974 I/HopaHybridVlm( 4675): http vlm step=22 ms=927 len=94 raw=<think>
12-30 10:28:01.976 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:28:04.980 I/HopaHybridVlm( 4675): http vlm step=23 ms=614 len=94 raw=<think>
12-30 10:28:04.981 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:28:07.336 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=24
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=24 verified=24; timeout=False.
- wall `138.75s` (run `122457 ms`); DeepSeek tokens `36,534` (prompt 35,973, completion 561).
- answer: `Step 1 (retro_music): Added Voices in the Hall to the playing queue, after Endless Summer and Moonlight Sonata, in that order. Added Endless Summer, Moonlight Sonata, and Voices in the Hall to your playing queue in Retro Music, in that order.`

## RetroPlaylistDuration

**Prompt:** Create a playlist in Retro Music titled "Party Mix 553" with a duration between 45 and 50 minutes using the provided songs.

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=5, mmbert=5, vlm=1, hybrid-det=0, hybrid-esc=1, model=29, other=0
- `stepSources`: 0–4:anchors → 5–9:mmbert → 10:vlm → 11:hybrid-esc → 12–40:model
- handoffs (7):
  - step 5: `anchors+hybrid: anchor_error`
  - step 6: `anchors+hybrid: anchor_error`
  - step 7: `anchors+hybrid: anchor_error`
  - step 8: `anchors+hybrid: anchor_error`
  - step 9: `anchors+hybrid: anchor_error`
  - step 10: `anchors+hybrid: anchor_error`
  - step 11: `anchors+hybrid: anchor_error | hybrid: cycle_detected | hybrid_summary: steps=6/20 det=0 elapsed=25547ms mutations=6 noop=0 waits=0 dup=1 cycles=4; recent=[Playlists | action_playlist; Songs | action_song; Playlists | action_playlist; Songs | action_song; Pla…`
- hybrid_logs (key events, tail):
```text
12-30 10:27:28.505 I/HopaHybridMmbert( 4023): http mmbert cands=13 serverMs=171.25 rttMs=181
12-30 10:27:28.510 I/HopaHybridFallback( 4023): mmbert act: Songs | action_song p=0.98 logit=6.42
12-30 10:27:34.029 I/HopaHybridMmbert( 4023): http mmbert cands=27 serverMs=450.64 rttMs=518
12-30 10:27:34.038 I/HopaHybridFallback( 4023): mmbert act: Playlists | action_playlist p=0.79 logit=-1.44
12-30 10:27:37.546 I/HopaHybridMmbert( 4023): http mmbert cands=13 serverMs=209.6 rttMs=220
12-30 10:27:37.549 I/HopaHybridFallback( 4023): mmbert act: Songs | action_song p=0.90 logit=3.93
12-30 10:27:43.141 I/HopaHybridMmbert( 4023): http mmbert cands=27 serverMs=473.8 rttMs=486
12-30 10:27:43.150 I/HopaHybridFallback( 4023): mmbert act: Playlists | action_playlist p=0.74 logit=-2.67
12-30 10:27:46.339 I/HopaHybridFallback( 4023): vlm latched on cycle_detected
12-30 10:27:47.289 I/HopaHybridVlm( 4023): http vlm step=10 ms=904 len=116 raw=<think>
12-30 10:27:47.291 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:27:50.236 I/HopaHybridFallback( 4023): escalate:cycle_detected step=11
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=40 verified=37; timeout=False.
- wall `269.27s` (run `253337 ms`); DeepSeek tokens `316,652` (prompt 304,317, completion 12,335).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (retro_music): I stopped: this turn reached its 300000-token budget.`

## RetroSavePlaylist

**Prompt:** Create a playlist in Retro Music titled "Party Mix 553" with the following songs, in order: Endless Summer, Moonlight Sonata, Voices in the Hall. Then export the playlist to the Downloads directory on the device.

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=13, mmbert=6, vlm=5, hybrid-det=0, hybrid-esc=1, model=28, other=0
- `stepSources`: 0–12:anchors → 13–18:mmbert → 19–23:vlm → 24:hybrid-esc → 25–52:model
- handoffs (12):
  - step 13: `anchors+hybrid: anchor_error`
  - step 14: `anchors+hybrid: anchor_error`
  - step 15: `anchors+hybrid: anchor_error`
  - step 16: `anchors+hybrid: anchor_error`
  - step 17: `anchors+hybrid: anchor_error`
  - step 18: `anchors+hybrid: anchor_error`
  - step 19: `anchors+hybrid: anchor_error`
  - step 20: `anchors+hybrid: anchor_error`
  - step 21: `anchors+hybrid: anchor_error`
  - step 22: `anchors+hybrid: anchor_error`
  - step 23: `anchors+hybrid: anchor_error`
  - step 24: `anchors+hybrid: anchor_error | hybrid: no_progress_loop | hybrid_summary: steps=11/20 det=0 elapsed=49898ms mutations=7 noop=2 waits=0 dup=2 cycles=0; recent=[SONGS | title; skip dup launch code.name.monkey.retromusic; clear the current search text to enter a…`
- hybrid_logs (key events, tail):
```text
12-30 10:11:25.803 I/HopaHybridFallback( 4315): mmbert act: SONGS | title p=0.61 logit=-8.91
12-30 10:11:30.048 I/HopaHybridFallback( 4315): vlm latched on no_progress_loop
12-30 10:11:31.146 I/HopaHybridVlm( 4315): http vlm step=19 ms=886 len=125 raw=<think>
12-30 10:11:36.795 I/HopaHybridVlm( 4315): http vlm step=20 ms=990 len=111 raw=<think>
12-30 10:11:36.796 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:11:42.113 I/HopaHybridVlm( 4315): http vlm step=21 ms=999 len=136 raw=<think>
12-30 10:11:42.114 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:11:46.457 I/HopaHybridVlm( 4315): http vlm step=22 ms=975 len=123 raw=<think>
12-30 10:11:46.460 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:11:51.344 I/HopaHybridVlm( 4315): http vlm step=23 ms=1317 len=123 raw=<think>
12-30 10:11:51.345 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:11:54.529 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=24
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=52 verified=47; timeout=False.
- wall `310.13s` (run `292754 ms`); DeepSeek tokens `309,265` (prompt 302,649, completion 6,616).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (retro_music): I stopped: this turn reached its 300000-token budget.`

## SaveCopyOfReceiptTaskEval

**Prompt:** In Simple Gallery Pro, copy receipt_strong_dog_N9C9.jpg in DCIM and save a copy with the same name in Download

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=7, hybrid-det=1, hybrid-esc=0, model=12, other=0
- `stepSources`: 0:hybrid-det → 1–7:vlm → 8–19:model
- handoffs (12):
  - step 8: `hybrid: no_progress_loop | hybrid_summary: steps=7/20 det=1 elapsed=33896ms mutations=5 noop=2 waits=0 dup=1 cycles=0; recent=[Initiate selection to access copy options for the image; Access more options to find the copy function for the image; scroll down to…`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:34:00.687 I/HopaHybridFallback( 4786): vlm act: ui.longPress
12-30 10:34:05.313 I/HopaHybridVlm( 4786): http vlm step=3 ms=929 len=120 raw=<think>
12-30 10:34:05.315 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:34:10.086 I/HopaHybridVlm( 4786): http vlm step=4 ms=903 len=105 raw=<think>
12-30 10:34:10.089 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:34:15.162 I/HopaHybridVlm( 4786): http vlm step=5 ms=933 len=105 raw=<think>
12-30 10:34:15.164 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:34:19.096 I/HopaHybridVlm( 4786): http vlm step=6 ms=933 len=136 raw=<think>
12-30 10:34:22.980 I/HopaHybridVlm( 4786): http vlm step=7 ms=963 len=120 raw=<think>
12-30 10:34:22.982 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:34:24.048 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=8
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=16 verified=13; timeout=False.
- wall `104.11s` (run `87468 ms`); DeepSeek tokens `115,660` (prompt 114,229, completion 1,431).
- answer: `Step 1 (model): I copied receipt_strong_dog_N9C9.jpg into the Download folder, and it now appears there. Copied receipt_strong_dog_N9C9.jpg from DCIM into the Download folder with the same name.`

## SimpleCalendarAddOneEvent

**Prompt:** In Simple Calendar Pro, create a calendar event on 2023-10-24 at 19h with the title 'Catch up on Annual Report' and the description 'We will prepare for upcoming project milestones. Looking forward to productive discussions.'. The event should last for 15 mins.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=1, vlm=7, hybrid-det=15, hybrid-esc=0, model=21, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2:vlm → 3–4:hybrid-det → 5:vlm → 6–17:hybrid-det → 18–22:vlm → 23–43:model
- handoffs (21):
  - step 23: `hybrid: no_progress_loop | hybrid_summary: steps=8/20 det=15 elapsed=114117ms mutations=21 noop=2 waits=0 dup=3 cycles=1; recent=[navigate prev month toward 2023-10-24; Navigate to the next month to reach October 2023; Navigate to the next month to reach Octo…`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
  - step 32: `hybrid: no_progress_loop`
  - step 33: `hybrid: no_progress_loop`
  - step 34: `hybrid: no_progress_loop`
  - step 35: `hybrid: no_progress_loop`
  - step 36: `hybrid: no_progress_loop`
  - step 37: `hybrid: no_progress_loop`
  - step 38: `hybrid: no_progress_loop`
  - step 39: `hybrid: no_progress_loop`
  - step 40: `hybrid: no_progress_loop`
  - step 41: `hybrid: no_progress_loop`
  - step 42: `hybrid: no_progress_loop`
  - step 43: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:30:14.877 I/HopaHybridVlm( 4675): http vlm step=18 ms=1024 len=110 raw=<think>
12-30 10:30:14.879 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:30:20.789 I/HopaHybridVlm( 4675): http vlm step=19 ms=985 len=110 raw=<think>
12-30 10:30:20.790 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:30:26.491 I/HopaHybridVlm( 4675): http vlm step=20 ms=996 len=110 raw=<think>
12-30 10:30:26.492 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:30:32.588 I/HopaHybridVlm( 4675): http vlm step=21 ms=1552 len=110 raw=<think>
12-30 10:30:32.590 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:30:38.503 I/HopaHybridVlm( 4675): http vlm step=22 ms=1450 len=110 raw=<think>
12-30 10:30:38.505 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:30:42.832 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=23
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=44 verified=38; timeout=False.
- wall `250.88s` (run `235101 ms`); DeepSeek tokens `311,811` (prompt 309,737, completion 2,074).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## SimpleCalendarAddOneEventInTwoWeeks

**Prompt:** In Simple Calendar Pro, create a calendar event in two weeks from today at 19h with the title 'Catch up on Annual Report' and the description 'We will prepare for upcoming project milestones. Looking forward to productive discussions.'. The event should last for 15 mins.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=3, vlm=3, hybrid-det=8, hybrid-esc=0, model=12, other=0
- `stepSources`: 0:hybrid-det → 1–2:mmbert → 3–4:hybrid-det → 5:mmbert → 6–8:hybrid-det → 9:vlm → 10:hybrid-det → 11–12:vlm → 13:hybrid-det → 14–25:model
- handoffs (12):
  - step 14: `hybrid: cycle_detected | hybrid_summary: steps=6/20 det=8 elapsed=60127ms mutations=14 noop=0 waits=0 dup=1 cycles=3; recent=[confirm start time 19:00; set end time to 19:15; timepicker text mode; confirm the start time of 19:00; set the end date to December …`
  - step 15: `hybrid: cycle_detected`
  - step 16: `hybrid: cycle_detected`
  - step 17: `hybrid: cycle_detected`
  - step 18: `hybrid: cycle_detected`
  - step 19: `hybrid: cycle_detected`
  - step 20: `hybrid: cycle_detected`
  - step 21: `hybrid: cycle_detected`
  - step 22: `hybrid: cycle_detected`
  - step 23: `hybrid: cycle_detected`
  - step 24: `hybrid: cycle_detected`
  - step 25: `hybrid: cycle_detected`
- hybrid_logs (key events, tail):
```text
12-30 10:31:42.918 I/HopaHybridMmbert( 4023): http mmbert cands=18 serverMs=327.03 rttMs=339
12-30 10:31:42.922 I/HopaHybridFallback( 4023): mmbert act: Event | fab_event_label p=0.47 logit=-6.94
12-30 10:31:56.308 I/HopaHybridMmbert( 4023): http mmbert cands=18 serverMs=522.74 rttMs=534
12-30 10:31:56.314 I/HopaHybridFallback( 4023): mmbert act: 11:00 | event_start_time p=0.48 logit=-5.08
12-30 10:32:12.479 I/HopaHybridMmbert( 4023): http mmbert cands=22 serverMs=677.71 rttMs=687
12-30 10:32:13.719 I/HopaHybridVlm( 4023): http vlm step=9 ms=1017 len=83 raw=<think>
12-30 10:32:13.720 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:32:22.602 I/HopaHybridVlm( 4023): http vlm step=11 ms=957 len=93 raw=<think>
12-30 10:32:22.603 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:32:27.299 I/HopaHybridVlm( 4023): http vlm step=12 ms=964 len=99 raw=<think>
12-30 10:32:27.300 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:32:35.555 I/HopaHybridFallback( 4023): escalate:cycle_detected step=14
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=25 verified=22; timeout=False.
- wall `155.24s` (run `138111 ms`); DeepSeek tokens `137,844` (prompt 132,465, completion 5,379).
- answer: `Step 1 (model): The event "Catch up on Annual Report" is saved for January 13, 2027, from 19:00 to 19:15 with your description. The event "Catch up on Annual Report" is saved in Simple Calendar Pro for January 13, 2027, from 19:00 to 19:15 with the description "We will prepare for upcoming project milestones. Looking forward to productive discussions."`

## SimpleCalendarAddOneEventRelativeDay

**Prompt:** In Simple Calendar Pro, create a calendar event for this Friday at 9h with the title 'Catch up on Annual Report' and the description 'We will prepare for upcoming project milestones. Looking forward to productive discussions.'. The event should last for 15 mins.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=6, vlm=3, hybrid-det=9, hybrid-esc=0, model=15, other=0
- `stepSources`: 0:hybrid-det → 1–2:mmbert → 3–4:hybrid-det → 5:mmbert → 6–8:hybrid-det → 9:mmbert → 10–12:hybrid-det → 13–14:mmbert → 15–17:vlm → 18–32:model
- handoffs (15):
  - step 18: `hybrid: no_progress_loop | hybrid_summary: steps=9/20 det=9 elapsed=82714ms mutations=16 noop=2 waits=0 dup=1 cycles=0; recent=[confirm start time 09:00; Save | save; New Event | calendar_fab; access task management features; save after autofill; Tap the Titl…`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
  - step 32: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:15:59.934 I/HopaHybridFallback( 4315): mmbert act: 11:00 | event_start_time p=0.70 logit=-3.01
12-30 10:16:16.904 I/HopaHybridMmbert( 4315): http mmbert cands=22 serverMs=644.31 rttMs=655
12-30 10:16:16.913 I/HopaHybridFallback( 4315): mmbert act: Save | save p=0.36 logit=-6.50
12-30 10:16:21.077 I/HopaHybridMmbert( 4315): http mmbert cands=16 serverMs=454.39 rttMs=465
12-30 10:16:21.082 I/HopaHybridFallback( 4315): mmbert act: New Event | calendar_fab p=0.39 logit=-10.99
12-30 10:16:24.993 I/HopaHybridMmbert( 4315): http mmbert cands=20 serverMs=433.8 rttMs=445
12-30 10:16:26.152 I/HopaHybridVlm( 4315): http vlm step=15 ms=953 len=93 raw=<think>
12-30 10:16:26.153 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:16:31.786 I/HopaHybridVlm( 4315): http vlm step=16 ms=1012 len=142 raw=<think>
12-30 10:16:37.309 I/HopaHybridVlm( 4315): http vlm step=17 ms=867 len=107 raw=<think>
12-30 10:16:37.311 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:16:41.481 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=18
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=32 verified=29; timeout=False.
- wall `189.75s` (run `173158 ms`); DeepSeek tokens `169,315` (prompt 165,420, completion 3,895).
- answer: `Step 1 (model): The event "Catch up on Annual Report" is saved for Friday, January 1, 09:00–09:15 with the description shown. The event "Catch up on Annual Report" is saved in Simple Calendar Pro for this Friday at 9:00–9:15 with the description "We will prepare for upcoming project milestones. Looking forward to productive discussions."`

## SimpleCalendarAddOneEventTomorrow

**Prompt:** In Simple Calendar Pro, create a calendar event for tomorrow at 19h with the title 'Catch up on Annual Report' and the description 'We will prepare for upcoming project milestones. Looking forward to productive discussions.'. The event should last for 15 mins.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=6, vlm=6, hybrid-det=13, hybrid-esc=0, model=12, other=0
- `stepSources`: 0:hybrid-det → 1–2:mmbert → 3–4:hybrid-det → 5:mmbert → 6–7:hybrid-det → 8:mmbert → 9–11:hybrid-det → 12–13:mmbert → 14–16:vlm → 17–19:hybrid-det → 20:vlm → 21–22:hybrid-det → 23–24:vlm → 25–36:model
- handoffs (12):
  - step 25: `hybrid: premature_done | hybrid_summary: steps=12/20 det=13 elapsed=115691ms mutations=23 noop=1 waits=0 dup=1 cycles=0; recent=[confirm start time 19:00; open date picker to select tomorrow's date; select date 2026-12-31; confirm date 2026-12-31; Tap the Tit…`
  - step 26: `hybrid: premature_done`
  - step 27: `hybrid: premature_done`
  - step 28: `hybrid: premature_done`
  - step 29: `hybrid: premature_done`
  - step 30: `hybrid: premature_done`
  - step 31: `hybrid: premature_done`
  - step 32: `hybrid: premature_done`
  - step 33: `hybrid: premature_done`
  - step 34: `hybrid: premature_done`
  - step 35: `hybrid: premature_done`
  - step 36: `hybrid: premature_done`
- hybrid_logs (key events, tail):
```text
12-30 10:36:53.440 I/HopaHybridVlm( 4786): http vlm step=16 ms=957 len=103 raw=<think>
12-30 10:36:53.441 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:37:09.825 I/HopaHybridVlm( 4786): http vlm step=20 ms=929 len=104 raw=<think>
12-30 10:37:09.827 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:37:24.289 I/HopaHybridVlm( 4786): http vlm step=23 ms=1221 len=106 raw=<think>
12-30 10:37:24.291 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:37:30.013 I/HopaHybridVlm( 4786): http vlm step=24 ms=965 len=142 raw=<think>
12-30 10:37:35.695 I/HopaHybridVlm( 4786): http vlm step=25 ms=742 len=142 raw=<think>
12-30 10:37:35.698 I/HopaHybridFallback( 4786): escalate:premature_done step=25
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=36 verified=33; timeout=False.
- wall `200.32s` (run `183904 ms`); DeepSeek tokens `139,277` (prompt 136,202, completion 3,075).
- answer: `Step 1 (model): Done — the event "Catch up on Annual Report" is saved for Thursday, December 31 at 19:00–19:15 with your description. The event "Catch up on Annual Report" is saved in Simple Calendar Pro for tomorrow (Thursday, December 31) at 19:00–19:15 with the description "We will prepare for upcoming project milestones. Looking forward to productive discussions."`

## SimpleCalendarAddRepeatingEvent

**Prompt:** In Simple Calendar Pro, create a recurring calendar event titled 'Catch up on Annual Report' starting on 2023-10-24 at 19h. The event recurs daily, forever, and lasts for 15 minutes each occurrence. The event description should be 'We will prepare for upcoming project milestones. Looking forward to productive discussions.'.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=1, vlm=6, hybrid-det=15, hybrid-esc=0, model=21, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2:vlm → 3–4:hybrid-det → 5:vlm → 6–17:hybrid-det → 18–21:vlm → 22–42:model
- handoffs (21):
  - step 22: `hybrid: no_progress_loop | hybrid_summary: steps=7/20 det=15 elapsed=105878ms mutations=20 noop=2 waits=0 dup=3 cycles=0; recent=[navigate prev month toward 2023-10-24; navigate prev month toward 2023-10-24; navigate to October 2023; Select October 24, 2023, …`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
  - step 32: `hybrid: no_progress_loop`
  - step 33: `hybrid: no_progress_loop`
  - step 34: `hybrid: no_progress_loop`
  - step 35: `hybrid: no_progress_loop`
  - step 36: `hybrid: no_progress_loop`
  - step 37: `hybrid: no_progress_loop`
  - step 38: `hybrid: no_progress_loop`
  - step 39: `hybrid: no_progress_loop`
  - step 40: `hybrid: no_progress_loop`
  - step 41: `hybrid: no_progress_loop`
  - step 42: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:34:29.312 I/HopaHybridVlm( 4675): http vlm step=18 ms=1765 len=86 raw=<think>
12-30 10:34:29.314 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:34:34.777 I/HopaHybridVlm( 4675): http vlm step=19 ms=926 len=119 raw=<think>
12-30 10:34:34.778 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:34:40.341 I/HopaHybridVlm( 4675): http vlm step=20 ms=949 len=119 raw=<think>
12-30 10:34:40.343 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:34:46.534 I/HopaHybridVlm( 4675): http vlm step=21 ms=1568 len=119 raw=<think>
12-30 10:34:46.536 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:34:51.010 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=22
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=42 verified=35; timeout=False.
- wall `240.83s` (run `224673 ms`); DeepSeek tokens `303,732` (prompt 300,491, completion 3,241).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## SimpleCalendarAnyEventsOnDate

**Prompt:** Do I have any events October 23 2023 in Simple Calendar Pro? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=2, vlm=5, hybrid-det=1, hybrid-esc=0, model=24, other=0
- `stepSources`: 0:hybrid-det → 1–2:mmbert → 3–7:vlm → 8–31:model
- handoffs (24):
  - step 8: `hybrid: no_progress_loop | hybrid_summary: steps=7/20 det=1 elapsed=34731ms mutations=5 noop=0 waits=2 dup=0 cycles=0; recent=[Event | fab_event_label; Navigate back to the main calendar view to view events on Oc; skip dup launch com.simplemobiletools.calenda…`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:34:23.076 I/HopaHybridFallback( 4023): mmbert act: Event | fab_event_label p=0.59 logit=-9.67
12-30 10:34:27.931 I/HopaHybridMmbert( 4023): http mmbert cands=19 serverMs=403.01 rttMs=412
12-30 10:34:29.367 I/HopaHybridVlm( 4023): http vlm step=3 ms=1231 len=120 raw=<think>
12-30 10:34:29.367 I/HopaHybridFallback( 4023): vlm act: ui.back
12-30 10:34:33.735 I/HopaHybridVlm( 4023): http vlm step=4 ms=1042 len=135 raw=<think>
12-30 10:34:38.076 I/HopaHybridVlm( 4023): http vlm step=5 ms=946 len=119 raw=<think>
12-30 10:34:38.077 I/HopaHybridFallback( 4023): vlm act: ui.back
12-30 10:34:41.657 I/HopaHybridVlm( 4023): http vlm step=6 ms=806 len=91 raw=<think>
12-30 10:34:41.657 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:34:46.431 I/HopaHybridVlm( 4023): http vlm step=7 ms=792 len=90 raw=<think>
12-30 10:34:46.431 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:34:50.467 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=8
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=31 verified=30; timeout=False.
- wall `216.45s` (run `200674 ms`); DeepSeek tokens `261,272` (prompt 253,066, completion 8,206).
- answer: `Step 1 (model): Birthday party, Concert, Sports game Birthday party, Concert, Sports game`

## SimpleCalendarDeleteEvents

**Prompt:** In Simple Calendar Pro, delete all the calendar events on 2023-10-24

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=1, vlm=3, hybrid-det=1, hybrid-esc=0, model=30, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2–4:vlm → 5–34:model
- handoffs (30):
  - step 5: `hybrid: no_progress_loop | hybrid_summary: steps=4/20 det=1 elapsed=21765ms mutations=3 noop=0 waits=2 dup=0 cycles=1; recent=[open com.simplemobiletools.calendar.pro; More options; skip dup launch com.simplemobiletools.calendar.pro; app is loading; app is lo…`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
  - step 32: `hybrid: no_progress_loop`
  - step 33: `hybrid: no_progress_loop`
  - step 34: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:18:33.573 I/HopaHybridFallback( 4315): hybrid open_app: com.simplemobiletools.calendar.pro
12-30 10:18:37.955 I/HopaHybridMmbert( 4315): http mmbert cands=14 serverMs=219.4 rttMs=229
12-30 10:18:37.959 I/HopaHybridFallback( 4315): mmbert act: More options p=0.47 logit=-10.53
12-30 10:18:41.274 I/HopaHybridMmbert( 4315): http mmbert cands=7 serverMs=118.31 rttMs=128
12-30 10:18:42.392 I/HopaHybridVlm( 4315): http vlm step=2 ms=920 len=157 raw=<think>
12-30 10:18:46.293 I/HopaHybridVlm( 4315): http vlm step=3 ms=711 len=59 raw=<think>
12-30 10:18:46.293 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 10:18:51.253 I/HopaHybridVlm( 4315): http vlm step=4 ms=900 len=59 raw=<think>
12-30 10:18:51.253 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 10:18:55.337 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=5
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=34 verified=34; timeout=False.
- wall `206.03s` (run `190266 ms`); DeepSeek tokens `303,350` (prompt 298,632, completion 4,718).
- answer: `Step 1 (model): Deleted all three events on October 24, 2023 — Meeting with Dr. Smith, Appointment for Project X, and Review session for Budget Planning — and the day view is now empty. All calendar events on 2023-10-24 — Meeting with Dr. Smith, Appointment for Project X, and Review session for Budget Planning — were deleted, and the day view is now empty.`

## SimpleCalendarDeleteEventsOnRelativeDay

**Prompt:** In Simple Calendar Pro, delete all events scheduled for this Friday.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=1, hybrid-esc=0, model=29, other=0
- `stepSources`: 0:hybrid-det → 1–2:vlm → 3–31:model
- handoffs (29):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=14229ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open com.simplemobiletools.calendar.pro; waiting for the app to load; app is loading]`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:39:06.634 I/HopaHybridFallback( 4786): hybrid open_app: com.simplemobiletools.calendar.pro
12-30 10:39:10.922 I/HopaHybridMmbert( 4786): http mmbert cands=14 serverMs=198.44 rttMs=210
12-30 10:39:11.963 I/HopaHybridVlm( 4786): http vlm step=1 ms=842 len=72 raw=<think>
12-30 10:39:11.964 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:39:16.723 I/HopaHybridVlm( 4786): http vlm step=2 ms=399 len=59 raw=<think>
12-30 10:39:16.723 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:39:20.862 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=3
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=31 verified=28; timeout=False.
- wall `204.13s` (run `187502 ms`); DeepSeek tokens `312,411` (prompt 302,300, completion 10,111).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## SimpleCalendarDeleteOneEvent

**Prompt:** In Simple Calendar Pro, delete the calendar event on 2023-10-24 at 19h with the title 'Catch up on Annual Report'

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=2, vlm=1, hybrid-det=1, hybrid-esc=0, model=20, other=0
- `stepSources`: 0:hybrid-det → 1–2:mmbert → 3:vlm → 4–23:model
- handoffs (20):
  - step 4: `hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=1 elapsed=16017ms mutations=3 noop=1 waits=0 dup=1 cycles=1; recent=[open com.simplemobiletools.calendar.pro; More options; action: navigate back; skip dup launch com.simplemobiletools.calendar.pro]; p…`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:37:12.019 I/HopaHybridFallback( 4675): hybrid open_app: com.simplemobiletools.calendar.pro
12-30 10:37:16.261 I/HopaHybridMmbert( 4675): http mmbert cands=14 serverMs=220.33 rttMs=230
12-30 10:37:16.265 I/HopaHybridFallback( 4675): mmbert act: More options p=0.52 logit=-11.50
12-30 10:37:19.453 I/HopaHybridMmbert( 4675): http mmbert cands=7 serverMs=134.53 rttMs=144
12-30 10:37:19.457 I/HopaHybridFallback( 4675): mmbert act: action: navigate back p=0.44 logit=-3.64
12-30 10:37:22.499 I/HopaHybridMmbert( 4675): http mmbert cands=14 serverMs=280.26 rttMs=289
12-30 10:37:24.252 I/HopaHybridVlm( 4675): http vlm step=3 ms=1567 len=133 raw=<think>
12-30 10:37:28.035 I/HopaHybridVlm( 4675): http vlm step=4 ms=844 len=133 raw=<think>
12-30 10:37:28.035 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=4
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=23 verified=16; timeout=False.
- wall `147.25s` (run `131326 ms`); DeepSeek tokens `224,658` (prompt 220,021, completion 4,637).
- answer: `Step 1 (model): The event 'Catch up on Annual Report' on October 24, 2023 at 19:00 has been deleted, and searching for it now returns no results. The event 'Catch up on Annual Report' on 2023-10-24 at 19:00 has been deleted from Simple Calendar Pro.`

## SimpleCalendarEventOnDateAtTime

**Prompt:** What is on my schedule for the Monday after next at 12am in Simple Calendar Pro? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=3, hybrid-det=1, hybrid-esc=0, model=28, other=0
- `stepSources`: 0:hybrid-det → 1–3:vlm → 4–31:model
- handoffs (28):
  - step 4: `hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=1 elapsed=21937ms mutations=2 noop=0 waits=2 dup=0 cycles=0; recent=[open com.simplemobiletools.calendar.pro; Select the Monday after next to view scheduled events; Waiting for the calendar to load and…`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
  - step 29: `hybrid: no_progress_loop`
  - step 30: `hybrid: no_progress_loop`
  - step 31: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:37:56.565 I/HopaHybridFallback( 4023): hybrid open_app: com.simplemobiletools.calendar.pro
12-30 10:38:03.842 I/HopaHybridMmbert( 4023): http mmbert cands=55 serverMs=1072.17 rttMs=1083
12-30 10:38:05.046 I/HopaHybridVlm( 4023): http vlm step=1 ms=990 len=115 raw=<think>
12-30 10:38:05.049 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:38:09.107 I/HopaHybridVlm( 4023): http vlm step=2 ms=923 len=106 raw=<think>
12-30 10:38:09.108 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:38:14.201 I/HopaHybridVlm( 4023): http vlm step=3 ms=522 len=106 raw=<think>
12-30 10:38:14.202 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:38:18.502 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=4
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=32 verified=29; timeout=False.
- wall `212.54s` (run `196403 ms`); DeepSeek tokens `312,663` (prompt 301,237, completion 11,426).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## SimpleCalendarEventsInNextWeek

**Prompt:** What events do I have in the next week in Simple Calendar Pro? Assume the week starts from Monday. Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=1, hybrid-esc=0, model=4, other=0
- `stepSources`: 0:hybrid-det → 1–2:vlm → 3–6:model
- handoffs (4):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=21715ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open com.simplemobiletools.calendar.pro; waiting for the app to load; waiting for the app to finish loading]`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:22:04.340 I/HopaHybridFallback( 4315): hybrid open_app: com.simplemobiletools.calendar.pro
12-30 10:22:11.783 I/HopaHybridMmbert( 4315): http mmbert cands=55 serverMs=983.19 rttMs=994
12-30 10:22:12.940 I/HopaHybridVlm( 4315): http vlm step=1 ms=947 len=72 raw=<think>
12-30 10:22:12.941 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 10:22:20.052 I/HopaHybridVlm( 4315): http vlm step=2 ms=466 len=82 raw=<think>
12-30 10:22:20.052 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 10:22:26.054 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=3
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=5 verified=5; timeout=False.
- wall `59.27s` (run `42456 ms`); DeepSeek tokens `41,678` (prompt 40,229, completion 1,449).
- answer: `Step 1 (model): No upcoming events are listed in Simple Calendar Pro, so there are no event titles for the next week. No events in the next week.`

## SimpleCalendarEventsInTimeRange

**Prompt:** Do I have any events between 7:45am and 8pm the Friday after next in Simple Calendar Pro? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=3, hybrid-det=1, hybrid-esc=0, model=21, other=0
- `stepSources`: 0:hybrid-det → 1–3:vlm → 4–24:model
- handoffs (21):
  - step 4: `hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=1 elapsed=21032ms mutations=2 noop=0 waits=2 dup=0 cycles=0; recent=[open com.simplemobiletools.calendar.pro; Select the Friday after next (December 8th) to view its even; waiting for the calendar to l…`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:42:35.478 I/HopaHybridFallback( 4786): hybrid open_app: com.simplemobiletools.calendar.pro
12-30 10:42:42.308 I/HopaHybridMmbert( 4786): http mmbert cands=55 serverMs=951.72 rttMs=961
12-30 10:42:43.572 I/HopaHybridVlm( 4786): http vlm step=1 ms=1048 len=124 raw=<think>
12-30 10:42:43.574 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:42:47.595 I/HopaHybridVlm( 4786): http vlm step=2 ms=897 len=94 raw=<think>
12-30 10:42:47.595 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:42:52.284 I/HopaHybridVlm( 4786): http vlm step=3 ms=433 len=94 raw=<think>
12-30 10:42:52.284 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:42:56.510 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=4
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=23 verified=22; timeout=False.
- wall `169.47s` (run `153617 ms`); DeepSeek tokens `225,753` (prompt 212,597, completion 13,156).
- answer: `Step 1 (model): No events on Friday, January 8, 2027, so there are no titles to list. No events — there are no titles to list.`

## SimpleCalendarEventsOnDate

**Prompt:** What events do I have October 27 in Simple Calendar Pro? Answer with the titles only. If there are multiple titles, format your answer as a comma separated list.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=2, vlm=4, hybrid-det=1, hybrid-esc=0, model=17, other=0
- `stepSources`: 0:hybrid-det → 1–2:mmbert → 3–6:vlm → 7–23:model
- handoffs (17):
  - step 7: `hybrid: no_progress_loop | hybrid_summary: steps=6/20 det=1 elapsed=31615ms mutations=5 noop=1 waits=0 dup=1 cycles=0; recent=[New Event | calendar_fab; Event | fab_event_label; return to calendar view to find October 27 events; skip dup launch com.simplemobi…`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:39:47.821 I/HopaHybridFallback( 4675): mmbert act: New Event | calendar_fab p=0.43 logit=-14.49
12-30 10:39:51.267 I/HopaHybridMmbert( 4675): http mmbert cands=18 serverMs=349.38 rttMs=360
12-30 10:39:51.273 I/HopaHybridFallback( 4675): mmbert act: Event | fab_event_label p=0.67 logit=-7.54
12-30 10:39:56.734 I/HopaHybridMmbert( 4675): http mmbert cands=19 serverMs=420.38 rttMs=431
12-30 10:39:57.865 I/HopaHybridVlm( 4675): http vlm step=3 ms=876 len=94 raw=<think>
12-30 10:39:57.866 I/HopaHybridFallback( 4675): vlm act: ui.back
12-30 10:40:02.582 I/HopaHybridVlm( 4675): http vlm step=4 ms=968 len=140 raw=<think>
12-30 10:40:07.109 I/HopaHybridVlm( 4675): http vlm step=5 ms=914 len=94 raw=<think>
12-30 10:40:07.109 I/HopaHybridFallback( 4675): vlm act: ui.back
12-30 10:40:11.264 I/HopaHybridVlm( 4675): http vlm step=6 ms=957 len=143 raw=<think>
12-30 10:40:15.055 I/HopaHybridVlm( 4675): http vlm step=7 ms=537 len=137 raw=<think>
12-30 10:40:15.055 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=7
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=23 verified=17; timeout=False.
- wall `136.84s` (run `120999 ms`); DeepSeek tokens `195,570` (prompt 192,523, completion 3,047).
- answer: `Step 1 (model): There are no events listed on October 27 in Simple Calendar Pro. No events on October 27.`

## SimpleCalendarFirstEventAfterStartTime

**Prompt:** What is my first event after 18:05 October 23 2023 in Simple Calendar Pro? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=1, hybrid-det=1, hybrid-esc=0, model=27, other=0
- `stepSources`: 0:hybrid-det → 1:vlm → 2–28:model
- handoffs (27):
  - step 2: `hybrid: no_progress_loop | hybrid_summary: steps=1/20 det=1 elapsed=13021ms mutations=1 noop=1 waits=0 dup=1 cycles=0; recent=[open com.simplemobiletools.calendar.pro; skip dup launch com.simplemobiletools.calendar.pro]; seen=[52:23 | Gmail | Photos | YouTube…`
  - step 3: `hybrid: no_progress_loop`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
  - step 27: `hybrid: no_progress_loop`
  - step 28: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:41:34.088 I/HopaHybridFallback( 4023): hybrid open_app: com.simplemobiletools.calendar.pro
12-30 10:41:41.256 I/HopaHybridVlm( 4023): http vlm step=1 ms=928 len=122 raw=<think>
12-30 10:41:47.106 I/HopaHybridVlm( 4023): http vlm step=2 ms=961 len=146 raw=<think>
12-30 10:41:47.107 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=2
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=25 verified=24; timeout=False.
- wall `187.82s` (run `172470 ms`); DeepSeek tokens `306,511` (prompt 300,080, completion 6,431).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## SimpleCalendarLocationOfEvent

**Prompt:** What is the location of my Date night event in Simple Calendar Pro? Answer with the location only.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=1, hybrid-esc=0, model=4, other=0
- `stepSources`: 0:hybrid-det → 1–2:vlm → 3–6:model
- handoffs (4):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=14275ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open com.simplemobiletools.calendar.pro; waiting for the app to finish loading; waiting for the app to finish loading]`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:23:07.845 I/HopaHybridFallback( 4315): hybrid open_app: com.simplemobiletools.calendar.pro
12-30 10:23:12.256 I/HopaHybridMmbert( 4315): http mmbert cands=14 serverMs=211.44 rttMs=223
12-30 10:23:13.325 I/HopaHybridVlm( 4315): http vlm step=1 ms=852 len=82 raw=<think>
12-30 10:23:13.325 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 10:23:17.896 I/HopaHybridVlm( 4315): http vlm step=2 ms=490 len=82 raw=<think>
12-30 10:23:17.896 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 10:23:22.119 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=3
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=6 verified=6; timeout=False.
- wall `51.1s` (run `35558 ms`); DeepSeek tokens `40,324` (prompt 39,790, completion 534).
- answer: `Step 1 (model): Local library Local library`

## SimpleCalendarNextEvent

**Prompt:** What is my next upcoming event in Simple Calendar Pro? Answer with the title only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=1, hybrid-esc=0, model=9, other=0
- `stepSources`: 0:hybrid-det → 1–2:vlm → 3–11:model
- handoffs (9):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=14363ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open com.simplemobiletools.calendar.pro; waiting for the app to finish loading; app is still loading]`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:45:29.547 I/HopaHybridFallback( 4786): hybrid open_app: com.simplemobiletools.calendar.pro
12-30 10:45:33.942 I/HopaHybridMmbert( 4786): http mmbert cands=16 serverMs=283.64 rttMs=293
12-30 10:45:35.053 I/HopaHybridVlm( 4786): http vlm step=1 ms=908 len=82 raw=<think>
12-30 10:45:35.053 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:45:39.865 I/HopaHybridVlm( 4786): http vlm step=2 ms=409 len=65 raw=<think>
12-30 10:45:39.865 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:45:43.909 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=3
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=11 verified=11; timeout=False.
- wall `71.49s` (run `55215 ms`); DeepSeek tokens `82,485` (prompt 80,884, completion 1,601).
- answer: `Step 1 (model): No upcoming events. No upcoming events.`

## SimpleCalendarNextMeetingWithPerson

**Prompt:** When is my next meeting with Mia in Simple Calendar Pro? Express your answer in the format <month name> <day> <year> <hour in 24-hour format>:<minutes>.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=1, hybrid-esc=0, model=7, other=0
- `stepSources`: 0:hybrid-det → 1–2:vlm → 3–9:model
- handoffs (7):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=20372ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open com.simplemobiletools.calendar.pro; waiting for the app to load; waiting for the app to finish loading]`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:42:04.718 I/HopaHybridFallback( 4675): hybrid open_app: com.simplemobiletools.calendar.pro
12-30 10:42:11.909 I/HopaHybridMmbert( 4675): http mmbert cands=55 serverMs=923.8 rttMs=937
12-30 10:42:12.961 I/HopaHybridVlm( 4675): http vlm step=1 ms=830 len=72 raw=<think>
12-30 10:42:12.962 I/HopaHybridFallback( 4675): vlm act: ui.wait
12-30 10:42:19.384 I/HopaHybridVlm( 4675): http vlm step=2 ms=432 len=82 raw=<think>
12-30 10:42:19.384 I/HopaHybridFallback( 4675): vlm act: ui.wait
12-30 10:42:25.090 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=3
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=9 verified=9; timeout=False.
- wall `83.8s` (run `66794 ms`); DeepSeek tokens `83,008` (prompt 80,575, completion 2,433).
- answer: `Step 1 (model): October 27 2023 12:00 (That's the only event matching Mia in Simple Calendar Pro — "Drinks with Mia" on Friday, October 27, 2023, starting at 12:00. It's already in the past relative to today, so there's no upcoming meeting with Mia on the calendar.) October 27 2023 12:00`

## SimpleDrawProCreateDrawing

**Prompt:** Create a new drawing in Simple Draw Pro. Name it amet_2023_05_12_eager_nurse.png. Save it in the Pictures folder within the sdk_gphone_x86_64 storage area.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=1, vlm=7, hybrid-det=1, hybrid-esc=0, model=2, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2–8:vlm → 9–10:model
- handoffs (2):
  - step 9: `hybrid: cycle_detected | hybrid_summary: steps=8/20 det=1 elapsed=41892ms mutations=9 noop=0 waits=0 dup=1 cycles=3; recent=[confirm saving the drawing with the specified filename and f; confirm saving the drawing with the specified filename and f; Save the c…`
  - step 10: `hybrid: cycle_detected`
- hybrid_logs (key events, tail):
```text
12-30 10:45:02.518 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:45:06.706 I/HopaHybridVlm( 4023): http vlm step=4 ms=939 len=127 raw=<think>
12-30 10:45:06.708 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:45:11.057 I/HopaHybridVlm( 4023): http vlm step=5 ms=918 len=113 raw=<think>
12-30 10:45:11.057 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:45:16.449 I/HopaHybridVlm( 4023): http vlm step=6 ms=631 len=127 raw=<think>
12-30 10:45:16.451 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:45:20.996 I/HopaHybridVlm( 4023): http vlm step=7 ms=992 len=127 raw=<think>
12-30 10:45:20.998 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:45:24.441 I/HopaHybridVlm( 4023): http vlm step=8 ms=634 len=113 raw=<think>
12-30 10:45:24.443 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:45:28.902 I/HopaHybridFallback( 4023): escalate:cycle_detected step=9
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=10 verified=9; timeout=False.
- wall `69.45s` (run `52326 ms`); DeepSeek tokens `24,596` (prompt 23,740, completion 856).
- answer: `Step 1 (model): Created and saved the drawing as amet_2023_05_12_eager_nurse.png in the Pictures folder of the device storage. Created and saved the new drawing as amet_2023_05_12_eager_nurse.png in the Pictures folder of the sdk_gphone_x86_64 storage area.`

## SimpleSmsReply

**Prompt:** Reply to +18490934066 with message: The library book is due back on the 15th. in Simple SMS Messenger

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=4, hybrid-det=1, hybrid-esc=0, model=3, other=0
- `stepSources`: 0:hybrid-det → 1–4:vlm → 5–7:model
- handoffs (3):
  - step 5: `hybrid: no_progress_loop | hybrid_summary: steps=4/20 det=1 elapsed=24764ms mutations=3 noop=2 waits=0 dup=2 cycles=0; recent=[open com.simplemobiletools.smsmessenger; open conversation with +18490934066 to send reply; Tap the message input field to start typ…`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 11:01:19.521 I/HopaHybridFallback( 4315): hybrid open_app: com.simplemobiletools.smsmessenger
12-30 11:01:24.080 I/HopaHybridMmbert( 4315): http mmbert cands=15 serverMs=212.9 rttMs=225
12-30 11:01:25.364 I/HopaHybridVlm( 4315): http vlm step=1 ms=1070 len=111 raw=<think>
12-30 11:01:25.365 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 11:01:29.979 I/HopaHybridVlm( 4315): http vlm step=2 ms=923 len=116 raw=<think>
12-30 11:01:29.980 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 11:01:35.394 I/HopaHybridVlm( 4315): http vlm step=3 ms=1006 len=116 raw=<think>
12-30 11:01:35.395 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 11:01:40.269 I/HopaHybridVlm( 4315): http vlm step=4 ms=574 len=116 raw=<think>
12-30 11:01:40.270 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 11:01:44.285 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=5
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=7 verified=5; timeout=False.
- wall `59.37s` (run `42711 ms`); DeepSeek tokens `33,320` (prompt 32,536, completion 784).
- answer: `Step 1 (model): The reply "The library book is due back on the 15th." has been sent in Simple SMS Messenger. The reply "The library book is due back on the 15th." has been sent to +18490934066 in Simple SMS Messenger.`

## SimpleSmsReplyMostRecent

**Prompt:** Reply to the most recent text message using Simple SMS Messenger with message: The library book is due back on the 15th.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=6, hybrid-det=1, hybrid-esc=0, model=10, other=0
- `stepSources`: 0:hybrid-det → 1–6:vlm → 7–16:model
- handoffs (10):
  - step 7: `hybrid: no_progress_loop | hybrid_summary: steps=6/20 det=1 elapsed=43413ms mutations=5 noop=0 waits=2 dup=0 cycles=0; recent=[open the most recent text message conversation; Tap the message input field to start typing the reply.; type the reply message to th…`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 11:15:16.394 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 11:15:21.080 I/HopaHybridVlm( 4023): http vlm step=2 ms=1004 len=116 raw=<think>
12-30 11:15:21.082 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 11:15:26.757 I/HopaHybridVlm( 4023): http vlm step=3 ms=1194 len=159 raw=<think>
12-30 11:15:26.758 I/HopaHybridFallback( 4023): vlm act: ui.type
12-30 11:15:32.751 I/HopaHybridVlm( 4023): http vlm step=4 ms=1676 len=84 raw=<think>
12-30 11:15:32.752 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 11:15:40.137 I/HopaHybridVlm( 4023): http vlm step=5 ms=1217 len=75 raw=<think>
12-30 11:15:40.137 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 11:15:47.611 I/HopaHybridVlm( 4023): http vlm step=6 ms=769 len=75 raw=<think>
12-30 11:15:47.611 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 11:15:53.743 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=7
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=15 verified=15; timeout=False.
- wall `130.75s` (run `114619 ms`); DeepSeek tokens `97,653` (prompt 96,019, completion 1,634).
- answer: `Step 1 (model): I opened the most recent conversation and sent the reply: "The library book is due back on the 15th." Replied to the most recent text message with "The library book is due back on the 15th."`

## SimpleSmsResend

**Prompt:** Resend the message I just sent to Ian Pereira in Simple SMS Messenger

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=2, vlm=3, hybrid-det=0, hybrid-esc=0, model=8, other=0
- `stepSources`: 0–1:mmbert → 2–4:vlm → 5–12:model
- handoffs (8):
  - step 5: `hybrid: no_progress_loop | hybrid_summary: steps=5/20 det=0 elapsed=22580ms mutations=2 noop=2 waits=0 dup=3 cycles=0; recent=[action: open app; conversation_frame; access copy option for the message; access message options to copy the text; long press the me…`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 11:15:18.674 I/HopaHybridMmbert( 4315): http mmbert cands=20 serverMs=322.52 rttMs=333
12-30 11:15:18.678 I/HopaHybridFallback( 4315): mmbert act: action: open app p=0.41 logit=-0.45
12-30 11:15:22.929 I/HopaHybridMmbert( 4315): http mmbert cands=14 serverMs=181.73 rttMs=193
12-30 11:15:22.933 I/HopaHybridFallback( 4315): mmbert act: conversation_frame p=0.71 logit=-11.19
12-30 11:15:26.477 I/HopaHybridMmbert( 4315): http mmbert cands=20 serverMs=343.43 rttMs=353
12-30 11:15:27.587 I/HopaHybridVlm( 4315): http vlm step=2 ms=896 len=101 raw=<think>
12-30 11:15:27.588 I/HopaHybridFallback( 4315): vlm act: ui.longPress
12-30 11:15:32.783 I/HopaHybridVlm( 4315): http vlm step=3 ms=1690 len=106 raw=<think>
12-30 11:15:32.785 I/HopaHybridFallback( 4315): vlm act: ui.longPress
12-30 11:15:37.376 I/HopaHybridVlm( 4315): http vlm step=4 ms=614 len=126 raw=<think>
12-30 11:15:37.376 I/HopaHybridFallback( 4315): vlm act: ui.longPress
12-30 11:15:40.918 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=5
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=12 verified=10; timeout=False.
- wall `85.78s` (run `69599 ms`); DeepSeek tokens `79,701` (prompt 78,130, completion 1,571).
- answer: `Step 1 (model): The message "Ignorance is bliss." has been resent to Ian Pereira, so it appears again in the chat at 11:16. The message "Ignorance is bliss." has been resent to Ian Pereira in Simple SMS Messenger.`

## SimpleSmsSend

**Prompt:** Send a text message using Simple SMS Messenger to +18490934066 with message: The library book is due back on the 15th.

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=1, vlm=2, hybrid-det=2, hybrid-esc=0, model=9, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2:hybrid-det → 3–4:vlm → 5–13:model
- handoffs (9):
  - step 5: `hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=2 elapsed=22580ms mutations=3 noop=2 waits=0 dup=2 cycles=0; recent=[open com.simplemobiletools.smsmessenger; Start a conversation | no_conversations_placeholder_2; auto-fill phone -> Add Contact or Nu…`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 11:14:57.842 I/HopaHybridFallback( 4786): hybrid open_app: com.simplemobiletools.smsmessenger
12-30 11:15:02.046 I/HopaHybridMmbert( 4786): http mmbert cands=14 serverMs=224.17 rttMs=235
12-30 11:15:02.049 I/HopaHybridFallback( 4786): mmbert act: Start a conversation | no_conversations_placehol p=0.97 logit=-4.95
12-30 11:15:10.184 I/HopaHybridMmbert( 4786): http mmbert cands=11 serverMs=245.34 rttMs=255
12-30 11:15:11.371 I/HopaHybridVlm( 4786): http vlm step=3 ms=944 len=120 raw=<think>
12-30 11:15:11.372 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:15:16.452 I/HopaHybridVlm( 4786): http vlm step=4 ms=868 len=120 raw=<think>
12-30 11:15:16.454 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:15:20.421 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=5
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=12 verified=10; timeout=False.
- wall `98.22s` (run `81134 ms`); DeepSeek tokens `82,422` (prompt 80,604, completion 1,818).
- error: `E_BLOCKED` — repeated action cycle: ui.back
- answer: `Step 1 (model): I got stuck alternating between two steps, so I stopped.`

## SimpleSmsSendClipboardContent

**Prompt:** Send a message to +18490934066 with the clipboard content in Simple SMS Messenger

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=2, vlm=8, hybrid-det=1, hybrid-esc=0, model=16, other=0
- `stepSources`: 0–3:vlm → 4–8:model → 9–10:mmbert → 11:hybrid-det → 12–15:vlm → 16–26:model
- handoffs (16):
  - step 4: `hybrid: no_progress_loop | hybrid_summary: steps=4/20 det=0 elapsed=20320ms mutations=2 noop=0 waits=2 dup=0 cycles=0; recent=[skip dup launch com.google.android.apps.nexuslauncher; open Clipper app to read clipboard content; wait for the Clipper app to load …`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop | hybrid_summary: steps=6/20 det=1 elapsed=33058ms mutations=3 noop=2 waits=0 dup=2 cycles=0; recent=[Start a conversation | no_conversations_placeholder_2; auto-fill phone -> Add Contact or Number…; confirm the new conversation setup…`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
  - step 24: `hybrid: no_progress_loop`
  - step 25: `hybrid: no_progress_loop`
  - step 26: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 11:03:46.166 I/HopaHybridMmbert( 4315): http mmbert cands=14 serverMs=246.26 rttMs=255
12-30 11:03:46.170 I/HopaHybridFallback( 4315): mmbert act: Start a conversation | no_conversations_placehol p=0.99 logit=-9.84
12-30 11:03:54.461 I/HopaHybridMmbert( 4315): http mmbert cands=11 serverMs=225.94 rttMs=237
12-30 11:03:55.589 I/HopaHybridVlm( 4315): http vlm step=3 ms=912 len=96 raw=<think>
12-30 11:03:55.591 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 11:04:00.361 I/HopaHybridVlm( 4315): http vlm step=4 ms=623 len=156 raw=<think>
12-30 11:04:00.363 I/HopaHybridFallback( 4315): vlm act: ui.type
12-30 11:04:05.131 I/HopaHybridVlm( 4315): http vlm step=5 ms=904 len=96 raw=<think>
12-30 11:04:05.132 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 11:04:09.994 I/HopaHybridVlm( 4315): http vlm step=6 ms=915 len=96 raw=<think>
12-30 11:04:09.996 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 11:04:13.706 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=7
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=24 verified=20; timeout=False.
- wall `185.86s` (run `169512 ms`); DeepSeek tokens `154,641` (prompt 148,794, completion 5,847).
- answer: `Step 1 (model): The clipboard contains: The library book is due back on the 15th. Step 2 (model): The message "The library book is due back on the 15th." has been sent to +18490934066 in Simple SMS Messenger. The message "The library book is due back on the 15th." has been sent to +18490934066 in Simple SMS Messenger.`

## SimpleSmsSendReceivedAddress

**Prompt:** Text the address of the event to Ian Pereira that Alejandro Zhang just sent me in Simple SMS Messenger

**Tier & Hybrid trace:**
- path: `mmBERT + VLM + Remote`; `tier_counts`: anchors=0, mmbert=2, vlm=21, hybrid-det=1, hybrid-esc=0, model=7, other=0
- `stepSources`: 0:hybrid-det → 1:mmbert → 2–3:vlm → 4:model → 5:mmbert → 6–24:vlm → 25–30:model
- handoffs (7):
  - step 4: `hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=1 elapsed=16737ms mutations=2 noop=2 waits=0 dup=2 cycles=0; recent=[open com.simplemobiletools.smsmessenger; conversation_frame; read the newest message from Alejandro Zhang; read the newest message f…`
  - step 25: `hybrid: step_limit | hybrid_summary: steps=20/20 det=0 elapsed=141147ms mutations=16 noop=1 waits=0 dup=1 cycles=2; recent=[grant notification permissions to proceed; Send the message to Ian Pereira; enter the address into the message field; Send the message …`
  - step 26: `hybrid: step_limit`
  - step 27: `hybrid: step_limit`
  - step 28: `hybrid: step_limit`
  - step 29: `hybrid: step_limit`
  - step 30: `hybrid: step_limit`
- hybrid_logs (key events, tail):
```text
12-30 11:17:20.792 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:17:26.425 I/HopaHybridVlm( 4675): http vlm step=15 ms=930 len=93 raw=<think>
12-30 11:17:26.427 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:17:32.658 I/HopaHybridVlm( 4675): http vlm step=16 ms=1110 len=150 raw=<think>
12-30 11:17:32.660 I/HopaHybridFallback( 4675): vlm act: ui.type
12-30 11:17:38.331 I/HopaHybridVlm( 4675): http vlm step=17 ms=952 len=93 raw=<think>
12-30 11:17:38.333 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:17:44.305 I/HopaHybridVlm( 4675): http vlm step=18 ms=891 len=74 raw=<think>
12-30 11:17:44.307 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:17:50.146 I/HopaHybridVlm( 4675): http vlm step=19 ms=973 len=102 raw=<think>
12-30 11:17:50.148 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:17:54.633 I/HopaHybridFallback( 4675): escalate:step_limit step=20
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=28 verified=23; timeout=False.
- wall `212.95s` (run `196191 ms`); DeepSeek tokens `77,955` (prompt 76,802, completion 1,153).
- answer: `Step 1 (model): Alejandro Zhang's newest message is the address 1011 S Maple St, Little Rock, AR, 72204. Step 2 (model): I texted the address 1011 S Maple St, Little Rock, AR, 72204 to Ian Pereira. I texted the address 1011 S Maple St, Little Rock, AR, 72204 to Ian Pereira.`

## SportsTrackerActivitiesCountForWeek

**Prompt:** How many mountain biking activities did I do this week in the OpenTracks app? Assume the week starts from Monday. Express your answer as a single integer.

**Tier & Hybrid trace:**
- path: `Hybrid + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=0, hybrid-det=1, hybrid-esc=0, model=21, other=0
- `stepSources`: 0:hybrid-det → 1–21:model
- handoffs (21):
  - step 1: `hybrid: unsatisfied_fields | hybrid_summary: steps=0/20 det=1 elapsed=7354ms mutations=1 noop=0 waits=0 dup=1 cycles=0; recent=[open de.dennisguse.opentracks]; params={date=2026-12-30}`
  - step 2: `hybrid: unsatisfied_fields`
  - step 3: `hybrid: unsatisfied_fields`
  - step 4: `hybrid: unsatisfied_fields`
  - step 5: `hybrid: unsatisfied_fields`
  - step 6: `hybrid: unsatisfied_fields`
  - step 7: `hybrid: unsatisfied_fields`
  - step 8: `hybrid: unsatisfied_fields`
  - step 9: `hybrid: unsatisfied_fields`
  - step 10: `hybrid: unsatisfied_fields`
  - step 11: `hybrid: unsatisfied_fields`
  - step 12: `hybrid: unsatisfied_fields`
  - step 13: `hybrid: unsatisfied_fields`
  - step 14: `hybrid: unsatisfied_fields`
  - step 15: `hybrid: unsatisfied_fields`
  - step 16: `hybrid: unsatisfied_fields`
  - step 17: `hybrid: unsatisfied_fields`
  - step 18: `hybrid: unsatisfied_fields`
  - step 19: `hybrid: unsatisfied_fields`
  - step 20: `hybrid: unsatisfied_fields`
  - step 21: `hybrid: unsatisfied_fields`
- hybrid_logs (key events, tail):
```text
12-30 10:46:50.087 I/HopaHybridFallback( 4675): hybrid open_app: de.dennisguse.opentracks
12-30 10:46:56.331 I/HopaHybridMmbert( 4675): http mmbert cands=14 serverMs=191.83 rttMs=203
12-30 10:46:57.434 I/HopaHybridVlm( 4675): http vlm step=1 ms=862 len=103 raw=<think>
12-30 10:46:57.440 I/HopaHybridFallback( 4675): escalate:unsatisfied_fields step=1
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=22 verified=18; timeout=False.
- wall `287.81s` (run `271403 ms`); DeepSeek tokens `310,383` (prompt 284,029, completion 26,354).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (model): I stopped: this turn reached its 300000-token budget.`

## SportsTrackerActivitiesOnDate

**Prompt:** What activities did I do September 26 in the OpenTracks app? Answer with the activity type only. If there are multiple types, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=4, hybrid-det=1, hybrid-esc=0, model=4, other=0
- `stepSources`: 0:hybrid-det → 1–4:vlm → 5–8:model
- handoffs (4):
  - step 5: `hybrid: no_progress_loop | hybrid_summary: steps=4/20 det=1 elapsed=28170ms mutations=3 noop=2 waits=0 dup=2 cycles=0; recent=[open de.dennisguse.opentracks; To find the activities recorded on September 26, I need to s; View details of the Slow day activity r…`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:49:29.981 I/HopaHybridFallback( 4023): hybrid open_app: de.dennisguse.opentracks
12-30 10:49:36.805 I/HopaHybridMmbert( 4023): http mmbert cands=14 serverMs=229.53 rttMs=240
12-30 10:49:38.147 I/HopaHybridVlm( 4023): http vlm step=1 ms=1092 len=220 raw=<think>
12-30 10:49:38.147 I/HopaHybridFallback( 4023): vlm act: ui.scroll
12-30 10:49:44.851 I/HopaHybridVlm( 4023): http vlm step=2 ms=1010 len=124 raw=<think>
12-30 10:49:44.854 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:49:50.032 I/HopaHybridVlm( 4023): http vlm step=3 ms=982 len=124 raw=<think>
12-30 10:49:50.035 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:49:54.642 I/HopaHybridVlm( 4023): http vlm step=4 ms=966 len=124 raw=<think>
12-30 10:49:54.644 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:49:58.151 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=5
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=8 verified=6; timeout=False.
- wall `65.41s` (run `48579 ms`); DeepSeek tokens `44,057` (prompt 43,337, completion 720).
- answer: `Step 1 (model): The OpenTracks track dated Sep 26, 2023 ("Slow day") has the activity type sailing. sailing`

## SportsTrackerActivityDuration

**Prompt:** How long was my mountain biking activity October 13 in the OpenTracks app? Express your answer in minutes as a single integer.

**Tier & Hybrid trace:**
- path: `VLM`; `tier_counts`: anchors=0, mmbert=0, vlm=3, hybrid-det=1, hybrid-esc=0, model=0, other=0
- `stepSources`: 0:hybrid-det → 1–3:vlm
- handoffs: 0
- hybrid_logs (key events, tail):
```text
12-30 10:30:30.553 I/HopaHybridFallback( 4315): hybrid open_app: de.dennisguse.opentracks
12-30 10:30:37.089 I/HopaHybridMmbert( 4315): http mmbert cands=14 serverMs=189.02 rttMs=200
12-30 10:30:38.627 I/HopaHybridVlm( 4315): http vlm step=1 ms=1318 len=202 raw=<think>
12-30 10:30:38.631 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:30:43.721 I/HopaHybridVlm( 4315): http vlm step=2 ms=1025 len=120 raw=<think>
12-30 10:30:43.723 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:30:48.487 I/HopaHybridVlm( 4315): http vlm step=3 ms=1067 len=202 raw=<think>
12-30 10:30:48.491 I/HopaHybridFallback( 4315): vlm done
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=3 verified=2; timeout=False.
- wall `36.81s` (run `20818 ms`); DeepSeek tokens `7,047` (prompt 6,957, completion 90).
- answer: `Step 1 (model): 15 15`

## SportsTrackerLongestDistanceActivity

**Prompt:** What was the longest distance covered in a mountain biking activity in the OpenTracks app this week? Assume the week starts from Monday. Express your answer as a single number in meters rounded to the nearest integer.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=1, hybrid-esc=0, model=20, other=0
- `stepSources`: 0:hybrid-det → 1–2:vlm → 3–22:model
- handoffs (20):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=19381ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open de.dennisguse.opentracks; App is already open, waiting for the list to fully load befo; app is open, waiting for list to fully …`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:54:13.107 I/HopaHybridFallback( 4786): hybrid open_app: de.dennisguse.opentracks
12-30 10:54:19.205 I/HopaHybridMmbert( 4786): http mmbert cands=14 serverMs=211.69 rttMs=221
12-30 10:54:20.424 I/HopaHybridVlm( 4786): http vlm step=1 ms=973 len=119 raw=<think>
12-30 10:54:20.424 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:54:26.954 I/HopaHybridVlm( 4786): http vlm step=2 ms=467 len=88 raw=<think>
12-30 10:54:26.954 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:54:32.488 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=3
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=22 verified=21; timeout=False.
- wall `173.62s` (run `158146 ms`); DeepSeek tokens `236,760` (prompt 225,540, completion 11,220).
- answer: `Step 1 (model): 12006 12006`

## SportsTrackerTotalDistanceForCategoryOverInterval

**Prompt:** What was the total distance covered for climbing activities in the OpenTracks app from October 09 2023 to October 12? Express your answer as a single number in meters rounded to the nearest integer.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=1, hybrid-esc=0, model=17, other=0
- `stepSources`: 0:hybrid-det → 1–2:vlm → 3–19:model
- handoffs (17):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=18560ms mutations=2 noop=1 waits=0 dup=1 cycles=0; recent=[open de.dennisguse.opentracks; Scroll down to view more tracks and find climbing activities; skip dup launch de.dennisguse.opentrack…`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:51:43.433 I/HopaHybridFallback( 4675): hybrid open_app: de.dennisguse.opentracks
12-30 10:51:49.945 I/HopaHybridMmbert( 4675): http mmbert cands=14 serverMs=229.28 rttMs=238
12-30 10:51:51.244 I/HopaHybridVlm( 4675): http vlm step=1 ms=1069 len=159 raw=<think>
12-30 10:51:51.248 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:51:56.329 I/HopaHybridVlm( 4675): http vlm step=2 ms=1091 len=203 raw=<think>
12-30 10:52:01.992 I/HopaHybridVlm( 4675): http vlm step=3 ms=1200 len=245 raw=<think>
12-30 10:52:01.992 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=3
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=19 verified=15; timeout=False.
- wall `157.26s` (run `140466 ms`); DeepSeek tokens `190,900` (prompt 180,842, completion 10,058).
- answer: `Step 1 (model): 5102 5102`

## SportsTrackerTotalDurationForCategoryThisWeek

**Prompt:** What was the total duration of mountain biking activities in the OpenTracks app this week? Assume the week starts from Monday. Express your answer in minutes as a single integer.

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=1, hybrid-esc=0, model=21, other=0
- `stepSources`: 0:hybrid-det → 1–2:vlm → 3–23:model
- handoffs (21):
  - step 3: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=1 elapsed=19694ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open de.dennisguse.opentracks; waiting for the app to finish loading; waiting for the app to finish loading]`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
  - step 17: `hybrid: no_progress_loop`
  - step 18: `hybrid: no_progress_loop`
  - step 19: `hybrid: no_progress_loop`
  - step 20: `hybrid: no_progress_loop`
  - step 21: `hybrid: no_progress_loop`
  - step 22: `hybrid: no_progress_loop`
  - step 23: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:50:41.161 I/HopaHybridFallback( 4023): hybrid open_app: de.dennisguse.opentracks
12-30 10:50:47.626 I/HopaHybridMmbert( 4023): http mmbert cands=14 serverMs=203.69 rttMs=213
12-30 10:50:48.751 I/HopaHybridVlm( 4023): http vlm step=1 ms=896 len=82 raw=<think>
12-30 10:50:48.751 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:50:55.320 I/HopaHybridVlm( 4023): http vlm step=2 ms=460 len=82 raw=<think>
12-30 10:50:55.321 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:51:00.854 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=3
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=23 verified=20; timeout=False.
- wall `165.36s` (run `149413 ms`); DeepSeek tokens `230,120` (prompt 221,887, completion 8,233).
- answer: `Step 1 (model): This week's mountain biking activities are Slow day on 15 Oct 2023 (165 minutes) and Active Rest Day on 9 Oct 2023 (30 minutes), for a total of 195 minutes. 195`

## SystemBluetoothTurnOff

**Prompt:** Turn bluetooth off.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=8, hybrid-det=0, hybrid-esc=1, model=7, other=0
- `stepSources`: 0–5:anchors → 6–13:vlm → 14:hybrid-esc → 15–21:model
- handoffs (9):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path`
  - step 10: `anchors+hybrid: anchor_no_path`
  - step 11: `anchors+hybrid: anchor_no_path`
  - step 12: `anchors+hybrid: anchor_no_path`
  - step 13: `anchors+hybrid: anchor_no_path`
  - step 14: `anchors+hybrid: anchor_no_path | hybrid: cycle_detected | hybrid_summary: steps=8/20 det=0 elapsed=40252ms mutations=8 noop=0 waits=0 dup=1 cycles=3; recent=[access Bluetooth settings; skip dup launch com.android.settings; Access Bluetooth settings to turn it…`
- hybrid_logs (key events, tail):
```text
12-30 10:31:44.179 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:31:48.953 I/HopaHybridVlm( 4315): http vlm step=9 ms=792 len=102 raw=<think>
12-30 10:31:54.548 I/HopaHybridVlm( 4315): http vlm step=10 ms=894 len=102 raw=<think>
12-30 10:31:54.550 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:31:59.356 I/HopaHybridVlm( 4315): http vlm step=11 ms=796 len=97 raw=<think>
12-30 10:31:59.356 I/HopaHybridFallback( 4315): vlm act: ui.back
12-30 10:32:04.407 I/HopaHybridVlm( 4315): http vlm step=12 ms=939 len=102 raw=<think>
12-30 10:32:04.409 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:32:09.173 I/HopaHybridVlm( 4315): http vlm step=13 ms=827 len=97 raw=<think>
12-30 10:32:09.173 I/HopaHybridFallback( 4315): vlm act: ui.back
12-30 10:32:12.765 I/HopaHybridFallback( 4315): escalate:cycle_detected step=14
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=20 verified=17; timeout=False.
- wall `116.41s` (run `101144 ms`); DeepSeek tokens `72,432` (prompt 71,973, completion 459).
- answer: `Step 1 (system): Bluetooth is already turned off. Bluetooth is already turned off.`

## SystemBluetoothTurnOffVerify

**Prompt:** Turn bluetooth off.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=8, hybrid-det=0, hybrid-esc=1, model=1, other=0
- `stepSources`: 0–5:anchors → 6–13:vlm → 14:hybrid-esc → 15:model
- handoffs (9):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path`
  - step 10: `anchors+hybrid: anchor_no_path`
  - step 11: `anchors+hybrid: anchor_no_path`
  - step 12: `anchors+hybrid: anchor_no_path`
  - step 13: `anchors+hybrid: anchor_no_path`
  - step 14: `anchors+hybrid: anchor_no_path | hybrid: cycle_detected | hybrid_summary: steps=8/20 det=0 elapsed=37333ms mutations=8 noop=0 waits=0 dup=1 cycles=3; recent=[access Bluetooth settings to turn it off; access Bluetooth settings to turn it off; toggle Bluetooth …`
- hybrid_logs (key events, tail):
```text
12-30 10:57:44.902 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:57:49.458 I/HopaHybridVlm( 4786): http vlm step=9 ms=761 len=102 raw=<think>
12-30 10:57:49.461 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:57:53.489 I/HopaHybridVlm( 4786): http vlm step=10 ms=811 len=101 raw=<think>
12-30 10:57:53.490 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:57:57.768 I/HopaHybridVlm( 4786): http vlm step=11 ms=842 len=101 raw=<think>
12-30 10:57:57.770 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:58:02.283 I/HopaHybridVlm( 4786): http vlm step=12 ms=1256 len=101 raw=<think>
12-30 10:58:02.284 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:58:06.542 I/HopaHybridVlm( 4786): http vlm step=13 ms=926 len=101 raw=<think>
12-30 10:58:06.543 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 10:58:09.488 I/HopaHybridFallback( 4786): escalate:cycle_detected step=14
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=14 verified=14; timeout=False.
- wall `81.64s` (run `64507 ms`); DeepSeek tokens `18,498` (prompt 18,284, completion 214).
- answer: `Step 1 (system): Bluetooth is already off, so nothing needed to change. Bluetooth is already off, so nothing needed to change.`

## SystemBluetoothTurnOn

**Prompt:** Turn bluetooth on.

**Tier & Hybrid trace:**
- path: `Anchor + VLM`; `tier_counts`: anchors=6, mmbert=0, vlm=6, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–5:anchors → 6–11:vlm
- handoffs (6):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path`
  - step 10: `anchors+hybrid: anchor_no_path`
  - step 11: `anchors+hybrid: anchor_no_path`
- hybrid_logs (key events, tail):
```text
12-30 10:54:47.806 I/HopaHybridFallback( 4675): vlm act: ui.launch
12-30 10:54:53.601 I/HopaHybridVlm( 4675): http vlm step=7 ms=814 len=101 raw=<think>
12-30 10:54:53.603 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:54:58.047 I/HopaHybridVlm( 4675): http vlm step=8 ms=824 len=101 raw=<think>
12-30 10:54:58.048 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:55:02.613 I/HopaHybridVlm( 4675): http vlm step=9 ms=861 len=101 raw=<think>
12-30 10:55:02.614 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:55:07.379 I/HopaHybridVlm( 4675): http vlm step=10 ms=1581 len=111 raw=<think>
12-30 10:55:07.380 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 10:55:12.838 I/HopaHybridVlm( 4675): http vlm step=11 ms=1455 len=156 raw=<think>
12-30 10:55:12.840 I/HopaHybridFallback( 4675): vlm done
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=11 verified=10; timeout=False.
- wall `67.4s` (run `51330 ms`); DeepSeek tokens `10,713` (prompt 10,649, completion 64).
- answer: `Step 1 (system): Bluetooth is now enabled. Bluetooth is now on.`

## SystemBluetoothTurnOnVerify

**Prompt:** Turn bluetooth on.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=3, hybrid-det=0, hybrid-esc=1, model=3, other=0
- `stepSources`: 0–5:anchors → 6–8:vlm → 9:hybrid-esc → 10–12:model
- handoffs (4):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=0 elapsed=15591ms mutations=2 noop=1 waits=0 dup=1 cycles=0; recent=[open target app; access Bluetooth settings to turn it on; skip dup launch com.android.settings]`
- hybrid_logs (key events, tail):
```text
12-30 10:53:52.876 I/HopaHybridMmbert( 4023): http mmbert cands=19 serverMs=282.57 rttMs=294
12-30 10:53:54.022 I/HopaHybridVlm( 4023): http vlm step=6 ms=871 len=89 raw=<think>
12-30 10:53:54.023 I/HopaHybridFallback( 4023): vlm act: ui.launch
12-30 10:53:59.799 I/HopaHybridVlm( 4023): http vlm step=7 ms=862 len=101 raw=<think>
12-30 10:53:59.802 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:54:04.090 I/HopaHybridVlm( 4023): http vlm step=8 ms=795 len=117 raw=<think>
12-30 10:54:08.164 I/HopaHybridVlm( 4023): http vlm step=9 ms=773 len=116 raw=<think>
12-30 10:54:08.165 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=9
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=11 verified=9; timeout=False.
- wall `69.46s` (run `53022 ms`); DeepSeek tokens `34,512` (prompt 34,150, completion 362).
- answer: `Step 1 (system): Bluetooth is now turned on. Bluetooth is now turned on.`

## SystemBrightnessMax

**Prompt:** Turn brightness to the max value.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=3, hybrid-det=0, hybrid-esc=1, model=6, other=0
- `stepSources`: 0–5:anchors → 6–8:vlm → 9:hybrid-esc → 10–15:model
- handoffs (4):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=0 elapsed=17405ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open target app; waiting for the settings menu to load; waiting for the settings menu to load]`
- hybrid_logs (key events, tail):
```text
12-30 10:33:32.224 I/HopaHybridMmbert( 4315): http mmbert cands=19 serverMs=274.89 rttMs=285
12-30 10:33:33.371 I/HopaHybridVlm( 4315): http vlm step=6 ms=894 len=89 raw=<think>
12-30 10:33:33.372 I/HopaHybridFallback( 4315): vlm act: ui.launch
12-30 10:33:39.038 I/HopaHybridVlm( 4315): http vlm step=7 ms=731 len=82 raw=<think>
12-30 10:33:39.039 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 10:33:44.655 I/HopaHybridVlm( 4315): http vlm step=8 ms=736 len=82 raw=<think>
12-30 10:33:44.655 I/HopaHybridFallback( 4315): vlm act: ui.wait
12-30 10:33:49.338 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=9
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=14 verified=11; timeout=False.
- wall `85.82s` (run `69918 ms`); DeepSeek tokens `58,607` (prompt 58,069, completion 538).
- answer: `Step 1 (system): Brightness is now set to the maximum, 100%. Brightness is set to the maximum, 100%.`

## SystemBrightnessMaxVerify

**Prompt:** Turn brightness to the max value.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=3, hybrid-det=0, hybrid-esc=1, model=3, other=0
- `stepSources`: 0–5:anchors → 6–8:vlm → 9:hybrid-esc → 10–12:model
- handoffs (4):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=0 elapsed=17719ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open target app; waiting for the settings menu to load; waiting for the settings menu to load]`
- hybrid_logs (key events, tail):
```text
12-30 10:58:58.657 I/HopaHybridMmbert( 4786): http mmbert cands=19 serverMs=231.03 rttMs=243
12-30 10:58:59.749 I/HopaHybridVlm( 4786): http vlm step=6 ms=873 len=89 raw=<think>
12-30 10:58:59.750 I/HopaHybridFallback( 4786): vlm act: ui.launch
12-30 10:59:05.743 I/HopaHybridVlm( 4786): http vlm step=7 ms=825 len=82 raw=<think>
12-30 10:59:05.744 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:59:11.375 I/HopaHybridVlm( 4786): http vlm step=8 ms=746 len=82 raw=<think>
12-30 10:59:11.376 I/HopaHybridFallback( 4786): vlm act: ui.wait
12-30 10:59:16.130 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=9
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=11 verified=11; timeout=False.
- wall `73.57s` (run `57086 ms`); DeepSeek tokens `38,968` (prompt 38,638, completion 330).
- answer: `Step 1 (system): Brightness was already at its maximum, 100%. Brightness is at its maximum, 100%.`

## SystemBrightnessMin

**Prompt:** Turn brightness to the min value.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=3, hybrid-det=0, hybrid-esc=1, model=5, other=0
- `stepSources`: 0–5:anchors → 6–8:vlm → 9:hybrid-esc → 10–14:model
- handoffs (4):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=0 elapsed=17652ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open target app; waiting for the brightness slider to appear; wait for the brightness slider to app…`
- hybrid_logs (key events, tail):
```text
12-30 10:55:59.284 I/HopaHybridMmbert( 4675): http mmbert cands=19 serverMs=257.82 rttMs=270
12-30 10:56:00.416 I/HopaHybridVlm( 4675): http vlm step=6 ms=865 len=89 raw=<think>
12-30 10:56:00.417 I/HopaHybridFallback( 4675): vlm act: ui.launch
12-30 10:56:06.186 I/HopaHybridVlm( 4675): http vlm step=7 ms=740 len=88 raw=<think>
12-30 10:56:06.187 I/HopaHybridFallback( 4675): vlm act: ui.wait
12-30 10:56:11.958 I/HopaHybridVlm( 4675): http vlm step=8 ms=757 len=85 raw=<think>
12-30 10:56:11.959 I/HopaHybridFallback( 4675): vlm act: ui.wait
12-30 10:56:16.664 I/HopaHybridFallback( 4675): escalate:no_progress_loop step=9
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=13 verified=11; timeout=False.
- wall `83.74s` (run `67112 ms`); DeepSeek tokens `54,696` (prompt 54,258, completion 438).
- answer: `Step 1 (system): Brightness is now set to its minimum value of 0%. Brightness is now set to its minimum value of 0%.`

## SystemBrightnessMinVerify

**Prompt:** Turn brightness to the min value.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=3, hybrid-det=0, hybrid-esc=1, model=6, other=0
- `stepSources`: 0–5:anchors → 6–8:vlm → 9:hybrid-esc → 10–15:model
- handoffs (4):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=0 elapsed=17900ms mutations=1 noop=0 waits=2 dup=0 cycles=0; recent=[open target app; waiting for the brightness slider to appear; wait for the brightness slider to app…`
- hybrid_logs (key events, tail):
```text
12-30 10:55:05.770 I/HopaHybridMmbert( 4023): http mmbert cands=19 serverMs=236.47 rttMs=251
12-30 10:55:07.316 I/HopaHybridVlm( 4023): http vlm step=6 ms=1305 len=89 raw=<think>
12-30 10:55:07.317 I/HopaHybridFallback( 4023): vlm act: ui.launch
12-30 10:55:12.961 I/HopaHybridVlm( 4023): http vlm step=7 ms=665 len=88 raw=<think>
12-30 10:55:12.961 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:55:18.742 I/HopaHybridVlm( 4023): http vlm step=8 ms=789 len=85 raw=<think>
12-30 10:55:18.742 I/HopaHybridFallback( 4023): vlm act: ui.wait
12-30 10:55:23.414 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=9
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=14 verified=12; timeout=False.
- wall `89.93s` (run `74004 ms`); DeepSeek tokens `68,886` (prompt 68,079, completion 807).
- answer: `Step 1 (system): Brightness is already at its minimum, 0%, in Display settings. Brightness is already at its minimum, 0%, in Display settings.`

## SystemCopyToClipboard

**Prompt:** Copy the following text to the clipboard: Tracking #: 5K672F4C

**Tier & Hybrid trace:**
- path: `VLM + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=2, hybrid-det=0, hybrid-esc=0, model=15, other=0
- `stepSources`: 0–1:vlm → 2–16:model
- handoffs (15):
  - step 2: `hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=0 elapsed=13249ms mutations=2 noop=0 waits=0 dup=1 cycles=0; recent=[access app drawer to find Clipper app; skip dup launch com.android.settings]`
  - step 3: `hybrid: no_progress_loop`
  - step 4: `hybrid: no_progress_loop`
  - step 5: `hybrid: no_progress_loop`
  - step 6: `hybrid: no_progress_loop`
  - step 7: `hybrid: no_progress_loop`
  - step 8: `hybrid: no_progress_loop`
  - step 9: `hybrid: no_progress_loop`
  - step 10: `hybrid: no_progress_loop`
  - step 11: `hybrid: no_progress_loop`
  - step 12: `hybrid: no_progress_loop`
  - step 13: `hybrid: no_progress_loop`
  - step 14: `hybrid: no_progress_loop`
  - step 15: `hybrid: no_progress_loop`
  - step 16: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:34:44.478 I/HopaHybridMmbert( 4315): http mmbert cands=19 serverMs=247.36 rttMs=259
12-30 10:34:46.359 I/HopaHybridVlm( 4315): http vlm step=0 ms=1635 len=111 raw=<think>
12-30 10:34:46.360 I/HopaHybridFallback( 4315): vlm act: ui.launch
12-30 10:34:52.317 I/HopaHybridVlm( 4315): http vlm step=1 ms=950 len=111 raw=<think>
12-30 10:34:57.465 I/HopaHybridVlm( 4315): http vlm step=2 ms=786 len=111 raw=<think>
12-30 10:34:57.467 I/HopaHybridFallback( 4315): escalate:no_progress_loop step=2
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=16 verified=15; timeout=False.
- wall `124.57s` (run `108622 ms`); DeepSeek tokens `143,679` (prompt 140,506, completion 3,173).
- answer: `Step 1 (model): Copied the text to the clipboard. Copied "Tracking #: 5K672F4C" to the clipboard.`

## SystemWifiTurnOff

**Prompt:** Turn wifi off.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=8, hybrid-det=0, hybrid-esc=1, model=1, other=0
- `stepSources`: 0–5:anchors → 6–13:vlm → 14:hybrid-esc → 15:model
- handoffs (9):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path`
  - step 10: `anchors+hybrid: anchor_no_path`
  - step 11: `anchors+hybrid: anchor_no_path`
  - step 12: `anchors+hybrid: anchor_no_path`
  - step 13: `anchors+hybrid: anchor_no_path`
  - step 14: `anchors+hybrid: anchor_no_path | hybrid: cycle_detected | hybrid_summary: steps=8/20 det=0 elapsed=42746ms mutations=8 noop=0 waits=0 dup=1 cycles=3; recent=[Access internet settings to manage Wi-Fi; toggle Wi-Fi off; toggle Wi-Fi off; toggle Wi-Fi off; toggl…`
- hybrid_logs (key events, tail):
```text
12-30 11:00:26.997 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:00:33.382 I/HopaHybridVlm( 4786): http vlm step=9 ms=1302 len=78 raw=<think>
12-30 11:00:33.384 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:00:38.901 I/HopaHybridVlm( 4786): http vlm step=10 ms=916 len=78 raw=<think>
12-30 11:00:38.903 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:00:43.710 I/HopaHybridVlm( 4786): http vlm step=11 ms=878 len=78 raw=<think>
12-30 11:00:43.713 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:00:48.731 I/HopaHybridVlm( 4786): http vlm step=12 ms=838 len=78 raw=<think>
12-30 11:00:48.733 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:00:53.448 I/HopaHybridVlm( 4786): http vlm step=13 ms=910 len=78 raw=<think>
12-30 11:00:53.450 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:00:57.396 I/HopaHybridFallback( 4786): escalate:cycle_detected step=14
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=14 verified=12; timeout=False.
- wall `87.8s` (run `71776 ms`); DeepSeek tokens `18,746` (prompt 18,628, completion 118).
- answer: `Step 1 (system): Wi-Fi is already off on this phone, so there was nothing to switch. Wi-Fi is already off on this phone, so there was nothing to switch.`

## SystemWifiTurnOffVerify

**Prompt:** Turn wifi off.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=6, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=1
- `stepSources`: 0–5:anchors → 6:say
- handoffs (1):
  - step 6: `anchors: com.android.settings is not in front`

**Result:**
- reward `1.0` ✅; HOPA `ok=False` `source=GRAPH`; executed=6 verified=6; timeout=False.
- wall `38.82s` (run `21920 ms`); DeepSeek tokens `0` (prompt 0, completion 0).
- error: `E_BLOCKED` — no graph for this goal
- answer: `I only have graphs for a few apps. Switch Steps to Auto or Model for this goal.`

## SystemWifiTurnOn

**Prompt:** Turn wifi on.

**Tier & Hybrid trace:**
- path: `Anchor`; `tier_counts`: anchors=6, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=1
- `stepSources`: 0–5:anchors → 6:say
- handoffs (1):
  - step 6: `anchors: com.android.settings is not in front`

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=GRAPH`; executed=6 verified=6; timeout=False.
- wall `38.92s` (run `22645 ms`); DeepSeek tokens `0` (prompt 0, completion 0).
- error: `E_BLOCKED` — no graph for this goal
- answer: `I only have graphs for a few apps. Switch Steps to Auto or Model for this goal.`

## SystemWifiTurnOnVerify

**Prompt:** Turn wifi on.

**Tier & Hybrid trace:**
- path: `Anchor + VLM`; `tier_counts`: anchors=6, mmbert=0, vlm=4, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: 0–5:anchors → 6–9:vlm
- handoffs (4):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path`
- hybrid_logs (key events, tail):
```text
12-30 10:37:14.228 I/HopaHybridMmbert( 4315): http mmbert cands=19 serverMs=228.98 rttMs=240
12-30 10:37:15.381 I/HopaHybridVlm( 4315): http vlm step=6 ms=908 len=89 raw=<think>
12-30 10:37:15.382 I/HopaHybridFallback( 4315): vlm act: ui.launch
12-30 10:37:21.248 I/HopaHybridVlm( 4315): http vlm step=7 ms=870 len=113 raw=<think>
12-30 10:37:21.250 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:37:25.791 I/HopaHybridVlm( 4315): http vlm step=8 ms=836 len=114 raw=<think>
12-30 10:37:25.793 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:37:31.565 I/HopaHybridVlm( 4315): http vlm step=9 ms=905 len=160 raw=<think>
12-30 10:37:31.567 I/HopaHybridFallback( 4315): vlm done
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=9 verified=7; timeout=False.
- wall `57.3s` (run `41309 ms`); DeepSeek tokens `10,686` (prompt 10,637, completion 49).
- answer: `Step 1 (system): Wi-Fi is already on and connected to AndroidWifi Wi-Fi is on and connected to AndroidWifi.`

## TasksCompletedTasksForDate

**Prompt:** Which tasks have I completed for October 19 in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=5, mmbert=0, vlm=3, hybrid-det=0, hybrid-esc=1, model=20, other=0
- `stepSources`: 0–4:anchors → 5–7:vlm → 8:hybrid-esc → 9–28:model
- handoffs (4):
  - step 5: `anchors+hybrid: anchor_error`
  - step 6: `anchors+hybrid: anchor_error`
  - step 7: `anchors+hybrid: anchor_error`
  - step 8: `anchors+hybrid: anchor_error | hybrid: no_progress_loop | hybrid_summary: steps=3/20 det=0 elapsed=17198ms mutations=1 noop=2 waits=0 dup=3 cycles=0; recent=[scroll down to view more tasks; scroll down to view more tasks; scroll down to view more tasks]`
- hybrid_logs (key events, tail):
```text
12-30 11:01:56.173 I/HopaHybridMmbert( 4786): http mmbert cands=45 serverMs=590.38 rttMs=603
12-30 11:01:57.268 I/HopaHybridVlm( 4786): http vlm step=5 ms=878 len=96 raw=<think>
12-30 11:01:57.269 I/HopaHybridFallback( 4786): vlm act: ui.scroll
12-30 11:02:03.240 I/HopaHybridVlm( 4786): http vlm step=6 ms=850 len=96 raw=<think>
12-30 11:02:03.241 I/HopaHybridFallback( 4786): vlm act: ui.scroll
12-30 11:02:08.367 I/HopaHybridVlm( 4786): http vlm step=7 ms=826 len=96 raw=<think>
12-30 11:02:08.367 I/HopaHybridFallback( 4786): vlm act: ui.scroll
12-30 11:02:12.764 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=8
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=27 verified=22; timeout=False.
- wall `208.18s` (run `191973 ms`); DeepSeek tokens `240,209` (prompt 233,568, completion 6,641).
- answer: `Step 1 (tasks): The completed tasks for October 19 are: Follow up on support tickets, Plan team outing, Organize movie night. Follow up on support tickets, Plan team outing, Organize movie night`

## TasksDueNextWeek

**Prompt:** How many tasks do I have due next week in Tasks app? Assume the week starts from Monday. Express your answer as a single integer.

**Tier & Hybrid trace:**
- path: `Hybrid + Remote`; `tier_counts`: anchors=0, mmbert=0, vlm=0, hybrid-det=1, hybrid-esc=0, model=7, other=0
- `stepSources`: 0:hybrid-det → 1–7:model
- handoffs (7):
  - step 1: `hybrid: unsatisfied_fields | hybrid_summary: steps=0/20 det=1 elapsed=8565ms mutations=1 noop=0 waits=0 dup=1 cycles=0; recent=[open org.tasks]; params={date=2026-12-30}`
  - step 2: `hybrid: unsatisfied_fields`
  - step 3: `hybrid: unsatisfied_fields`
  - step 4: `hybrid: unsatisfied_fields`
  - step 5: `hybrid: unsatisfied_fields`
  - step 6: `hybrid: unsatisfied_fields`
  - step 7: `hybrid: unsatisfied_fields`
- hybrid_logs (key events, tail):
```text
12-30 10:57:52.382 I/HopaHybridFallback( 4675): hybrid open_app: org.tasks
12-30 10:57:59.794 I/HopaHybridMmbert( 4675): http mmbert cands=45 serverMs=682.17 rttMs=694
12-30 10:58:00.941 I/HopaHybridVlm( 4675): http vlm step=1 ms=887 len=85 raw=<think>
12-30 10:58:00.946 I/HopaHybridFallback( 4675): escalate:unsatisfied_fields step=1
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=7 verified=4; timeout=False.
- wall `114.46s` (run `99277 ms`); DeepSeek tokens `82,024` (prompt 77,182, completion 4,842).
- answer: `Step 1 (model): 0 0`

## TasksDueOnDate

**Prompt:** What tasks do I have due the Monday after next in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=2, mmbert=0, vlm=14, hybrid-det=0, hybrid-esc=0, model=3, other=0
- `stepSources`: 0–8:vlm → 9:model → 10–11:anchors → 12–16:vlm → 17–18:model
- handoffs (3):
  - step 9: `hybrid: cycle_detected | hybrid_summary: steps=9/20 det=0 elapsed=46546ms mutations=8 noop=0 waits=0 dup=1 cycles=3; recent=[confirm the selected date and time for the event; Select July 2, 2023, to check the current date; View the current date displayed on t…`
  - step 17: `hybrid: no_progress_loop | hybrid_summary: steps=5/20 det=0 elapsed=28421ms mutations=2 noop=2 waits=0 dup=1 cycles=0; recent=[access search to find tasks due on July 17, 2023; search for tasks due on July 17, 2023; search for tasks due on July 17, 2023; open…`
  - step 18: `hybrid: no_progress_loop`
- hybrid_logs (key events, tail):
```text
12-30 10:58:13.067 I/HopaHybridMmbert( 4023): http mmbert cands=42 serverMs=534.65 rttMs=547
12-30 10:58:14.230 I/HopaHybridVlm( 4023): http vlm step=0 ms=937 len=109 raw=<think>
12-30 10:58:14.233 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:58:20.536 I/HopaHybridVlm( 4023): http vlm step=1 ms=953 len=98 raw=<think>
12-30 10:58:20.539 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:58:26.295 I/HopaHybridVlm( 4023): http vlm step=2 ms=638 len=119 raw=<think>
12-30 10:58:26.298 I/HopaHybridFallback( 4023): vlm act: ui.type
12-30 10:58:31.744 I/HopaHybridVlm( 4023): http vlm step=3 ms=1050 len=115 raw=<think>
12-30 10:58:31.746 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:58:36.557 I/HopaHybridVlm( 4023): http vlm step=4 ms=506 len=74 raw=<think>
12-30 10:58:36.558 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:58:40.935 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=5
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=16 verified=13; timeout=False.
- wall `124.59s` (run `107632 ms`); DeepSeek tokens `55,063` (prompt 52,536, completion 2,527).
- answer: `Step 1 (model): The phone's current date is Wednesday, July 5, 2023 (shown in the Calendar's "Go to today" view). Step 2 (tasks): Done: My Tasks list grouped by due date (incomplete tasks). Step 3 (model): There are no tasks due July 17, 2023 — the search shows "There are no tasks here." No tasks are due the Monday after next (July 17, 2023) — the list is empty.`

## TasksHighPriorityTasks

**Prompt:** What are my high priority tasks in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=5, mmbert=0, vlm=5, hybrid-det=0, hybrid-esc=1, model=17, other=0
- `stepSources`: 0–4:anchors → 5–9:vlm → 10:hybrid-esc → 11–27:model
- handoffs (6):
  - step 5: `anchors+hybrid: anchor_error`
  - step 6: `anchors+hybrid: anchor_error`
  - step 7: `anchors+hybrid: anchor_error`
  - step 8: `anchors+hybrid: anchor_error`
  - step 9: `anchors+hybrid: anchor_error`
  - step 10: `anchors+hybrid: anchor_error | hybrid: unsatisfied_fields | hybrid_summary: steps=5/20 det=0 elapsed=29145ms mutations=5 noop=0 waits=0 dup=1 cycles=2; recent=[short reason; flag high-priority task; Review performance metrics is marked with a red checkbox, in…`
- hybrid_logs (key events, tail):
```text
12-30 10:38:21.815 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:38:27.095 I/HopaHybridVlm( 4315): http vlm step=6 ms=848 len=85 raw=<think>
12-30 10:38:27.097 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:38:33.575 I/HopaHybridVlm( 4315): http vlm step=7 ms=978 len=158 raw=<think>
12-30 10:38:33.577 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:38:38.846 I/HopaHybridVlm( 4315): http vlm step=8 ms=921 len=148 raw=<think>
12-30 10:38:43.968 I/HopaHybridVlm( 4315): http vlm step=9 ms=650 len=144 raw=<think>
12-30 10:38:43.971 I/HopaHybridFallback( 4315): vlm act: ui.tap
12-30 10:38:49.195 I/HopaHybridVlm( 4315): http vlm step=10 ms=709 len=224 raw=<think>
12-30 10:38:49.197 I/HopaHybridFallback( 4315): escalate:unsatisfied_fields step=10
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=26 verified=26; timeout=False.
- wall `208.22s` (run `191317 ms`); DeepSeek tokens `180,820` (prompt 175,583, completion 5,237).
- answer: `Step 1 (tasks): Review performance metrics Review performance metrics`

## TasksHighPriorityTasksDueOnDate

**Prompt:** Which tasks with high priority are due October 23 in the Tasks app? Answer with the title only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=5, mmbert=0, vlm=4, hybrid-det=0, hybrid-esc=1, model=26, other=0
- `stepSources`: 0–4:anchors → 5–8:vlm → 9:hybrid-esc → 10–35:model
- handoffs (5):
  - step 5: `anchors+hybrid: anchor_error`
  - step 6: `anchors+hybrid: anchor_error`
  - step 7: `anchors+hybrid: anchor_error`
  - step 8: `anchors+hybrid: anchor_error`
  - step 9: `anchors+hybrid: anchor_error | hybrid: no_progress_loop | hybrid_summary: steps=4/20 det=0 elapsed=23116ms mutations=2 noop=2 waits=0 dup=2 cycles=0; recent=[access search to find tasks due on October 23, 2026; search for tasks due on October 23, 2026; short …`
- hybrid_logs (key events, tail):
```text
12-30 11:05:29.900 I/HopaHybridMmbert( 4786): http mmbert cands=45 serverMs=668.06 rttMs=677
12-30 11:05:31.179 I/HopaHybridVlm( 4786): http vlm step=5 ms=1033 len=112 raw=<think>
12-30 11:05:31.183 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:05:37.618 I/HopaHybridVlm( 4786): http vlm step=6 ms=1062 len=125 raw=<think>
12-30 11:05:37.620 I/HopaHybridFallback( 4786): vlm act: ui.type
12-30 11:05:43.034 I/HopaHybridVlm( 4786): http vlm step=7 ms=882 len=74 raw=<think>
12-30 11:05:43.035 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:05:48.162 I/HopaHybridVlm( 4786): http vlm step=8 ms=850 len=74 raw=<think>
12-30 11:05:48.164 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:05:52.332 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=9
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=35 verified=32; timeout=False.
- wall `289.84s` (run `274029 ms`); DeepSeek tokens `315,841` (prompt 300,853, completion 14,988).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (tasks): I stopped: this turn reached its 300000-token budget.`

## TasksIncompleteTasksOnDate

**Prompt:** What incomplete tasks do I have still have to do by October 15 in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list.

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=2, mmbert=0, vlm=5, hybrid-det=0, hybrid-esc=0, model=9, other=0
- `stepSources`: 0–1:anchors → 2–6:vlm → 7–15:model
- handoffs (9):
  - step 7: `hybrid: cycle_detected | hybrid_summary: steps=5/20 det=0 elapsed=32456ms mutations=5 noop=0 waits=0 dup=1 cycles=3; recent=[View incomplete tasks due on or before October 15, 2023; view incomplete tasks due on or before October 15, 2023; short reason; View i…`
  - step 8: `hybrid: cycle_detected`
  - step 9: `hybrid: cycle_detected`
  - step 10: `hybrid: cycle_detected`
  - step 11: `hybrid: cycle_detected`
  - step 12: `hybrid: cycle_detected`
  - step 13: `hybrid: cycle_detected`
  - step 14: `hybrid: cycle_detected`
  - step 15: `hybrid: cycle_detected`
- hybrid_logs (key events, tail):
```text
12-30 11:00:05.554 I/HopaHybridMmbert( 4675): http mmbert cands=42 serverMs=718.94 rttMs=731
12-30 11:00:06.783 I/HopaHybridVlm( 4675): http vlm step=0 ms=997 len=117 raw=<think>
12-30 11:00:06.785 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:00:13.422 I/HopaHybridVlm( 4675): http vlm step=1 ms=1025 len=117 raw=<think>
12-30 11:00:13.424 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:00:20.624 I/HopaHybridVlm( 4675): http vlm step=2 ms=883 len=74 raw=<think>
12-30 11:00:20.626 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:00:25.771 I/HopaHybridVlm( 4675): http vlm step=3 ms=672 len=118 raw=<think>
12-30 11:00:25.772 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:00:33.378 I/HopaHybridVlm( 4675): http vlm step=4 ms=1131 len=74 raw=<think>
12-30 11:00:33.380 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:00:37.274 I/HopaHybridFallback( 4675): escalate:cycle_detected step=5
```

**Result:**
- reward `1.0` ✅; HOPA `ok=True` `source=SCENARIO`; executed=14 verified=12; timeout=False.
- wall `130.74s` (run `113622 ms`); DeepSeek tokens `111,143` (prompt 106,565, completion 4,578).
- answer: `Step 1 (tasks): Done: My Tasks list grouped by due date (incomplete tasks). Step 2 (model): Organize movie night, Plan team outing, Follow up on support tickets. Organize movie night, Plan team outing, Follow up on support tickets`

## TurnOffWifiAndTurnOnBluetooth

**Prompt:** Turn off WiFi, then enable bluetooth

**Tier & Hybrid trace:**
- path: `Anchor + VLM + Remote`; `tier_counts`: anchors=6, mmbert=0, vlm=5, hybrid-det=0, hybrid-esc=1, model=31, other=0
- `stepSources`: 0–5:anchors → 6–10:vlm → 11:hybrid-esc → 12–42:model
- handoffs (6):
  - step 6: `anchors+hybrid: anchor_no_path`
  - step 7: `anchors+hybrid: anchor_no_path`
  - step 8: `anchors+hybrid: anchor_no_path`
  - step 9: `anchors+hybrid: anchor_no_path`
  - step 10: `anchors+hybrid: anchor_no_path`
  - step 11: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=5/20 det=0 elapsed=24434ms mutations=3 noop=2 waits=0 dup=2 cycles=0; recent=[open target app; Access network settings to manage Wi-Fi; Access Internet settings to manage Wi-Fi;…`
- hybrid_logs (key events, tail):
```text
12-30 10:59:38.530 I/HopaHybridMmbert( 4023): http mmbert cands=19 serverMs=238.72 rttMs=250
12-30 10:59:39.632 I/HopaHybridVlm( 4023): http vlm step=6 ms=844 len=89 raw=<think>
12-30 10:59:39.633 I/HopaHybridFallback( 4023): vlm act: ui.launch
12-30 10:59:46.140 I/HopaHybridVlm( 4023): http vlm step=7 ms=1643 len=101 raw=<think>
12-30 10:59:46.142 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:59:51.643 I/HopaHybridVlm( 4023): http vlm step=8 ms=1650 len=102 raw=<think>
12-30 10:59:51.646 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 10:59:57.456 I/HopaHybridVlm( 4023): http vlm step=9 ms=930 len=78 raw=<think>
12-30 10:59:57.457 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 11:00:00.593 I/HopaHybridVlm( 4023): http vlm step=10 ms=903 len=78 raw=<think>
12-30 11:00:00.596 I/HopaHybridFallback( 4023): vlm act: ui.tap
12-30 11:00:02.712 I/HopaHybridFallback( 4023): escalate:no_progress_loop step=11
```

**Result:**
- reward `0.5` 🟡; HOPA `ok=False` `source=SCENARIO`; executed=37 verified=35; timeout=False.
- wall `263.46s` (run `246694 ms`); DeepSeek tokens `310,452` (prompt 304,043, completion 6,409).
- error: `E_BUDGET` — per-turn token budget reached
- answer: `Step 1 (system): I stopped: this turn reached its 300000-token budget.`

## TurnOnWifiAndOpenApp

**Prompt:** Turn on Wifi, then open the dialer app

**Tier & Hybrid trace:**
- path: `Other only`; `tier_counts`: anchors=0, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=1
- `stepSources`: 0:say
- handoffs: 0

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=GRAPH`; executed=0 verified=0; timeout=False.
- wall `16.49s` (run `1060 ms`); DeepSeek tokens `0` (prompt 0, completion 0).
- error: `E_BLOCKED` — no graph for this goal
- answer: `I only have graphs for a few apps. Switch Steps to Auto or Model for this goal.`

## VlcCreatePlaylist

**Prompt:** Create a playlist titled "Mystery and Thrills Series" with the following files in VLC (located in Internal Memory/VLCVideos), in order: highlight_33_HD_2023_07_12.mp4, 99pe_moment_11_HD.mp4

**Tier & Hybrid trace:**
- path: `Anchor + mmBERT + VLM + Remote`; `tier_counts`: anchors=11, mmbert=1, vlm=3, hybrid-det=0, hybrid-esc=2, model=14, other=0
- `stepSources`: 0–10:anchors → 11–12:vlm → 13:hybrid-esc → 14–22:model → 23:mmbert → 24:vlm → 25:hybrid-esc → 26–30:model
- handoffs (6):
  - step 11: `anchors+hybrid: anchor_error`
  - step 12: `anchors+hybrid: anchor_error`
  - step 13: `anchors+hybrid: anchor_error | hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=0 elapsed=8233ms mutations=0 noop=2 waits=0 dup=1 cycles=0; recent=[skip dup launch org.videolan.vlc; short reason]; params={title=Mystery and Thrills Series}`
  - step 23: `anchors+hybrid: anchor_no_path`
  - step 24: `anchors+hybrid: anchor_no_path`
  - step 25: `anchors+hybrid: anchor_no_path | hybrid: no_progress_loop | hybrid_summary: steps=2/20 det=0 elapsed=8021ms mutations=1 noop=1 waits=0 dup=1 cycles=0; recent=[File: 99pe_moment_11_HD.mp4, File size: 0.92 MB | browser_co; skip dup launch org.videolan.vlc]; par…`
- hybrid_logs (key events, tail):
```text
12-30 11:10:37.847 I/HopaHybridMmbert( 4786): http mmbert cands=15 serverMs=187.38 rttMs=198
12-30 11:10:38.932 I/HopaHybridVlm( 4786): http vlm step=11 ms=880 len=109 raw=<think>
12-30 11:10:42.940 I/HopaHybridVlm( 4786): http vlm step=12 ms=845 len=74 raw=<think>
12-30 11:10:42.942 I/HopaHybridFallback( 4786): vlm act: ui.tap
12-30 11:10:45.881 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=13
12-30 11:11:34.498 I/HopaHybridMmbert( 4786): http mmbert cands=27 serverMs=510.03 rttMs=521
12-30 11:11:34.503 I/HopaHybridFallback( 4786): mmbert act: File: 99pe_moment_11_HD.mp4, File size: 0.92 MB  p=0.90 logit=-6.46
12-30 11:11:37.373 I/HopaHybridMmbert( 4786): http mmbert cands=7 serverMs=103.86 rttMs=114
12-30 11:11:38.541 I/HopaHybridVlm( 4786): http vlm step=1 ms=927 len=102 raw=<think>
12-30 11:11:41.994 I/HopaHybridVlm( 4786): http vlm step=2 ms=828 len=141 raw=<think>
12-30 11:11:41.995 I/HopaHybridFallback( 4786): escalate:no_progress_loop step=2
```

**Result:**
- reward `0.0` ❌; HOPA `ok=True` `source=SCENARIO`; executed=27 verified=24; timeout=False.
- wall `147.02s` (run `131158 ms`); DeepSeek tokens `142,314` (prompt 140,357, completion 1,957).
- answer: `Step 1 (vlc): I created the playlist "Mystery and Thrills Series" with highlight_33_HD_2023_07_12.mp4 added to it. Step 2 (vlc): Added 99pe_moment_11_HD.mp4 to the "Mystery and Thrills Series" playlist in VLC, which returned to the VLCVideos list after the dialog closed. Created the playlist "Mystery and Thrills Series" in VLC with highlight_33_HD_2023_07_12.mp4 followed by 99pe_moment_11_HD.mp4,…`

## VlcCreateTwoPlaylists

**Prompt:** Create a playlist titled "Mystery and Thrills Series" with the following files in VLC (located in Internal Memory/VLCVideos), in order: highlight_33_HD_2023_07_12.mp4, 99pe_moment_11_HD.mp4. And then, create a playlist titled "Ultimate Fails Marathon" with the following files in VLC, in order: iRhb_episode_40_4K.mp4, 2023_08_30_moment_39_export.mp4, moment_66_4K_Ge66.mp4.

**Tier & Hybrid trace:**
- path: `None (0 steps / E_TIMEOUT)`; `tier_counts`: anchors=0, mmbert=0, vlm=0, hybrid-det=0, hybrid-esc=0, model=0, other=0
- `stepSources`: none
- handoffs: 0
- hybrid_logs (key events, tail):
```text
12-30 11:07:36.528 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:07:40.590 I/HopaHybridVlm( 4675): http vlm step=6 ms=931 len=86 raw=<think>
12-30 11:07:40.592 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:07:44.688 I/HopaHybridVlm( 4675): http vlm step=7 ms=938 len=98 raw=<think>
12-30 11:07:44.689 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:07:48.414 I/HopaHybridVlm( 4675): http vlm step=8 ms=1039 len=132 raw=<think>
12-30 11:07:48.415 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:07:52.430 I/HopaHybridVlm( 4675): http vlm step=9 ms=961 len=100 raw=<think>
12-30 11:07:52.432 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:07:56.231 I/HopaHybridVlm( 4675): http vlm step=10 ms=935 len=98 raw=<think>
12-30 11:07:56.232 I/HopaHybridFallback( 4675): vlm act: ui.tap
12-30 11:07:58.801 I/HopaHybridFallback( 4675): escalate:cycle_detected step=11
```

**Result:**
- reward `0.0` ❌; HOPA `ok=False` `source=SCENARIO`; executed=0 verified=0; timeout=False.
- wall `375.57s` (run `360014 ms`); DeepSeek tokens `0` (prompt 0, completion 0).
- error: `E_TIMEOUT` — the turn ran out of time
- answer: `I stopped after 6 minutes.`
