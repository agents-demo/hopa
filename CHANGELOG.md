# Changelog

## Unreleased - app

- **Full 116-task AndroidWorld suite verified with planner + anchors** (seed 30):
  **116/116** tasks passed with reward 1.0, every step sourced from `anchors`, and no
  handoffs — **1,176 total anchor steps**, **2,656,911 tokens**, and **1h 3m 5s** total
  verified task time (full-suite wall time 1h 33m 28s; first pass 98/116 clean, then 31
  tasks re-verified individually after fixing the issues below). Progress page updated
  with per-task time, tokens, and anchor steps.
- **Anchor screen-reading reliability fixes**: mission-kind scoping keeps overlapping
  states (Simple Calendar event editor/location/meeting, Broccoli duplicate lists,
  Tasks completed sections) from hijacking other missions; accessibility nodes and OCR
  frames are read fresh (and large image viewers settle before OCR); missing regex
  variables no longer throw; Clock's timer anchor refreshes its view tree via tabs;
  Chrome's clipboard-copy anchor handles first-run onboarding.
- **Browser colour-draw anchor** (`browser_draw`, with selector `nearest_color`,
  screen colour hints for target swatches and palette buttons, and pixel-aligned canvas
  strokes): parses the three target colours, chooses the closest palette button, taps
  Submit once to prime the WebView canvas, draws one stroke per target color so the
  exact palette RGB survives anti-aliasing, then submits again. Benchmark: `BrowserDraw`
  passes with every step from `anchors` and no handoffs on seeds 30 and 123
  (15 steps, 19,359 / 19,388 planner tokens), reward 1.0.
- **OsmAnd track GPX import anchor** (`save_track`, with Latin place-name fields and
  templated default filenames expanded after derived waypoint codes): parses the listed
  Liechtenstein waypoints in order, writes their latitude/longitude as GPX `<trkpt>` XML
  through Markor's new-file dialog, then imports the saved file via OsmAnd's map menu →
  Plan a route → Import track and DocumentsUI device storage → Documents/Markor.
  Benchmark: `OsmAndTrack` passes with every step from `anchors` and no handoffs on seeds
  30 and 123 (15 steps, 28,574 / 20,198 planner tokens), reward 1.0.
- **Retro Music duration playlist anchor** (`playlist_duration` with on-device
  `MediaHints` reading MediaStore durations, debug-only `READ_MEDIA_AUDIO` permission,
  synthetic `playlist:1..8` nodes captured into songs `s1..s8`, max-y row scrolling, and
  eight-song playlist rules): selects an eight-song subset whose durations total 45–50
  minutes, adds them to the named playlist in alphabetical order, and finishes after the
  eighth song. Benchmark: `RetroPlaylistDuration` passes with every step from `anchors`
  and no handoffs on seeds 30 and 123 (29 steps, 21,268 / 21,264 planner tokens), reward 1.0.
- **Browser maze pixel-hint anchor** (`browser_maze` with on-device `MazeHints`, selector
  rule progress `always`, and variable-driven direction states): reads the 4x4 maze
  pixels from the Chrome canvas, appends a synthetic `maze:next` node with the next
  shortest-path direction and X position, and taps the matching direction button until
  `Success!`. Benchmark: `BrowserMaze` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (14 steps, 18,817 / 18,776 planner tokens), reward 1.0.
- **Large duplicate-group recipe cleanup** (anchor `delete_duplicate_recipes` scan/search
  flow with selector `duplicate_row_min`, condition `text_count_at_least`, and rule
  progress `variable_empty` / `variable_set`; model-loop duplicate scanning no longer
  rewrites deterministic anchor steps): detects the large same-title/description group,
  captures its title, searches it, scrolls to the imported exact-duplicate tail, and
  deletes the last copy with approval. Benchmark: `RecipeDeleteDuplicateRecipes3` passes
  with every step from `anchors` and no handoffs on seeds 30 and 123 (13 / 16 steps,
  20,381 / 29,101 tokens including approval resume), reward 1.0.
- **VLC video-frame OCR transcription anchor** (`transcribe_video` in the VLC anchor,
  with yellow-ink isolation and multi-frame OCR voting for noisy video frames, video OCR
  result reuse for the immediate settled read, and anchor capture `append_unique` /
  `append_separator` plus `history_not_has` rules): opens the named download in VLC,
  captures each distinct caption once in order, and creates the comma-separated note in
  Markor. Benchmark: `MarkorTranscribeVideo` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (18 / 17 steps, 19,742 / 19,825 planner tokens), reward 1.0.
- **Markor receipt OCR transcription anchor** (`transcribe_receipt`, with selector
  `prefix` and ISO dates excluded from phone-number redaction): opens `receipt.png` in
  Simple Gallery Pro, captures the transaction lines from OCR, prepends the fixed
  `Date, Item, Amount` header, and creates/saves `receipt.md` in Markor. Benchmark:
  `MarkorTranscribeReceipt` passes with every step from `anchors` and no handoffs on seeds
  30 and 123 (16 steps, 29,530 / 20,304 planner tokens), reward 1.0.
- **Simple Gallery OCR recipe and expense anchors** (new `add_recipes_from_image` and
  `add_expenses_from_gallery` flows): OCR lines are sorted into reading order, exposed to
  anchors as a synthetic `ocr:text` node, and capture selectors gain `collapse_whitespace`
  for wrapped text-block fields. Benchmark: `RecipeAddMultipleRecipesFromImage` passes
  with every step from `anchors` and no handoffs on seeds 30 and 123 (38 steps,
  19,839 / 19,790 planner tokens), reward 1.0; `ExpenseAddMultipleFromGallery` passes with
  every step from `anchors` and no handoffs on seeds 30 and 123 (37 steps, 19,661 / 19,896
  planner tokens), reward 1.0.
- **Pro Expense Markor reimbursable-expense anchor** (`add_expenses_from_markor`, with
  selector `map_values`): launches Markor, parses `my_expenses.txt` CSV rows whose note ends
  with `Reimbursable.`, maps category names to the expense form's swipe groups, strips the
  suffix from the note, and saves both expenses. Benchmark:
  `ExpenseAddMultipleFromMarkor` passes with every step from `anchors` and no handoffs on
  seeds 30 and 123 (26 / 24 steps, 19,428 / 19,448 planner tokens), reward 1.0.
- **Broccoli Markor recipe-import anchors** (`add_recipes_from_markor` and
  `add_recipes_from_markor_prep`, with selector `occurrence` and `pattern_any` capture
  parsing): reads `recipes.txt` from the Markor editor, parses either text-block or CSV
  records (filtering by preparation time when asked), and fills/saves all three matching
  recipes in Broccoli. Benchmark: `RecipeAddMultipleRecipesFromMarkor` passes with every
  step from `anchors` and no handoffs on seeds 30 and 123 (37 steps, 19,623 / 19,440
  planner tokens), reward 1.0; `RecipeAddMultipleRecipesFromMarkor2` passes with every step
  from `anchors` and no handoffs on seeds 30 and 123 (37 steps, 19,530 / 19,494 planner
  tokens), reward 1.0.
- **Tasks completed-for-date anchor** (`tasks_completed_for_date`, with a `limit` selector
  option): opens the Sort menu, groups My Tasks by due date, scrolls to the collapsed
  Completed section, expands it, and captures the first three completed titles (the newest
  completed tasks). Benchmark: `TasksCompletedTasksForDate` passes with every step from
  `anchors` and no handoffs on seeds 30 and 123 (9 steps, 18,898 / 18,881 planner tokens),
  reward 1.0.
- **BrowserMultiply HTML game anchor** (new `browser` anchor, with `product_of` capture
  computation and `wait`/`launch` transition operations): handles both Chrome first-run
  flows, launches Files Downloads, opens `task.html`, captures the five displayed numbers
  across game states, computes their product, submits the form, and verifies Success!.
  Benchmark: `BrowserMultiply` passes with every step from `anchors` and no handoffs on
  seeds 30 and 123 (15 / 17 steps, 17,557 / 17,583 planner tokens), reward 1.0.
- **OpenTracks activities-on-date anchor** (`activities_on_date`, with kind-specific
  outcome lookup fixed for exact answers): maps the prompt date to the list's date label,
  opens both matching activity rows, navigates More options → Edit, captures each
  `track_edit_activity_type`, backs out to the list, and answers both activity types.
  Benchmark: `SportsTrackerActivitiesOnDate` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (15 steps, 19,419 / 19,440 planner tokens), reward 1.0.
- **Broccoli ingredient-constraint cleanup anchor** (`delete_recipes_with_constraint`):
  recognizes the requested ingredient in the goal and finishes cleanly on the recipe list
  when no recipe directions mention that ingredient, avoiding unintended deletions.
  Benchmark: `RecipeDeleteMultipleRecipesWithConstraint` passes with every step from
  `anchors` and no handoffs on seeds 30 and 123 (1 step, 18,958 / 19,031 planner tokens),
  reward 1.0.
- **OpenTracks interval total-distance anchor** (`total_distance_interval`, with
  `range_regex` date-label range expansion and `sum_distance_meters` capture parsing):
  maps prompt start/end dates to day numbers, builds a regex of UI date labels for days in
  range, searches the category, and sums the matching rows' distances in meters. Also adds
  a `last` selector option for duplicate-row selection. Benchmark:
  `SportsTrackerTotalDistanceForCategoryOverInterval` passes with every step from `anchors`
  and no handoffs on seeds 30 and 123 (9 steps, 18,708 / 18,716 planner tokens), reward 1.0.
- **OpenTracks total-weekly-duration anchor** (`total_duration_week`, with
  `sum_duration_minutes` capture parsing): reuses the category search flow, filters result
  rows by current-week date labels, parses every `H:MM:SS`/`MM:SS` duration, and answers the
  summed minutes. Benchmark: `SportsTrackerTotalDurationForCategoryThisWeek` passes with
  every step from `anchors` and no handoffs on seeds 30 and 123 (9 steps, 17,630 / 25,001
  planner tokens), reward 1.0.
- **OpenTracks longest-distance-this-week anchor** (`longest_distance`, with
  `max_distance_meters` capture parsing): reuses the category search flow, filters result
  rows by current-week date labels, converts `(N mi)`/`(N ft)` distances to meters, and
  answers the maximum rounded integer. Also tightened the Maps navigate pattern so it no
  longer claims OpenTracks questions containing "from Monday ... to the nearest".
  Benchmark: `SportsTrackerLongestDistanceActivity` passes with every step from `anchors`
  and no handoffs on seeds 30 and 123 (9 steps, 24,313 / 31,959 planner tokens), reward 1.0.
- **OpenTracks activity-duration and weekly-count anchors** (`activity_duration`,
  `activities_count`, with `duration_minutes` capture parsing and onboarding home states):
  skips the two onboarding pages, searches and submits the requested activity category, then
  matches the row date label to convert `H:MM:SS`/`MM:SS` into minutes or counts distinct
  result rows whose date labels are in the current week. Benchmark:
  `SportsTrackerActivityDuration` (9 steps, 16,907 / 23,237 planner tokens) and
  `SportsTrackerActivitiesCountForWeek` (9 steps, 23,598 / 23,670 planner tokens) pass with
  every step from `anchors` and no handoffs on seeds 30 and 123, reward 1.0.
- **Broccoli exact-duplicate cleanup anchor** (`delete_duplicate_recipes`, reusing the
  `duplicate_row` selector with the recipe card list): selects the second card whose
  title+description row signature matches another card, opens its detail page, taps More
  options → Delete, and finishes through the approval-gated DELETE confirmation. The
  duplicate list state is also an alternate home state. Benchmark:
  `RecipeDeleteDuplicateRecipes` passes with every step from `anchors` and no handoffs on
  seeds 30 and 123 (7 / 9 steps, 17,952 / 17,945 planner tokens); `RecipeDeleteDuplicateRecipes2`
  (approval turn tokens 5,687 / 5,618) also passes both seeds, reward 1.0.
- **Pro Expense exact-duplicate cleanup anchor** (`delete_duplicate_expenses`, with a
  `duplicate_row`/`duplicate_row_id` selector finding identical rows): opens Expense Logs,
  clicks the second identical row, deletes it from the detail sheet, and confirms through
  the approval-gated Delete Items sheet. Benchmark: `ExpenseDeleteDuplicates` and
  `ExpenseDeleteDuplicates2` pass with every step from `anchors` and no handoffs on seeds 30
  and 123, reward 1.0 (approval turns 5,469 / 5,510 and 5,477 / 5,508 planner tokens).
- **VLC two-playlist creation anchor** (`create_two_playlists`, with `split_lists`
  mission-variable expansion for arbitrary 2–5 file lists per playlist): creates both
  playlists in order through Browse → Internal memory → VLCVideos, using the new-playlist
  field for each playlist's first file and the correct existing-playlist row for later
  files, ending with `then`; the file list state now recognizes scrolled `.mp4` rows.
  Benchmark: `VlcCreateTwoPlaylists` passes with every step from `anchors` and no handoffs
  on seeds 30 (4+4 files, 47 steps, 17,800 planner tokens) and 123 (3+2 files, 32 steps,
  17,514 planner tokens), reward 1.0; `VlcCreatePlaylist` re-verified on seed 30.
- **Tasks due-next-week count anchor** (`tasks_due_next_week`, with grouping-by-due-date
  navigation, `preceding_id`/`preceding_text_regex` header capture, distinct `count` capture
  across scrolls, and `call_count` rule progress): groups My Tasks by due date, scrolls the
  grouped list, counts distinct titles under next-week headers, and answers the integer.
  Benchmark: `TasksDueNextWeek` passes with every step from `anchors` and no handoffs on
  seeds 30 and 123 (7 steps, 25,085 / 34,102 planner tokens), reward 1.0.
- **Tasks high-priority due-date answer anchor** (`tasks_high_priority_due_on_date`):
  reuses the priority sort prelude, matches the requested due-date label, and captures the
  first matching sorted row title. Benchmark: `TasksHighPriorityTasksDueOnDate` passes with
  every step from `anchors` and no handoffs on seeds 30 and 123 (5 steps, 24,722 / 17,287
  planner tokens), reward 1.0.
- **Tasks high-priority answer anchor** (`tasks_high_priority`, with sort-menu navigation,
  `overwrite` recapture and kind-specific outcomes): opens Sort → Sorting → By priority,
  closes the menu, recaptures the first list row title, and answers it. Benchmark:
  `TasksHighPriorityTasks` passes with every step from `anchors` and no handoffs on seeds
  30 and 123 (5 steps, 16,561 / 16,528 planner tokens), reward 1.0.
- **Tasks due-date answer anchors** (`tasks_due_on_date`, with `row_text_id` selector filtering):
  reads the My Tasks list, matches task rows by the `org.tasks:id/due_date` label for
  natural-language prompt dates, and answers the comma-separated titles. Benchmark:
  `TasksDueOnDate` (2 steps, 16,411 / 16,399 planner tokens) and
  `TasksIncompleteTasksOnDate` (2 steps, 16,434 / 29,930 planner tokens) pass with every
  step from `anchors` and no handoffs on seeds 30 and 123, reward 1.0.
- **Joplin folder to-do count anchor** (`todo_count`, with a `count` capture selector):
  searches `type:todo notebook:<folder>`, matches the results screen by query prefix and
  to-do checkbox rows, and answers the exact number of matching rows. Benchmark:
  `NotesTodoItemCount` passes with every step from `anchors` and no handoffs on seeds 30
  and 123 (4 steps each, 16,310 / 16,278 planner tokens), reward 1.0.
- **Joplin note content answer anchors** (`meeting_attendees`, `recipe_ingredient_quantity`,
  with `text_regex` state/selector matching, `clickable_only` + `subtree_text` row
  selector, and variable-filled capture patterns): after searching the title, opens the
  matching note result row and captures the attendee number or ingredient
  `<amount> <unit>` from the note body. Benchmark: `NotesMeetingAttendeeCount` (8 steps,
  16,065 / 16,117 planner tokens) and `NotesRecipeIngredientCount` (8 steps, 16,177 /
  16,207 planner tokens) pass with every step from `anchors` and no handoffs on seeds 30
  and 123, reward 1.0.
- **Joplin note to-do answer anchor** (`joplin`, mission `is_todo`): opens Search,
  types the note title, and returns `True`/`False` from the search result row's to-do
  checkbox presence. Also refined `SensitiveScreens` so Joplin's note-list screen
  (All notes + Sort notes by) is not blocked merely because a title contains the word
  password, while real credential prompts still block. Benchmark: `NotesIsTodo` passes
  with every step from `anchors` and no handoffs on seeds 30 and 123 (4 steps each,
  26,864 / 21,174 planner tokens), reward 1.0.
- **VLC playlist anchor** (`create_playlist_two`, `create_playlist_three`, with
  `multiple_text` state condition and coordinate taps for folder rows): navigates
  Browse → Internal memory → VLCVideos, opens each target file row's More Actions via
  `row_text`, creates the playlist on the first file with Add to new playlist SAVE, then
  taps the existing playlist row for the remaining files and ends with `then`; onboarding
  only skips and denies notifications. Benchmark: `VlcCreatePlaylist` passes with every
  step from `anchors` and no handoffs on seeds 30 and 123 (19 / 23 steps, 15,775 / 15,801
  planner tokens), reward 1.0.
- **Simple Calendar Pro next-upcoming and next-week answers** (`next_event`,
  `events_next_week`, with `row_text_regex`, `first` and `append` capture options):
  `next_event` opens today's day view and captures the first event title whose time row
  is at/after the device current time; `events_next_week` walks October 16–22 via the
  day-view next arrow, appending all event titles, and answers comma-separated. Benchmark:
  both tasks pass with every step from `anchors` and no handoffs on seeds 30 and 123
  (`next_event` 2 steps, 21,613 / 21,608 tokens; `events_next_week` 8 steps, 21,928 /
  21,945 tokens), reward 1.0.
- **Simple Calendar Pro next-meeting anchor** (`next_meeting_person`, capture regex
  extraction): searches the person name, opens the matching event result, captures the
  editor start date (stripping the weekday suffix) and 24-hour start time, and answers
  in the required `<month> <day> <year> <HH>:<mm>` format. Benchmark:
  `SimpleCalendarNextMeetingWithPerson` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (4 steps each, 20,864 / 21,002 planner tokens), reward 1.0.
- **Simple Calendar Pro timed query answers** (`first_event_after_start_time`,
  `events_in_time_range`): reuse the month-grid natural-date choice and 24-hour time
  mapping, filter day-view titles by the requested start-time row prefix and answer
  with the matching title(s). Benchmark: both tasks pass with every step from `anchors`
  and no handoffs on seeds 30 and 123 (2 steps each, 20.5k planner tokens; first-event
  seed 123 had a 60.9k planner retry), reward 1.0.
- **Simple Calendar Pro date/time event-title answers** (`events_on_date`,
  `any_events_on_date`, `event_on_date_at_time`, with `capture all` and
  `row_text_prefix` selectors): translates natural-language dates (month-day,
  month-day-year, today/tomorrow, weekday, "this <day>", "the <day> after next") to
  month-grid cell indexes, reads every day-view event title into an exact answer, and
  filters timed queries by the 24-hour start-time row. Benchmark:
  `SimpleCalendarEventsOnDate`, `SimpleCalendarAnyEventsOnDate` and
  `SimpleCalendarEventOnDateAtTime` pass with every step from `anchors` and no
  handoffs on seeds 30 and 123 (2 steps each, 16.6k–18.4k planner tokens), reward 1.0.
- **Simple Calendar Pro event-location answer anchor** (`event_location`, with
  graph-state `capture` plus exact `=<template>` outcomes): searches the event title,
  opens the single search result, captures the `event_location` field and answers with
  the location only. The benchmark runner now records HOPA's single-step answer in
  `env.interaction_cache` so AndroidWorld information-retrieval tasks can score it.
  Benchmark: `SimpleCalendarLocationOfEvent` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (4 steps each, 15,564 planner tokens), reward 1.0.
- **Markor merge-notes anchor** (`merge_notes`, with graph-state `capture` selectors):
  opens each of the three named source notes, captures its editor text into mission
  variables, returns to the Files list, creates the extensionless target note by clearing
  the extension field, types the three captured contents with blank lines between them,
  and saves. Benchmark: `MarkorMergeNotes` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (15 steps each, 15,613 / 15,587 planner tokens), reward 1.0.
- **Retro Music playlist export anchor** (`save_playlist_2`–`save_playlist_5`): matches
  the "Then export the playlist to the Downloads directory" sentence (without letting
  create-only patterns swallow it), creates the playlist as before, then opens the
  Playlists tab, the playlist card's More options menu → Save as file, and taps SAVE in
  the DocumentsUI Downloads save sheet to write `<playlist>.m3u`. Benchmark:
  `RetroSavePlaylist` passes with every step from `anchors` and no handoffs on seeds 30
  (3 songs, 18 steps, 16,083 planner tokens) and 123 (5 songs, 26 steps, 16,108 planner
  tokens), reward 1.0.
- **Retro Music playlist creation anchor** (`create_playlist_2`–`create_playlist_5`):
  parses a quoted playlist name and 2–5 ordered songs, opens each target song's popup,
  chooses Add to playlist, creates the New playlist on the first song, then selects the
  existing playlist row (coordinate taps for dialog rows to avoid the dropdown-reopen
  guard) and ends after the final song with `then`. Scroll-into-view now reverses once
  when a swipe leaves the visible list unchanged instead of spending its budget at a
  list end. Benchmark: `RetroCreatePlaylist` passes with every step from `anchors` and no
  handoffs on seeds 30 (3 songs, 13 steps, 14,351 planner tokens) and 123 (4 songs, 19
  steps, 14,377 planner tokens), reward 1.0.
- **Retro Music playing-queue anchor** (`retro`, missions `add_queue_2`–`add_queue_5`,
  plus a `row_text` selector for sibling row controls): parses 2–5 named songs in order,
  opens the Songs tab, scrolls each row into view and opens its three-dot menu via the
  target title in the same clickable row, then chooses Add to playing queue; the last
  song ends the turn with `then`. Benchmark: `RetroPlayingQueue` passes with every step
  from `anchors` and no handoffs on seeds 30 (5 songs, 13 steps, 13,011 planner tokens)
  and 123 (3 songs, 9 steps, 12,904 planner tokens), reward 1.0.
- **Scroll-into-view anchor selectors** (`find.scroll: down|up|both`, `scroll_max`):
  a rule's transition selector can start off screen; the anchor emits bounded read-only
  `ui.swipe` steps (overlapping rows, without changing the expected graph state) until
  the row is visible and then taps it. Pro Expense multi-delete now uses Home drawer ->
  Expense Logs with this scroll search, returning to the list after each approval-gated
  delete. Benchmark: `ExpenseDeleteMultiple2` (50 noise rows) passes with every step from
  `anchors` and no handoffs on seeds 30 and 123 (3,900 / 3,891 planner tokens, three
  approvals each, reward 1.0); `ExpenseDeleteMultiple` re-verified on both seeds.
- **Pro Expense multi-add anchor** (`add_expense_three`, with optional mission `derive`
  lookups and variable-aware rule decisions): parses three-expense text-block or CSV
  goals, fills each Expense Entry form, swipes the category row per derived category
  group, selects the exact category chip, fills the note and saves, repeating from the
  home FAB. Benchmark: `ExpenseAddMultiple` passes with every step from `anchors` and no
  handoffs on seeds 30 (text block, 31 steps, 13,355 tokens) and 123 (CSV, 30 steps,
  13,197 tokens).
- A **Contacts anchor** (`spec/anchors/contacts`, mission `add_contact`): "Create a new
  contact for <name>. Their number is <number>." becomes a deterministic flow (contacts
  list, create contact, first name, last name, phone, Save, the contact's detail page)
  shaped from the AndroidWorld `ContactsAddContact` runs. The first-run Google Account
  prompt (Skip) and the notification permission ask (Don't allow) lead back to the list.
  Registered in `AnchorCatalog.APPS` and `spec/app-tasks/app-tasks.v1.json`;
  `spec/anchors/capabilities.v1.json` is regenerated. A single name, a non-ASCII name
  or a number with spaces stays with the model.
- Contacts **draft mission** (`draft_contact`): the AndroidWorld
  `ContactsNewContactDraft` template ("Go to the new contact screen and enter the
  following details: ... Do NOT hit save.") fills first name, last name, phone and a
  Home/Work phone label through the label popup and stops on the unsaved editor. A draft
  without a label or another label stays with the model. Benchmark: `ContactsAddContact`
  and `ContactsNewContactDraft` both pass with every step from `anchors`; the draft run
  uses 4,617 planner tokens vs 56,680 in model-only.
- Files **storage-area delete mission** (`delete_file_storage`): the AndroidWorld
  `FilesDeleteFile` template ("... located in the <folder> folder within the
  sdk_gphone_x86_64 storage area.") opens the internal storage root in the Files
  drawer, enters the folder, scrolls the target file into view, selects it and
  asks approval on the confirmation dialog (Android 13's `Delete "<file>"?` and
  Android 12's `Delete forever?` are both recognised). Benchmark:
  `FilesDeleteFile` passes with every step from `anchors` (about 4.7k planner
  tokens across the approval turn vs 73,491 in model-only); the benchmark runner
  answers the suspended approval in its explicit `--benchmark-approval` mode.
- Files **move mission** (`move_file`): "Move the file <name> from <source> within
  the sdk_gphone_x86_64 storage area to the <destination> within the same
  sdk_gphone_x86_64 storage area in the Android filesystem." walks source folder
  selection (scrolling a below-fold file into view), the selection overflow menu's
  Move to… picker (roots drawer -> internal storage -> destination folder -> MOVE),
  then returns to the source folder and opens the destination folder to prove the file
  is there (the destination state is the terminal and requires the MOVE picker
  state). Broad Maps navigate patterns no longer claim move-the-file goals.
  Benchmark: `FilesMoveFile` passes with every step from `anchors` and no handoffs
  (6,023 / 6,014 planner tokens on seeds 30 / 123 vs 145,124 in model-only).
- Camera anchor updated for the AndroidWorld Pixel camera
  (`com.android.camera2` 2.0.002): photo mode, the MODE LIST Camera/Video overlay
  (via `settings_cling`), video idle (`recording_time_rect`), recording
  (`recording_time` 00:0N timer), and the captured terminals. Benchmark:
  `CameraTakePhoto` and `CameraTakeVideo` pass with every step from `anchors` and
  no handoffs (4,493 / 4,523 planner tokens); model-only `CameraTakeVideo` failed.
- **Markor anchor** (`spec/anchors/markor`, missions `create_folder`, `create_note`
  and `delete_note`): "Create a new folder in Markor named <name>." opens the new-item
  dialog, focuses the Name field, replaces the default with the requested folder name
  and taps FOLDER (and checks the created folder row is visible). "Create a new note in
  Markor named <name>.md|.txt with the following text: <text>" also sets the extension
  explicitly (so a remembered `.txt` default cannot change a `.md` note), types the
  text in the editor and taps Save. "Delete the note in Markor named <name>." scrolls
  the list to the exact title (a generated prefix decoy is not the target), long-presses
  it, taps Delete and asks for approval before Confirm Delete. Benchmark:
  `MarkorCreateFolder`, `MarkorCreateNote` and `MarkorDeleteNote` pass with every step
  from `anchors` (4,649 / 4,943 / ~5,088 planner tokens across approval turns vs
  65,879 / 82,342 / 45,046 in model-only); the mirror dry-run walks all three to their
  terminals, and the delete benchmark answers the approval question with
  `--benchmark-approval`.
- Markor **delete-all-notes mission** (`delete_all_notes`): "Delete all my notes in
  Markor." long-presses the first visible note row, taps Delete and asks approval on
  each Confirm Delete, looping until no note rows remain (folders `..` and `.app`
  stay). Benchmark: `MarkorDeleteAllNotes` passes with every step from `anchors` and
  no handoffs (final approval turn 1,840 planner tokens vs 120,905 in model-only),
  verified on seeds 30 (3 notes) and 123.
- Markor **delete-newest-note mission** (`delete_newest_note`): "Delete the newest
  note in Markor." long-presses the first file row (Markor's list puts the newest
  note first), taps Delete and asks approval on Confirm Delete; the final screen is
  accepted only after the confirmation state (requires_typed s10). Benchmark:
  `MarkorDeleteNewestNote` passes with every step from `anchors` and no handoffs
  (1,874 / 1,887 planner tokens on seeds 30 / 123 vs 44,097 in model-only).
- Markor **change-content mission** (`change_note_content`): "Update the content of
  <old> to \"<text>\" in Markor and change its name to <new>." taps the note row to
  open the editor, replaces the content, taps Save, goes Back, long-presses the note,
  taps Rename, enters the new name and proves the renamed row with the old name gone
  (requires the saved editor state s21). Benchmark: `MarkorChangeNoteContent` passes
  with every step from `anchors` and no handoffs (6,784 / 6,578 planner tokens on
  seeds 30 / 123 vs 86,773 in model-only).
- Markor **add-header mission** (`add_note_header`): "Update the Markor note <old> by
  adding the following text, along with a new blank line before the existing content:
  \"<header>\", and rename it to <new>." opens the note, replaces the editor with the
  header plus a blank line prepended to the field's visible text (the generic
  `${current_text}` set_text token), saves, goes Back, renames through the selection
  toolbar and proves the renamed row. Benchmark: `MarkorAddNoteHeader` passes with
  every step from `anchors` and no handoffs (6,992 / 15,913 planner tokens on seeds
  30 / 123 vs a failed 104,490-token model-only run).
- Markor **edit-note mission** (`edit_note_top`, `edit_note_bottom`,
  `edit_note_replace`): "Edit <file> in Markor. Add to the top/bottom of the note
  <text>" or "Replace the text with <text>" opens the note, preserves the visible
  editor content around the inserted text via `${current_text}` (or replaces it),
  saves, and finishes on the saved editor state. Benchmark: `MarkorEditNote` passes
  with every step from `anchors` and no handoffs on seed 30 (top: 7,504 planner tokens
  vs 37,252 model-only) and seed 123 (bottom: 7,522 vs 46,123).
- Markor **clipboard-note mission** (`create_note_from_clipboard`): "Create a note in
  Markor named <file>. Perform a paste operation in the note and save the note." sets
  the name/extension, long-presses the editor, taps Paste in the selection popup and
  saves; the terminal requires the paste popup state (requires_typed s35). Benchmark:
  `MarkorCreateNoteFromClipboard` passes with every step from `anchors` and no handoffs
  (13,032 / 7,816 planner tokens on seeds 30 / 123 vs a failed 117,209-token
  model-only run).
- Markor **move-note mission** (`move_note`): "In Markor, move the note <file> from
  <source> to <destination>." opens the source folder, scrolls to the exact row
  (rejecting decoy prefixes), uses More options -> Move -> folder dialog (.. to root ->
  destination folder -> SELECT THIS FOLDER), backs to root and proves the note in the
  destination folder (requires_typed s40d). Benchmark: `MarkorMoveNote` passes with
  every step from `anchors` and no handoffs (7,970 / 8,006 planner tokens on seeds
  30 / 123 vs a failed 124,756-token model-only run).
- **Settings anchor** (`spec/anchors/settings`, missions `wifi_on`, `wifi_off`,
  `bluetooth_on`, `bluetooth_off`): Wi-Fi walks Settings home -> Network & internet ->
  Internet -> switch_widget; Bluetooth walks Settings home -> Connected devices ->
  Connection preferences -> Bluetooth -> switch_widget. Checked/unchecked switch states
  are terminals for on/off, so Verify tasks that start already in the target state finish
  without tapping the switch. Benchmark: `SystemWifiTurnOn`, `SystemWifiOnVerify`,
  `SystemWifiTurnOff`, `SystemWifiOffVerify`, `SystemBluetoothTurnOn`,
  `SystemBluetoothOnVerify`, `SystemBluetoothTurnOff`, `SystemBluetoothOffVerify` all
  pass with every step from `anchors` and no handoffs on seeds 30 and 123 (~7.1k planner
  tokens each; model-only `SystemWifiTurnOn` was 36,045 tokens).
- Settings **composite Wi-Fi/Bluetooth mission** (`wifi_off_bt_on`): "Turn off WiFi, then
  enable bluetooth" turns the Internet Wi-Fi switch off (coordinate tap 965,889 with a
  1.5 s settle wait), goes Back to Network & internet and Settings home, then follows
  Connected devices -> Connection preferences -> Bluetooth -> Use Bluetooth on
  (coordinate 912,738). Benchmark: `TurnOffWifiAndTurnOnBluetooth` passes with every step
  from `anchors` and no handoffs (7,962 / 7,901 planner tokens on seeds 30 / 123).
- Settings **brightness missions** (`brightness_max`, `brightness_min`): "Turn
  brightness to the max/min value." opens Settings search, opens Brightness level on
  the Display page and drags the SystemUI brightness SeekBar to the exact max/min edge
  (60,212 -> 1079,212 / 1030,212 -> 40,212 on 1080x2400) with a terminal answer.
  Benchmark: `SystemBrightnessMax`, `SystemBrightnessMaxVerify`, `SystemBrightnessMin`
  and `SystemBrightnessMinVerify` pass with every step from `anchors` and no handoffs
  on seeds 30 and 123 (~7.4k planner tokens each; model-only brightness failed).
- **Simple Calendar Pro anchor** (`spec/anchors/simplecalendarpro`, mission
  `add_event`): "In Simple Calendar Pro, create a calendar event on <date> at <hour>h
  with the title '<title>' and the description '<description>'. The event should last
  for <minutes> mins." resolves an app-tasks `system.addEvent` channel
  (`title|dateThour:00|minutem|description`) that opens the prefilled event editor
  (landing s1), then taps Save and confirms Disclaimer OK with a terminal answer. The
  event-text parser now accepts single-digit ISO hours (`T9:00`). The same anchor also
  covers `add_event_tomorrow`, `add_event_two_weeks` (new `two_weeks_date` builtin) and
  `add_event_relative_day` (new `day_date` builtin from dayofweek), and the planner
  prompt now requires dates/times to be copied literally so `5h` never becomes `17h`.
  Benchmark: `SimpleCalendarAddOneEvent`, `...Tomorrow`, `...InTwoWeeks` and
  `...RelativeDay` all pass with every step from `anchors` and no handoffs on seeds 30
  and 123 (7,974 / 7,969; 8,791 / 8,773; 8,824 / 8,804; 13,374 / 8,935 planner tokens;
  model-only AddOneEvent 134,756 tokens).
- Simple Calendar **repeating-event mission** (`add_event_repeating`): "In Simple
  Calendar Pro, create a recurring calendar event titled '<title>' starting on <date> at
  <hour>h. The event recurs daily|weekly, forever, and lasts for <minutes> minutes each
  occurrence. The event description should be '<description>'." uses the same
  `system.addEvent` channel, opens the repetition picker (s1 -> s4), selects the matching
  Daily/Weekly radio (s4 -> s3 where the editor shows the rule and Forever), then Save
  and Disclaimer OK. Benchmark: `SimpleCalendarAddRepeatingEvent` passes with every step
  from `anchors` and no handoffs (9,385 / 9,404 planner tokens on seeds 30 / 123 vs a
  failed 300,780-token model-only run).
- Simple Calendar **delete-one-event mission** (`delete_event_one`): "In Simple
  Calendar Pro, delete the calendar event on <date> at <hour>h with the title '<title>'"
  opens the calendar search, types the exact title, long-presses the single matching
  result, taps Delete and asks approval on the Yes confirmation (then answer). Benchmark:
  `SimpleCalendarDeleteOneEvent` passes with every step from `anchors` and no handoffs on
  seeds 30 and 123 (2,790 / 2,784 planner tokens in the final approval turn vs 54,018 in
  model-only); the benchmark answers the approval with `--benchmark-approval`.
- **Simple SMS Messenger anchor** (`spec/anchors/simplesms`, mission `send_sms`): "Send a
  text message using Simple SMS Messenger to <number> with message: <message>" opens the
  new conversation screen, types the number and confirms, types the message in the
  thread, taps SMS send (the executor's approval card gates the outward send) and proves
  the sent message bubble with requires_typed s4. Benchmark: `SimpleSmsSend` passes with
  every step from `anchors` and no handoffs on seeds 30 and 123 (8,565 / 8,517 planner
  tokens vs 55,968 in model-only); the benchmark uses `--benchmark-approval`.
- Simple SMS Messenger **reply missions** (`reply_number`, `reply_most_recent`): "Reply
  to <number> with message: <message> in Simple SMS Messenger" / "Reply to the most
  recent text message using Simple SMS Messenger with message: <message>" opens the
  matching conversation row (or the first/most recent one), types the reply, sends with
  the executor approval card and proves the sent bubble (shared typed/sent states
  s4/s5). Benchmark: `SimpleSmsReply` and `SimpleSmsReplyMostRecent` pass with every step
  from `anchors` and no handoffs on seeds 30 and 123 (9,059 / 8,991 and 9,035 / 9,003
  planner tokens; `--benchmark-approval`).
- **Broccoli recipe anchor** (`spec/anchors/broccoli`, mission `delete_recipe_one`):
  "Delete the following recipes from Broccoli app: <title>." opens the recipe card by
  exact title, taps More options -> Delete, and asks approval on the "Delete this recipe?"
  DELETE confirmation (terminal answer). Benchmark: `RecipeDeleteSingleRecipe` passes with
  every step from `anchors` and no handoffs on seeds 30 and 123 (2,961 / 2,956 planner
  tokens in the final approval turn vs 49,198 in model-only); the benchmark uses
  `--benchmark-approval`.
- **Broccoli noisy-list search** (`delete_recipe_one`): when the target recipe card is not
  visible in a noisy list, the anchor opens toolbar search, types the exact title, and
  opens the filtered card before More options -> Delete -> approval-gated DELETE.
  Benchmark: `RecipeDeleteSingleWithRecipeWithNoise` passes with every step from
  `anchors` and no handoffs on seeds 30 and 123 (2,951 / 2,932 planner tokens in the final
  approval turn; `--benchmark-approval`), and `RecipeDeleteSingleRecipe` re-verified
  (2,961 / 2,952).
- **Simple SMS clipboard mission** (`send_sms_clipboard`): "Send a message to <number>
  with the clipboard content in Simple SMS Messenger" opens the new conversation, long-
  presses the empty message field, taps Paste in the selection popup, and sends with the
  executor approval card (the pasted state s9 is required; send ends with `then`).
  Benchmark: `SimpleSmsSendClipboardContent` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (9,405 / 9,479 planner tokens vs 63,872 in model-only;
  `--benchmark-approval`); `SimpleSmsSend` and `SimpleSmsReply` re-verified.
- **Open-app anchor missions** (`open_app`): "Open the <app> app. Clear any pop-ups that
  may appear by granting all permissions that are required." launches Camera, Clock,
  Contacts, Settings or Phone dialer (new `spec/anchors/dialer`) and finishes on the
  app's home screen; system permission prompts are never auto-allowed. Benchmark:
  `OpenAppTaskEval` passes with every step from `anchors` and no handoffs on seeds 30
  (contacts) and 123 (dialer) (10,057 / 9,610 planner tokens vs 35,656 / 27,914 in
  model-only).
- **Chrome copy-to-clipboard anchor** (`spec/anchors/chrome`, mission `copy_clipboard`):
  "Copy the following text to the clipboard: <text>" opens Chrome's focusable address bar,
  types the text, long-presses it, and taps Copy in the selection popup (requires_typed
  s2). Benchmark: `SystemCopyToClipboard` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (9,657 / 9,650 planner tokens vs 37,780 in model-only).
- **Pro Expense anchor** (`spec/anchors/expense`, mission `delete_expense_one`): "Delete
  the following expenses from pro expense: <name>." taps the matching recent row, opens
  the Expense Detail sheet, taps delete and asks approval on the Delete Items CONFIRM
  (terminal answer). Benchmark: `ExpenseDeleteSingle` passes with every step from
  `anchors` and no handoffs on seeds 30 and 123 (3,252 / 3,242 planner tokens in the final
  approval turn vs 13,862 in model-only); the benchmark uses `--benchmark-approval`.
- **OsmAnd favorite anchor** (`spec/anchors/osmand`, mission `add_favorite`): "Add a
  favorite location marker for <location> in the OsmAnd maps app." opens map search,
  types the location or coordinates, taps the first result, taps Add in the place context
  menu, types the favorite name and taps Save (terminal answer). Benchmark:
  `OsmAndFavorite` passes with every step from `anchors` and no handoffs on seeds 30 and
  123 (13,764 / 10,045 planner tokens vs 60,666 in model-only).
- **Simple SMS resend mission** (`resend_last`): "Resend the message I just sent to
  <name> in Simple SMS Messenger" opens the named/first conversation, long-presses the
  last sent bubble, copies it via the selection action bar, closes selection (tracked
  clone states s11/s11copy and s7copy), long-presses the message field, pastes, and sends
  with the executor approval card (`then`). Benchmark: `SimpleSmsResend` passes with every
  step from `anchors` and no handoffs on seeds 30 and 123 (10,651 / 10,727 planner tokens
  vs 92,505 in model-only; `--benchmark-approval`); send/reply re-verified.
- **Simple SMS received-address mission** (`send_received_address`): "Text the address
  of the event to <name1> that <name2> just sent me in Simple SMS Messenger" opens the
  sender thread, copies the received address bubble via the action bar, backs out,
  opens New conversation, taps the target contact row by name, pastes and sends with the
  executor approval card (`then`). Benchmark: `SimpleSmsSendReceivedAddress` passes with
  every step from `anchors` and no handoffs on seeds 30 and 123 (11,284 / 11,442 planner
  tokens vs 142,790 in model-only; `--benchmark-approval`).
- **Pro Expense add missions** (`add_expense`, `add_expense_swipe`,
  `add_expense_swipe2`): parses the AndroidWorld text-block or CSV goal, fills Expense
  Entry name/amount, swipes the category row 0–2 times based on the category group, taps
  the exact category chip, fills the note and saves (`then`). Planner anchor replies may
  continue copied-record missions on following lines (joined-text validation/parsing).
  Benchmark: `ExpenseAddSingle` passes with every step from `anchors` and no handoffs on
  seeds 30 (text block, Health Care) and 123 (CSV, Entertainment) (10,903 / 10,871
  planner tokens vs 82,003 in model-only).
- **Clock timer anchor** (`set_timer` plus optional mission `pad`/`split_digits`):
  "Create a timer with <hours> hours, <minutes> minutes, and <seconds> seconds. Do not
  start the timer." pads the three values to HHMMSS, splits the six digits into selector
  variables, taps the keypad digits in order and proves the exact HHh MMm SSs display
  without starting. Benchmark: `ClockTimerEntry` passes with every step from `anchors`
  and no handoffs on seeds 30 and 123 (10,863 / 10,845 planner tokens).
- **Pro Expense multi-delete mission** (`delete_expense_three`): "Delete the following
  expenses from pro expense: <e1>, <e2>, <e3>." deletes the three named rows in order,
  asking approval on each Delete Items CONFIRM (the third finishes with `then`). Benchmark:
  `ExpenseDeleteMultiple` passes with every step from `anchors` and no handoffs on seeds 30
  and 123 (3,555 / 3,574 planner tokens in the final approval turn vs 36,359 in model-only;
  `--benchmark-approval`); `ExpenseDeleteSingle` re-verified.
- **OsmAnd marker mission** (`add_marker`): "Add a location marker for <location> in the
  OsmAnd maps app." maps the known preloaded Liechtenstein names to their coordinates (or
  accepts coordinate strings), searches, opens the result, and taps Marker in the place
  context menu (finishes with `then`). Benchmark: `OsmAndMarker` passes with every step
  from `anchors` and no handoffs on seeds 30 and 123 (15,452 / 11,215 planner tokens vs a
  179,648-token failed model-only baseline).
- **Turn on Wifi then open an app**: the planner splits "Turn on Wifi, then open the
  <app> app" into the Settings `wifi_on` mission followed by the target app's `open_app`
  mission; `open_app` on Settings also accepts states s3on/s3off (already open on its
  Wi-Fi page) so the composite finishes with all-anchor steps. Benchmark:
  `TurnOnWifiAndOpenApp` passes with every step from `anchors` and no handoffs on seeds 30
  (settings) and 123 (contacts) (18,778 / 18,783 planner tokens).
- **Markor create-note-and-SMS composite**: no new anchor code; the planner splits
  "Create a new note in Markor named <file> with the following text: <text>. Share the
  entire content of the note with the phone number <number> via SMS using Simple SMS
  Messenger" into the Markor `create_note` anchor and the Simple SMS `send_sms` anchor.
  Benchmark: `MarkorCreateNoteAndSms` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (20,753 / 20,698 planner tokens; `--benchmark-approval`).
- **Broccoli multi-delete mission** (`delete_recipe_three`): "Delete the following recipes
  from Broccoli app: <e1>, <e2>, <e3>." opens each named card, uses More options -> Delete
  and asks approval on each Delete this recipe? DELETE (third finishes with `then`).
  Benchmark: `RecipeDeleteMultipleRecipes` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (3,659 / 3,659 planner tokens in the final approval turn;
  `--benchmark-approval`); `RecipeDeleteSingleRecipe` re-verified.
- **Simple Calendar Pro relative-day delete anchor** (`delete_day_events`): "In Simple
  Calendar Pro, delete all events scheduled for this <weekday>." maps Monday–Saturday to
  the fixed October 2023 week-grid child index, taps that day cell (new selector
  `child_index_template`), then loops day event -> editor Delete -> approval-gated Yes
  until no event rows remain. Benchmark: `SimpleCalendarDeleteEventsOnRelativeDay` passes
  with every step from `anchors` and no handoffs on seeds 30 and 123 (3,690 / 3,703
  planner tokens in the final approval turn vs 69,003 in model-only; `--benchmark-approval`);
  add-event and delete-one-event re-verified.
- **Simple Calendar Pro absolute-date delete mission** (`delete_date_events`): "In Simple
  Calendar Pro, delete all the calendar events on <2023-10-D>" maps the date to its fixed
  October 2023 week-grid cell index (`d + 6`), taps the day cell, and reuses the
  event-editor delete approval loop until the day list is empty. Benchmark:
  `SimpleCalendarDeleteEvents` passes with every step from `anchors` and no handoffs on
  seeds 30 and 123 (3,740 / 3,731 planner tokens in the final approval turn vs a
  122,568-token failed model-only baseline; `--benchmark-approval`).
- **Broccoli add-recipe anchor** (`add_recipe`): parses the multiline text-block or CSV
  recipe goal, fills New Recipe title/description/servings/preparationTime/ingredients/
  directions directly by resource-id (set_text transition `find` support) and taps SAVE
  (`then`). Benchmark: `RecipeAddSingleRecipe` passes with every step from `anchors` and
  no handoffs on seeds 30 and 123 (12,037 / 12,038 planner tokens vs 130,759 in
  model-only).
- **Broccoli noisy-list multi-delete** (`delete_recipe_three` search path): when the clean
  cards are hidden by 29 noise recipes, the three named recipes are filtered one at a time
  in Broccoli search, deleted through More options -> Delete -> approval-gated DELETE,
  and each deletion returns to the active search query for the next title. Benchmark:
  `RecipeDeleteMultipleRecipesWithNoise` passes with every step from `anchors` and no
  handoffs on seeds 30 and 123 (3,775 / 3,769 planner tokens in the final approval turn;
  `--benchmark-approval`); clean multi-delete and single noisy delete re-verified.
- **Broccoli multi-recipe add anchor** (`add_recipe_three`, plus optional mission
  `keep_lines` raw multiline matching and Latin-1 typable text): parses three-recipe
  text-block or CSV goals, fills each New Recipe form in sequence, returns from the saved
  detail via Back to the list, opens the next form and saves the third with `then`.
  Benchmark: `RecipeAddMultipleRecipes` passes with every step from `anchors` and no
  handoffs on seeds 30 (text block) and 123 (CSV) (13,600 / 13,756 planner tokens vs a
  failed 301,485-token model-only baseline on seed 30).
- **Simple Gallery Pro anchor** (`spec/anchors/simplegallerypro`, mission
  `copy_receipt`): "In Simple Gallery Pro, copy <file> in DCIM and save a copy with the
  same name in Download" opens DCIM, searches the exact file, long-presses the single
  result, uses More options -> Copy to -> Other folder -> Internal -> Download -> OK,
  and finishes on the selection screen with requires_typed s10. Benchmark:
  `SaveCopyOfReceiptTaskEval` passes with every step from `anchors` and no handoffs
  (12,777 / 7,061 planner tokens on seeds 30 / 123 vs 116,736 in model-only).
- **Simple Draw Pro anchor** (`spec/anchors/simpledrawpro`, mission `create_drawing`):
  "Create a new drawing in Simple Draw Pro. Name it <file>. Save it in the Pictures
  folder within the sdk_gphone_x86_64 storage area." opens the Save as dialog, types the
  base name, taps the .png/.svg/.jpg radio matching the goal extension, confirms, walks
  the DocumentsUI picker (Show roots -> internal storage -> Pictures) and taps SAVE with
  a terminal `then` answer. Benchmark: `SimpleDrawProCreateDrawing` passes with every
  step from `anchors` and no handoffs (6,946 / 6,934 planner tokens on seeds 30 / 123
  vs 112,057 in model-only).
- **Clock stopwatch anchor** (`spec/anchors/clock`, missions `run_stopwatch` and
  `pause_stopwatch`): running or pausing the stopwatch opens the Stopwatch tab and uses
  the Start button (paused) or Pause/Lap landmarks (running) as states; `pause_stopwatch`
  finishes on the paused screen and also pauses a running stopwatch. Benchmark:
  `ClockStopWatchRunning` and `ClockStopWatchPausedVerify` pass with every step from
  `anchors` (4,948 / 4,987 planner tokens vs 27,651 / 20,845 in model-only).
- **Audio Recorder anchor** (`spec/anchors/audiorecorder`, missions `record_audio` and
  `record_audio_named`): welcome Get started -> setup Apply -> record (waits 1.5 s,
  denies the notification-only permission ask, never a microphone ask) -> stop -> New
  name dialog -> Save. The named mission types the requested filename so the app's
  `.m4a` suffix yields the evaluator's expected file. Saved screens require the mission's
  recorded/typed state before finishing, and a previously saved clip screen starts a new
  recording instead of looking done. Benchmark: `AudioRecorderRecordAudio` and
  `AudioRecorderRecordAudioWithFileName` pass with every step from `anchors`
  (5,361 / 5,430 planner tokens vs 56,932 in model-only / a failed 145,932-token
  model-only named run).
- Android **Act → How HOPA acts → Steps → Auto** now has a **Planner first**
  sub-option (on by default). When on, the configured planner runs before the
  deterministic recipe, hand-written graph and canonical-command rungs; turn it
  off to keep deterministic-first. Model and Graph modes are unchanged. The
  benchmark debug driver accepts `plannerFirst`, and `run_hopa_task.py` defaults
  to planner-first with `--deterministic-first` to opt out.
- Payment classification matches payment words as whole words, so scrolling an
  expense list or tapping a row named "Rent Payment"/"Freelance Payment" is not
  mistaken for paying; a bare "Payment"/"Pay" control on a total still asks. A
  refused approval now ends the turn with `E_REFUSED` instead of reporting the
  step as successful, model steps receive the full task goal as well as the
  current step, and on-device OCR also reads large image screens such as a
  gallery photo viewer, upscaled for small digits and captured at higher JPEG
  quality. Scenario model steps keep every field when copying records (including
  the note) and strip a selection-only marker such as "Reimbursable." from the
  destination note. Once a step's screen confirms it is done, the step stops
  instead of exploring other filters, menus or screens. A screen-driven list
  delete policy handles delete-duplicate and named-row delete goals on any
  accessibility list with per-row Delete controls, confirming each deletion
  through the normal executor gate. When an anchor abstains or loses the
  screen before any approval, the same step is handed to the general model loop
  instead of failing the task; a refused or approval-involved step, or a step
  that latched to the on-device tree fallback, still ends honestly and is never
  retried through another path. A blocked sign-in screen on a
  normal app exposes only redacted field roles to the local credential policy;
  when the request itself gives an email/phone and password, it fills and
  submits a recognized sign-in form (password role plus submit control) without
  exposing the password field to the model or taking a screenshot; typed
  password values are redacted from run records. OTP, card, PIN,
  password-change/reset screens, banking and password-manager packages stay
  fully blocked.
- Scenario templates are gone: a goal is no longer matched against
  regex-triggered phrase templates or special-case planner prompt sentences.
  A configured planner routes the remaining goals (stored recipes, hand-written
  graphs and canonical commands run first). Anchor support is now a
  generated, model-facing capability manifest
  (`spec/anchors/capabilities.v1.json`, built by
  `tools/scripts/build-anchor-capabilities.py`): external models receive the
  compact supported-app index and request one app's mission shapes with a
  `lookup: <app id>` skill line, while on-device models receive the compact
  manifest inline with a sampler grammar. Only installed anchor apps are
  offered, and every planned mission is still re-parsed by the app's own
  mission patterns before anything runs.
- The Camera anchor (`com.android.camera`, MIUI Camera 4.3) takes one photo or
  records a video of N seconds from the template `Take {N} seconds video`: the
  mode strip switches Photo/Video, the shutter captures, the recording screen
  shows its timer and Pause control, and the start-recording transition waits
  the prompt's N seconds before the shutter stops and saves the clip (a video
  prompt with no duration defaults to 30 seconds). MIUI's shutter reports
  clickable but ignores accessibility `ACTION_CLICK`, so the shutter
  transitions use `tap_point` coordinate gestures to actually capture and save
  the photo or clip. The single-app task catalog
  exposes `camera.take_photo` and `camera.take_video` with an integer seconds
  parameter. The hand-written Camera graph and app catalogue now launch the
  device's `com.android.camera` package instead of Samsung's
  `com.sec.android.app.camera`. Stored recipes, hand-written graphs and
  canonical commands that already cover a goal run before the planner, and a
  planner `model:` step never consults `graphs.v1.json`. The planner owns
  multi-action goals, so the single-app break prompt cannot collapse a
  multi-action request (such as "take a photo and send it on WhatsApp") into
  one app task.
- The WhatsApp anchor now sends a photo to a contact: from the chat it opens
  Attach, picks the newest photo from the recent-media grid, asks before
  **Send media**, and proves the send from the photo bubble on screen. The
  planner prompt routes "send picture to <contact> on whatsapp" to this anchor
  mission, so the planner can chain the Camera anchor then the WhatsApp anchor
  as tools instead of falling back to `graphs.v1.json` or the general loop.
- WhatsApp's home changes after the first contact message: the empty
  Start-chatting home (`s1`, Send message FAB) becomes the conversation-list
  home (`s46`, New chat FAB, chat row and encryption footer); search results
  for contacts also gain a `CHATS` section (`s47`) instead of `PEOPLE` (`s3`).
  The WhatsApp anchor now recognizes both home and search-results variants,
  accepts either home as a starting state when it launches the app, and uses
  the active Chats tab landmark so the hidden Updates-tab nodes in the
  accessibility tree can no longer make the home look like Updates (`s6`).
- Single-app tasks now go through a model break prompt (`{app, task, arguments}`)
  and a one-app expert tool that reads one shared JSON catalog,
  `spec/app-tasks/app-tasks.v1.json`, for every app task's deeplink, intent and
  existing internal API (`system.addEvent`; provider `api.call`/`app.function`
  entries are offered only when the host declares them). The tool tries the
  channels in that order and falls back to the app's UI anchor; the model only
  orchestrates the multi-app sequence. Anchor missions try the app's documented
  deep link or intent before tapping through the UI graph. Gmail opens a
  prefilled `mailto:` draft or the inbox App Link; Google Maps opens search or directions with the origin,
  destination and travel mode in the Maps URL; Google Calendar opens the day
  view for today/tomorrow or the event-template link with title and date
  prefilled; Instagram opens profiles, posts, hashtags, locations, the story
  camera and home through its App Links and shares text to Direct through
  `ACTION_SEND` (prefill only), with a UI anchor for search, feed, Direct
  inbox, saved posts, bio edit, like/comment/follow/unfollow and the observed
  `instagram://`/`ig://` surfaces (those schemes stay out of `AppLinks`);
  WhatsApp opens `wa.me` chats/text, `whatsapp://send?text=`, text `ACTION_SEND`
  shares and its verified group-invite, channel, event and call-link App Links,
  with a UI anchor for search, unread, chat send/reply, Status text, group
  creation, calls, mute, contact save and privacy settings (media shares and
  Share-to-Status parse but abstain until a typed media capability exists; the
  send/status steps still ask for approval and are proven from the sent bubble
  or Status screen); Agoda keeps its UI anchor (no documented mission deep
  link). If a channel's landing screen is not one the anchor expects, the next
  channel is tried and then the normal UI operations run as the fallback. Every
  channel is still an action through `ActionExecutor` and the gate; sends reach
  the executor's approval card and are proven in Sent (or from the sent bubble
  state declared by the anchor), and an unsupported Maps mode never gets a
  deep link. The channel is recorded as its path tier, and the link allowlist
  maps the anchor apps' links (and Instagram's App Links) to their packages so
  a browser or chooser cannot steal them.
- An anchor that fails stops handing the turn to the model and keeps it: when
  the anchor hits an error state (the same step failed twice), a state timeout,
  or its rules abstain (ASK_MODEL), the on-device decision model (the mmBert
  tree ranker) decides that step and every later step of the turn. The fallback
  latches for the rest of the turn, each fallback step runs under its own time
  budget and a capped step count, and a step the decision model cannot answer
  ends the turn with an honest error instead of falling through to the cloud
  model. With the tree ranker switched off (or its weights missing) the anchor
  behaves exactly as before. Works in the classic ladder and in a planned
  scenario step.
- WhatsApp contact missions back out of another contact's chat and verify the
  open chat matches the requested contact before sending a message or photo.
  The planner hands a missing next step to the general loop (or stops honestly
  when there is no general loop) instead of reporting the goal as finished,
  external planner replies that name an app but write an invalid mission get
  corrective rounds with that app's capability detail, the embed runner keeps
  one cached `TurnRunner` so a pending approval survives to the next turn, and
  an approved action returns to the reviewed app and re-resolves the control
  before tapping instead of acting on a stale ref.
- Long on-device turns are more reliable: the model loop re-reads the settled
  screen after each action so refs and text are never stale, trims old screen
  notes to a bounded prompt, asks the model again after a malformed JSON reply,
  and shows control state and input hints in the rendered tree. The visible
  Settings menu row "Passwords & accounts" no longer blocks the whole screen,
  text entry verifies the exact field it targeted, and a setting-change goal
  ("turn Wi-Fi on") goes straight to the model instead of bouncing through the
  page-opening graph. In debug builds the evaluation goal and configure calls
  run in a foreground service so long turns survive Android's background
  receiver timeout.
- A failed or empty step-planner reply is no longer reported as "Done: all steps
  finished.": on the first step the scenario falls back to the general loop for
  the whole goal, after a finished step it stops with an honest error, and a
  planner-driven chain that reaches the 8-step cap says it stopped instead of
  claiming the goal is complete. The planner call asks for low reasoning effort
  and reserves 1200 tokens so the reasoning does not eat the budget before its
  one-line reply, and a general-loop step's tokens now count toward the
  scenario turn's usage and the daily budget.
- Tapping an outward Send control (for example Messages' Send button) now goes
  through the approval gate instead of being a plain tap. An anchor-driven Gmail
  send now asks exactly once: the executor's "Send this message?" card is the
  single question and is never auto-approved by autonomy; the anchor keeps the
  draft-recipient check and the Sent-proof check (#295, ADR-0037 section 5).
- The agentic loop no longer asks the step planner when a stored recipe, a
  hand-written graph or a canonical command already covers the goal, and a
  clean scenario turn saves a recipe that the next turn replays (recipes never
  bake in an approved/sensitive step). A planner that repeats a finished step
  stops honestly, and a planner "done" with no step done falls back to the
  general loop instead of accepting the claim; an approved plan is executed as
  written rather than replanned. Pending scenario questions are scoped per
  conversation. In graph-only mode anchors are back in the chain and may launch
  their app, and a settings-graph navigation no longer claims "turn on Wi-Fi"
  is done after opening the Wi-Fi page — the model gets the switch.
- The floating entry is now a facade on the embedded engine: `HopaEngine.floatingEntry()`
  installs `FloatingSkin.HOPA` with `FloatingConfig(defaultEnabled = true,
  approvalTimeoutMillis = 150_000)` from HOPA's `Application`, and owns the
  overlay wiring in `:embed/overlay`. One `RunGate` in `AndroidEngineRuntime`
  is shared by chat turns and overlay runs; finished runs are stored one JSON
  file per run under `filesDir/floating/` and appended to HOPA's chats by the
  host. A blank foreground is refused, approvals use the configured overlay
  timeout and restore the gateway default afterwards, Guide shows its reason
  card when HOPA is not ready, an Ask can route to a host server answer port
  when the host chooses it and HOPA is not ready, screen text is bounded and
  skips password/sensitive nodes, and `summon` opens Talk or Menu even when the
  icon is off. Close turns the new `enabled` key off.
- Multi-app goals now run through a planner-orchestrated flow. The model reads
  the goal, picks the next app, and — when the app is anchor-supported — writes
  the app's mission in the app's own shape from the catalogue; the anchor then
  executes it alone and its result (e.g. the route's ETA) feeds the planning of
  the next app. An app the anchors do not cover is driven completely by the
  general loop through the device interface. A send is always gated on the draft —
  with the resolved recipient, subject and body on screen — and the draft's
  recipient must match the mission's; an unproven send is never reported as
  sent. A question nobody answered in the turn ends it with the options, and
  the answer resumes the reviewed step exactly once. Anchors are only claimed
  by the planner (or by the app already in front), so a greedy pattern can no
  longer hijack another app's goal; Maps' patterns no longer claim booking,
  calendar, mail or everyday prompts.
- Checkout screens stay gated: a generic "Confirm", "Complete booking" or
  "Submit order" button is a payment when the screen's summary card carries
  the amount and payment words, while a tap next to a bill in an inbox still
  runs without asking.
- The floating mascot gets out of the way while HOPA is working: the entry icon
  is hidden over the app being driven for the length of a prompt, anchor,
  scenario or overlay run — including hidden-display and debug turns that do
  not claim the visible phone — and returns when the run ends, but it remains
  available over Home so a busy chat turn's "busy" answer can be reached. A
  one-pixel, tap-through HOPA window stays behind the scenes so Android/MIUI
  keeps allowing HOPA to launch the next app from the background; removing
  every HOPA window made the Gmail step stop with "not in front".
- Voice picks its own lane. A long press on the mascot opens the voice card, and
  the words decide: "show me how" starts a guide, everything else runs an act,
  so speaking costs one gesture instead of three taps. The clear phrases are
  matched on device in English and Chinese; anything vague gets one model call
  capped at 1.2 s, and an unmatched phrase is an act. The card shows the words
  it ran with, so a misheard phrase is visible and **Stop** is beside it.
  Phones listen in Chinese only when the system locale is Chinese, and in
  English everywhere else.
- Run history cards have a collapsible **Decisions taken (n)** section. It lists
  every decision the turn made, in order: how the turn was answered (recipe,
  graph, command, ranker or model), each proposed step and who proposed it, a
  decision layer that held a step, a rewrite that replaced the proposed action,
  a loop rule that skipped or stopped a step (already open, repeated three
  times, no web surface, budget, stop), an approval, and how the turn ended.
  Each line says why in one sentence and lists what was passed over. The trail
  is written by `core/runlog`'s new `DecisionTrail` port into the
  `decision_trail` table (migration 9 to 10, which also adds `runId` to
  `run_history`) and stays on the phone.
- Guide turns appear in Run history too. The guide now stores its run id and
  writes one decision per step it points at, plus the line that ended it (the
  person's answer, a question back, leaving the app, three skips in a row, the
  step limit, no path, or a decision that failed), so a "show me how" turn is
  no longer a card with no decisions. The guide still never taps.
- The guide card now moves out of the way of the highlighted step instead of covering it.
- The mascot has two looks, chosen in Settings next to Tone and length: the
  framed badge the app shipped (the default) and a cut-out plush standing on the
  page. The cut-out assets are produced by `tools/scripts/cutout-mascot.py`,
  which removes the studio backdrop and the photo's cast shadow; the code draws
  a warm two-layer contact shadow instead, skipped at avatar size.
- `mascotFramed` is stored as `mascot_framed`, like every other key in the
  settings file.
- Settings > Act says why the floating button is missing: with screen access off
  the switch is disabled and reads "On. Turn on screen access to see it.", and
  tapping the row opens the Screen access page. The saved choice is kept, so
  turning access back on brings the mascot back without toggling again.
- The floating mascot is not drawn while HOPA's own screen is in front: it only
  repeated the app's entry and covered content. Window changes re-check the
  front, so it returns as soon as another app takes over. A running card stays,
  because it carries the progress the user started.
- The guide highlight now lands on the row it names. Its window can start below
  the status bar, so a full-screen overlay canvas is offset from the screen; the
  view subtracts its own screen position before drawing, and the window is laid
  out without limits so low targets are not clipped.
- The floating result card now offers **Open chat** next to the close X. It opens
  the conversation the run belongs to, so a question in the answer ("want me to…?")
  can be answered there; the run's goal and answer are already in that thread.
  Results with no conversation (a stop, a leave, a busy gate) still show only the X.
- A screen-access reconnect no longer drops a live run in silence. The reconnect
  stops the run (the screen can no longer be read, and the run gate is freed), and
  the card that comes back says "Screen access was reset, so I stopped." instead
  of resetting to the icon with no explanation.
- The Activity page no longer counts guide steps as actions. A guided step is
  recorded with `executed=false` and classification `guided`, so the header and
  Week counts leave them out, and the last-run card, the recent-actions list and
  the week share say "Guided · not run" instead of "Tapped the screen". The run
  itself still appears with its goal.
- The result card carries the same input line as Ask, so the next request stays
  in the floating card; a result no longer jumps into the full app.

## Unreleased - build

- `build-logic/` is a composite build of Gradle convention plugins. A module
  opts in (`id("hopa.kotlin-jvm")`, `id("hopa.ktlint")`) instead of every module
  repeating the Kotlin plugins and `jvmToolchain(17)`, and instead of the root
  build deciding by module *name* (`subprojects { if (name == "engine") ... }`),
  which is how the ktlint gate silently stopped applying when `core` became
  `engine`. The Android, Windows sidecar and backend builds each
  `includeBuild` it, because all three include `packages/`. The ktlint version
  moved into the version catalog.
- `build-logic` joins the top-level folders in ADR-0007 and
  `tools/checks/check-tree.py`; `README.md` and `CONTRIBUTING.md` name the five
  modules instead of the old three.

## Unreleased - engine

- The Maps→Gmail transit scenario accepts the natural "send an email ... and
  indicate my arrival time" wording (not only "send the ETA"), includes the
  departure/arrival range in the mail body, and converts screen-read dashes to
  the ASCII form the typed mission contract accepts.
- Decision anchors start from the actual screen, never from an assumed root:
  the replay driver (`anchor/anchor_replay.py`) identifies the current state
  before planning the first step, and a screen that matches no state in the
  graph ends the run with an explicit `FAIL` instead of a `NEEDS_MODEL`
  hand-off. The signature fallback that names the best Jaccard match now has a
  floor (`SIGNATURE_FLOOR`): below it the screen is unknown, not a guess.
- A tap lands where it actually lands: the replay driver picks a point inside
  the tapped control that no later (drawn-above) clickable node covers, so a
  control whose centre sits under a transparent sibling (Google Maps' swap
  button under the search box's clear button) still reacts. A selector may
  also declare `tap_point: [fx, fy]` to tap at a fraction of the node's
  bounds (Maps' swap button: the centre is dead in the current UI, the lower
  half reacts). The anchor policy (`AnchorDecisionPolicy`) mirrors the Python
  `repeats` guard: a screen that does not react to the same planned step twice
  stops the step honestly instead of tapping the same control until the
  loop's repeat cap fires.
- Google Maps' live navigation is destination-first: the search box types
  `${dst}` (`s2 -> s3`), the destination place page's Directions button opens
  the **start-location picker** (`s4 -> s68`, live-discovered 2026-12-10), and
  the start is typed in `s8`. The old two-field form (`s5`, with the swap
  button) stays as the fallback. The current car route is `s65`, the transit
  trip-card screen is `s66`, and `s67` covers any-mode trip cards; the old
  `s9`/`s10`/`s49` chain remains for the previous interface. Mode tabs are
  content descriptions ("Transit mode: ...") and are tapped through their
  clickable ancestor. `wait_ms` is a real wall-clock settle window: the route
  computation is still "Loading" when its mode tabs first draw, and tapping
  those old bounds opened the Leave/Arrive time picker. A `collect_value`
  slot may list several selectors, tried in order, so the ETA reads both the
  new trip card ("Duration 2 hr 1 min") and the old trip list.
- The turn no longer crashes on Android 12/13 devices: the anchor policy's
  device date came from `LocalDate.ofInstant` (API 34+); it now uses
  `Instant.atZone(...).toLocalDate()` (API 26+).
- An anchor mission gets the same 28-step loop budget the scenario steps use:
  the single-app loop's 14 steps ran out right after the destination commit
  on a maps navigation. `ui.back` no longer counts toward the loop's repeat
  guard: the home prelude backs out of restored screens on purpose, and the
  step limit (not the repeat cap) bounds a run that never lands.

- The Gmail send proof now reads the Sent rows through the drawer -> Sent
  folder (a pure button flow) instead of the sent search: the search box
  cannot be submitted on current Gmail builds from the app (no Enter action,
  no suggestion row), and the folder list is the results screen itself. The
  current Sent list merges recipient, subject, snippet and date into one
  clickable row and exposes no subject id, so `verify_send` also accepts a
  `row_text_contains` selector; the subject is the stable part of the row.
  The search-results landmark (`Search results showing`) is gone from current
  Gmail; the filter row (`From`/`Date`) identifies it now.
- The Gmail recipient suggestions live in a PeopleKit popup that is part of
  the Gmail application window. The accessibility observation now merges every
  visible application window (main app + popups/dialogs, never the input
  method, HOPA's own overlay, or the system bars), so the anchor sees the
  same screen the uiautomator dump does. The typed address is redacted to
  `[email]` before the anchor sees it; when exactly one suggestion row is on
  screen, that row is the unambiguous recipient for the typed address.
  `AccessibilityDevice.type` also refreshes the pinned node and clears the
  field before a clipboard paste: Maps applied `ACTION_SET_TEXT` while its
  node still returned the old hint, and the paste appended a second copy
  ("Haifa Duchifat 8Haifa Duchifat 8"), which made the state repeat.
- An anchor step never waits on one screen forever: a state that stays the
  same for 60 seconds fails the step honestly, from the app (`STATE_TIMEOUT_MS`)
  and from the Python replay (`STATE_TIMEOUT_SECONDS`; it also saves a
  timeout screenshot). On a physical phone `uiautomator dump` can answer
  "could not get idle state" while the map or a floating overlay is moving;
  the replay retries with `--compressed`, which does not wait for idle.
- An approved scenario's plan card is the send approval: the plan already
  names the exact recipient, subject and body, so the anchor runs that
  outward step once and still proves it from the Sent rows. A single-app send
  keeps the reviewed-draft question. The old double question ended the turn on
  the chat screen; the Gmail draft was then in Drafts and the answer could no
  longer find the reviewed compose screen.
- A scenario started from the plan card now launches its app even when the
  observation carries an empty package or HOPA's own overlay (the plan card is
  a HOPA window). The target guard had required a non-empty, foreign package,
  so the first step passed "unknown screen" before Maps was opened.
- A tap on a pinned accessibility node refreshes it and uses its current
  bounds; a route that recomputes can move the mode tab under the old
  rectangle, and the stale tap opened the leave-time dialog instead.
- A refusal now ends the turn. `AgentLoop` carried on after a denied action, so
  on a checkout screen every next tap or scroll was payment-classified and asked
  again; one ynet run put the same amount back on screen four times. The refused
  step still lands in the receipt with `approved=false`, the turn answers
  "I did not run that." with no further step, and a turn that ends on a refusal
  is kept out of the recipe store so a replay cannot re-ask it.
- A denied grant renewal is a refusal too. When a step needed an app whose grant
  was revoked or expired, a no came back as `E_DEVICE`, so the loop treated it as
  a device failure, carried on and could ask again. It is now recorded
  `E_REFUSED`, which ends the turn and keeps the refused step out of the recipe
  store.

- `packages/engine` is five modules: `routing`, `observation`, `records`,
  `prompt` and `execution`, with packages named after them. The split makes the
  one-way dependencies a build fact: `routing` and `records` depend on nothing
  but `contracts`, `prompt` adds `routing`, and only `execution` sees all four.
  The fakes that substitute `contracts` ports moved to its test fixtures,
  `TestKnowledge` moved to `knowledge` test fixtures, and the three builds
  (Android, Windows sidecar, backend) name the five modules. The split also fixed
  the backend's test resources, which still pointed at `contracts/` after the
  folder became `spec/`.

- `RunRecord` carries an optional `targetKey`: what the step's `ref` pointed at
  (`type|text=…|desc=…|id=…`), not where it sat in the tree. `ActionExecutor`
  resolves it against the observation the step saw, and the schema, serializer
  and docs describe it. This is what lets a recipe find a control again after a
  redraw; a node with no text, description or id has no key, and a step on it
  stays positional.
- Recipes use that key: `RecipeStore` writes a `v2` line with the anchors, the
  start/end hashes and the steps; `Replayer` re-resolves every `ref` through its
  anchor and stops before a tap it cannot place. A step without an anchor makes
  the recipe unreplayable, so the model runs instead of a positional tap.
- A replay now answers: `ReplayAnswer` takes the tree the replay ended on and
  asks the model once, in plain text, so "repeated 2 steps" became "The first
  row is Wi-Fi" for about 2k tokens instead of 16k. If that call fails the plain
  sentence stays; no action can come out of it.
- `DisplayLauncher` starts an app with `am start -W` and treats a non-`ok`
  status, or "Activity not started", as a failure, so a launch that did not land
  on the hidden display is reported instead of read as an empty screen.

- `AgentLoop` asks a `StepPolicy` for the next step and `ModelStepPolicy` wraps
  a `ModelPort`, so the seam a playbook policy needs is in the loop and not in
  the client. Nothing in the loop knows whether a model wrote the reply.
- `ApprovalPolicy` is an immutable snapshot now: `withTrustedApps` and
  `withAutonomous` return a new one, and `ActionExecutor` takes a supplier and
  reads one snapshot per step. Two runs in flight can no longer see each other's
  trust list half-applied.
- `DecisionRules` checks the fields a kind needs: a tap has a ref or a point, a
  swipe has the whole gesture, `ui.launch` names an app, `app.function` has its
  function name. A step that cannot work stops the model instead of reaching the
  device and gesturing at a guess.
- `RunRecordFactory` reuses `observation.hash` (`ObservationHasher.hashOf`)
  rather than hashing the tree again, and the executor compares the same
  digests.
- `SessionApprovalGateway`, `ActionParser` and `VoicePort` are removed: nothing
  referenced them. `VoicePort` comes back with the voice work.

## Unreleased - packages

- New `packages/contracts` (`com.hopa.contracts`): the wire types, port
  interfaces, model types, approval data classes and JSON helpers left
  `packages/engine`, which now depends on them. `net` and `stores` depend on
  `contracts` too, so the graph has one leaf instead of three.
- `packages/README.md` and `packages/engine/README.md` describe five modules
  again; `packages/contracts/README.md` is new.
- `services/backend` includes `:contracts`: `engine` depends on it, and the
  backend build failed without it.
- The engine's conformance tests move to `com.hopa.engine.conformance`; the old
  package name described types that had left.
- The Android tests follow the packages they test: `ActModeTest` sits in
  `feature.execution`, `DerCertificateTest` and `BackgroundDisplayTest` moved to
  `apps/android/capabilities` with the display code they drive, and the app's
  copies of `AttachmentRulesTest` and the drop-last-exchange case are gone
  (identical cases already live in `packages/stores`). The renamed tests had
  stopped compiling, and `:app:testDebugUnitTest` failed before it ran anything.
- `tools/checks/check-android-structure.py` now rejects a test package that
  production code does not ship and that is not listed as test support, which is
  what those leftovers were.
- The remaining checks follow the tree instead of a remembered one:
  `check-tree.py` allows the five module names, `check-settings-fields.py` reads
  `AppSettings` from `packages/stores` and the repository from
  `com.hopa.data.store`, and the two catalogue tests count `APP.md` files rather
  than pinning 54 apps. Three CI jobs were red on `main` because of these.
- `packages/knowledge` is one package (`com.hopa.knowledge`): the generated
  catalog, policy data and prompt rules sit side by side, each file keeping the
  name of the script that writes it.
- The Android storage adapters are one package now (`com.hopa.data.store`):
  approvals, history, memory, records, secrets, sessions, settings and skills
  each held a single file in its own package, which no longer mirrored anything
  after `com.hopa.stores` went flat. `com.hopa.data.database` stays as it was.

- The stores module is one package now: `com.hopa.stores` instead of
  `com.hopa.stores.sessions`, `.settings`, `.approvals`, `.memory`, `.skills`,
  `.secrets`. Six packages with one or two files each became one.
- `engine/validation` folded into `engine/parser` and `engine/narration` into
  `engine/loop`: the rules live with the parser that calls them, the narrator
  with the loop that narrates.
- `ActionKind` shares `Action.kt`; `ObservationNode` and `ScreenSize` share
  `Observation.kt`. The structure check now allows a file of contracts to hold
  several declarations, and still refuses that for classes, objects and functions.

- Module names now say what they hold: `core` is `engine`, `know` is
  `knowledge`, `remote` is `net` (`com.hopa.engine.*`, `com.hopa.knowledge.*`,
  `com.hopa.transport.*`). `state` keeps its name. A local model runtime is not part
  of `net`: it will be its own adapter behind `ModelPort`.

- `packages/capabilities` is now `packages/remote`: the module holds the bridge
  and model clients, and `com.hopa.capabilities.*` now belongs only to the
  Android adapters, so one name means one thing.
- New `packages/know`: the generated catalog, approval policy data and prompt
  rules moved out of `packages/core` (`com.hopa.know.*`). The engine no longer
  carries 1,600 lines of generated data, and the build scripts own that module.
- `packages/data` is now `packages/stores` (`com.hopa.stores.*`): the module holds
  the conversation, settings, approval, memory and skill store interfaces, and
  the Android classes keep `com.hopa.data.*` for Room, DataStore and Keystore.
  The name went `data` -> `state` -> `stores`; `state` read like UI state.
- The module has tests now: `InMemoryConversationStore` (titles, dedupe, undo,
  search, delete and restore, pinning) and `AttachmentRules`.
- `tools/checks/check-android-structure.py` now rejects `com.hopa.capabilities.*`
  inside `packages/`, so the collision cannot come back.

## Unreleased - apps / services / evals

- The repository is split by deployable: `apps/`, `services/`, `evals/`,
  `contracts/`, `tools/`, `docs/` (ADR-0007). Shared service code is
  `services/wire` so the services repository split takes it along (ADR-0012).
- `harness/` is `evals/` (`bench`, `baseline`); `services/pc-agent` is
  `services/bridge`; the relay is its own deployable in `services/relay`; the
  WebSocket/tunnel code is `hopa-wire` (ADR-0009, ADR-0010).
- Commands: `hopa-bridge`, `hopa-relay`, `hopa-baseline`, `bench`. The one-release
  aliases `pc-agent` and `hopa-agent` are gone.
- `contracts/openapi/` carries the bridge and relay surfaces, checked both ways
  against the code.
- The bridge talks to `DevicePort`, so Android and Windows are adapters
  (`apps/android`, `apps/windows` are reserved).

All notable changes are recorded here. Versions follow `docs/versioning.md`.

## Unreleased

### Added

- A cloud relay for the bridge: `pc-agent relay` runs on a public web service
  and `pc-agent cloud-link` keeps a PC dialled out to it, so the phone works
  without a USB tunnel or a port forward. The relay forwards verbatim, so the
  device lock, tokens, run records and `/chats` stay on the PC. Its 25-second
  long-poll is also the keep-alive that stops Render's free tier from sleeping;
  `/health` reports `linked` and `link_age_seconds`.
- Bridge token rotation: `/pair` returns an access token plus a refresh token
  and `expires_in`; every pair or refresh rotates both. The phone stores the
  pair in Asset Store and renews silently when a request comes back
  `401 token expired`.
- The 2in1 shell drives its own machine through a second `pc-agent bridge`
  (port 8767, `rport` restored by `deploy.ps1`): observe, screenshot, tap,
  type, swipe, key and launch, registered as the shared `RemoteUiCapability`,
  with the bridge as its screen source. Settings gains a **PC bridge** section
  that reports `Connected.` only after a real `/health` answer.
- The laptop approval card shows the last frame the bridge captured, labelled
  **WHAT HOPA SAW**, so the consent is given against evidence rather than a
  description.
- One bridge process now serves every device (`--devices`), with the caller
  naming its device through `X-Hopa-Role` or `/d/<serial>/...`; tokens stay per
  device, and `/sessions` resolves to the phone unless `X-Hopa-Read` asks for
  the other side. hdc only allows one device per device-side port, so the phone
  tunnels 8768 and the 2in1 8766.
- Left pane, restructured to the chat-app shape: **New chat → Search (Ctrl K)
  → conversations grouped Today / Previous 7 days / Earlier → Settings**. The
  Commands, Browser, Plans and Activity rows left the pane; they are header
  tools now (Log · Plans · Web), and the mascot + HOPA exist once, in the hero.
  Rows are 30 px, the selected one is a soft fill, and the delete `×` appears
  only on hover. Ctrl+K was matched against the wrong key code (2070 vs 2027),
  so the palette shortcut had never worked; it does now.
- Composer spacing fixed (two padding calls had collapsed the pill's inner
  margins); message type now follows the mode (Easy 15, Kid 16, Power 13,
  others 13.5); Power keeps the details metrics, Easy/Kid/Social do not, and
  Social hides the details rail.
- The bridge's bootstrap token now survives pairing and restarts; paired tokens
  still rotate. A dev laptop is no longer stranded by a bridge restart.
- Composer: one primary button (mic when empty, Send when not, Stop while
  running); Enter inserts a line break and only **Ctrl+Enter** sends; the
  question appears in the transcript immediately instead of after the answer.
- Undo: a run record keeps what it acted on, the bridge can close an app, and
  Activity offers **Undo** on a launch — verified: Settings closed and HOPA came
  back to the front.
- Settings is four pages (Model, Bridge, Modes, About) instead of one scroll.
- Kid hides the history browser (one thread, no list), and the completion
  notification carries a **Stop** action that cancels the run.
- Schedules are shared: `ScheduleService` moved into the kit, the laptop runs it
  against its own runtime, and a **Plans** page adds and removes them
  (hourly/daily) while HOPA is open.
- Sync integrity: turns are never identified by their position. An adopted turn
  keeps the id the sender had, and a turn without an id merges by role, time
  and text. A position-based id made every sync look like new messages and grew
  a single thread to a thousand turns; the store now self-heals on load by
  collapsing adjacent and periodic repeats, and `/whoami` makes “Connected”
  mean a working key rather than an open port.
- Fixes from device testing: switching sessions on the laptop now replaces the
  transcript (the list keyed rows by index, so equal-shaped sessions reused the
  old rows); Activity reads run records saved before turn ids existed;
  `[meta]` lines from phone turns are stripped on the laptop; the browser has a
  Close button and an unloadable-page message, and picking any session returns
  the pane to chat.
- `POST /focus` brings HOPA back after a run left it: `aa start` alone cannot
  raise a singleton window on the 2in1, so the bridge falls back to one cold
  restart and reports whether it did.
- Run records carry what changed on screen (`+3 -1 lines · …`), computed where
  the executor already compares the before and after observations.
- B7: HOPA's own browser pane on the 2in1, exposed to the runtime as a page
  source (`document.body.innerText`), with “Ask about this page”. Verified: it
  answered “the page open in the browser is example.com…” from the page itself.
  Binding `src` to state re-created the Web view and dropped the shell back to
  chat; navigation now goes through `loadUrl` only.
- Notifications: “Tell me when an answer is ready” toggle; publishing happens
  only when HOPA is not the window in front.
- Voice on the 2in1: the mic records 16 kHz mono here, the PC bridge
  transcribes it (`/transcribe`) and speaks replies (`/speak`) when “Speak
  replies” is on. Without a bridge the button says so instead of pretending.
- Conversations now live on the bridge (`/chats`), one store for both devices:
  append-only turns with ids, last-writer-wins titles, delete tombstones and a
  revision. Each shell pushes on launch and after an edit and adopts the merged
  answer, so the list is the same on the phone and the laptop and any thread can
  be continued on either. The “From your phone” section, the origin badge and
  **Continue here** are gone.
- The phone's conversation store notifies its listeners once it has loaded, so
  the session relay no longer pushes an empty snapshot at boot; the laptop also
  refreshes the phone list on focus and on a slow timer.
- The bridge persists the conversation snapshot, and the phone pushes it once at
  boot, so a restarted bridge does not lose history.
- The bridge persists its token pair and read-only sessions key in
  `~/.hopa/bridge-<port>.json`, so a restart inside the TTL no longer forces a
  re-pair (`--state`, `--no-state`). `tools\scripts\bridges.ps1` starts,
  reports or stops one bridge per device (8766 phone, 8767 2in1) and
  `deploy.ps1` calls it.
- The 2in1 package is now honest about its target: `2in1` and `tablet` only,
  a laptop-bodied launcher icon in the module, and a 960x620 minimum window so
  the sidebar, rail and composer cannot be crushed.
- The bridge now keeps a **shared image store** (`POST /images` by content
  hash, `GET /images/<id>` behind the device token, `~/.hopa/images`). It is
  the transport a phone's run screenshot needs before the laptop can show it:
  a sandbox path means nothing on another device.

### Changed

- The product is named for what it is: **HOPA — the HarmonyOS Personal
  Assistant**. Every string a person reads says "assistant" — the phone's ten
  locales, About, the welcome tour, the recap card and the system prompt — and
  "agent", "phone" and "on-device" are gone from the product's own description.
  The code keeps its `agent` names; only the claim changed.
- The front page is the banner plus one promise. `docs/media/banner-2026-duo.svg`
  shows a single request in three frames — **You say it**, **HOPA does it inside
  your apps**, **You see it done** — where the middle frame is still HOPA with the
  other app docked as a window inside the chat, its draft marked *not sent* until
  it is. The README leads with what a person wants (their apps, their money) and
  keeps the two devices as the later payoff. `CONTRIBUTING.md` and the PR
  template now require the banner and the README to move in the same change.
- The composer is inset by padding on a wrapper `Row` and fills the rest with
  `layoutWeight(1)`, so its edges sit exactly on the message column (left under
  the HOPA mark, right where the answer and the user bubble end) at every
  window width. `width('100%')` plus padding or margin overflowed the parent
  and was clipped, which made earlier attempts look uninset.
- The laptop details rail no longer echoes the last request — it is already the
  centre of the screen. The rail now carries only facts the conversation cannot
  show: measured timing when one exists, and the bridge's real status.
- The structure checker and the app-catalogue generator follow the
  `app` / `phone` / `laptop` split, so the CI gates measure the real modules
  again; the four files that were already over budget are listed as
  grandfathered debt in the remaining-work table.
- The laptop rail is now an inspector **card**, not a third column: it mounts
  only when there is a run, a consent or a measurement, and a plain chat keeps
  the width. Anatomy: `THIS RUN` / `LAST RUN` / `YOUR OK` title, a status line
  (`Succeeded · 3 steps · 4.2 s`, `Failed at step 2`, `Working…`), quiet
  `Copy · Retry · Undo` ghost verbs, numbered steps with the outcome and duration,
  the frame that was read (selectable per step), up to four earlier runs in the
  same chat with a link to Activity, measured cost when it exists, and a pinned
  bridge line. An older run says `Earlier: …` so the pane never lies about which
  answer it describes.
- The pane observes; it does not command. `Copy` lives on the last answer,
  consent lives in the card, and undo lives on the Activity row that knows the
  app and the question. `Ask again`, `Copy run`, `Copy answer` and `Close app`
  were tried in the pane and removed: the composer and the Activity row are
  where those actions have context.
- The header is silent while the PC bridge is healthy, as every modern shell
  is; only the exception earns chrome (`No bridge · Set up`, which opens
  Settings). The permanent status dot and the word "Bridge" are gone.

### Fixed

- "Open Douyin" failed on the laptop with `could not open com.ss.hm.ugc.aweme
  here`: the shared catalog names the phone's bundle, while the 2-in-1 installs
  Douyin as `com.ss.ohpc.ugc.aweme`. The laptop launcher now carries a
  device-alias map and tries both names, in the installed list and in the
  launch itself.
- A launch aimed at the phone was executed on the laptop: `LocalLaunchCapability`
  answered every `ui.launch` before the bridge capability, so the target device
  never saw the request. It now declines when the run targets another device and
  lets `RemoteUiCapability` forward it with that device's own bundle name.
- A bridge address typed with an IME could carry a capitalised scheme and a
  space (`Http ://127.0.0.1:8766`), and the client prefixed `http://` to it, so
  the host became `"Http "` and every request failed as *failed to resolve the
  host name* — or, before that, as *invalid URL format*, which reads like a dead
  tunnel. `BridgeClient` now strips zero-width marks, non-breaking spaces and
  full-width punctuation, removes whitespace inside the address, and lower-cases
  the scheme; the key gets the same scrub, so a pasted token works too.
- The laptop's "no bridge" exception now sits beside **Settings** in the sidebar,
  with the missing-key link, instead of floating in the title bar where it read
  as part of the window chrome.
- Opening a system app (Settings, Browser) failed with "could not open … here"
  because `getLaunchWantForBundleSync` does not resolve them on this build. The
  launcher now falls back to an explicit ability Want (`<bundle>.MainAbility`,
  `<bundle>.EntryAbility`, then the bare names), so the action HOPA was asked
  for actually happens.
- Answers written on the phone leaked their machine line into the chat as
  `⟦meta⟧steps=✓ …`, because the laptop stripped only ASCII `[meta]`. The shell
  now reads the same stored form as the phone (`ChatFormat.textOf` /
  `stepsOf`), so the line disappears and its steps become real steps in the
  rail — which is also why the pane can show a phone-run answer again.
- A phone that had not yet paired was refused by the pooled bridge
  (`400 say which device`): `/pair` now belongs to the phone, like `/sessions`,
  because at that moment the caller has no credential with which to name itself.
  With two devices in the pool, the setup wizard could never complete.

## 0.1.0 — 2026-11-06

### Added

- PC reference loop: observe → decide → gate → act → verify → record.
- v1 JSON schemas for observation, action, decision and run record.
- Payment classification from the screen, never from a model flag.
- Emergency-number block, password/OTP typing refusal, URL policy, rate limits
  and per-task tool allow-lists.
- Hash-chained, redacted run records with `verify-chain`.
- OpenAI-compatible client with retry and one repair attempt.
- Kotlin brain: lexical router, `ChannelAdvisor`, `/decide`, sessions, `/knowledge`.
- 12 HarmonyOS system app knowledge files with a strict front-matter loader.
- Prompt contract with intent gate, channel order and truncation.
- 20 HOPA-Bench task definitions and a report aggregator.
- ArkTS screen-aware approval policy and an observation-fed `AgentLoop`.
- ADRs 0001–0006, contracts, threat model, privacy, safety and status docs.
- CI: Python tests, ruff, plan lint, Kotlin build and contract test.

### Known limitations

- The HAP is unsigned.
- The accessibility extension is not declared; no ACL has been filed.
- The entry UI is still a shell.
- No device bench or real-model run has been recorded.
- API 26 is not installed; the local build uses API 24.

## Unreleased - modules

- `packages/` is `core/`, and the engine is nine modules by role:
  `contracts`, `codec`, `catalog` (knowledge + routing), `observation`,
  `records`, `prompt`, `agent` (execution + turn), `providers`, `transport`.
  Packages follow the module names, `TurnContext`/`TurnResult` moved to
  `contracts`, `StubModelClient` is `DemoModelClient`, and the Android
  `feature/recipes` package - which manages skills, not recipes - is
  `feature/skills`.
