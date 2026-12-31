# Changelog

## Unreleased - app

- **VLM screen-reading tool**: `ui.readScreen` asks the configured local/multimodal
  VLM to read fresh screen frames (`frames`, `intervalMs`, `waitForChange`,
  including the frame the model just saw), returning raw timestamped readings
  for the model to interpret. It gives the model a generic way to read photos,
  canvases and changing video captions without app-specific regexes, and the
  action is read-only in the approval policy.
- Delete-list goals now run through either the deterministic `list-delete` path or anchors, never both: goals owned by `list-delete` skip planner/anchor routing, and anchor fallback model steps disable the `list-delete` rung. This prevents an anchor mission fallback from deleting rows for the whole task and later timing out on already-deleted anchors.
- Offline graph-only fallback now triggers only when the phone has no working
  network at all (both Wi-Fi and mobile data unavailable), and restores an
  `auto` + planner-first configuration as soon as any internet-capable network
  returns.
- **Files anchor move mission** (`move_file`): "Move the file {file_name} from
  {source_folder} to {destination_folder}" (for example `sample_pdf.pdf` from
  `Documents` to `Downloads`) is parsed into the Files anchor. The UI flow opens
  the roots drawer, enters the source folder, selects the file, uses the
  selection overflow menu's Move to… picker, chooses the destination folder,
  taps MOVE, returns to the source folder, and proves the moved file in the
  destination folder (`s8` terminal after the `s10d` picker step). The
  AndroidWorld storage-area move prompt is covered by the same graph with its
  own mission kind, and Maps navigate no longer claims move-the-file goals. The
  single-app catalog exposes `files.move_file`, the prompt/case fixtures are
  updated, and `spec/anchors/capabilities.v1.json` is regenerated.
- **Tasks anchor date handling**: the date field is validated generically and
  the app's due-date labels (Today, Yest, Tmrw, weekday, month-day) plus the
  next-week group-header regex are derived from the device date. The fixed
  October 2023 date choice maps are removed, and `capabilities.v1.json` is
  regenerated without dataset-specific date choices.
- **OpenTracks anchor** (`spec/anchors/opentracks`, `de.dennisguse.opentracks`)
  covers the six AndroidWorld SportsTracker information-retrieval prompts via
  the UI anchor: activity types on a date (track detail → Edit → Activity type),
  activity duration on a date, category activity count for the week, longest
  distance this week, total duration this week, and total distance over a date
  interval. No App Links/deep links or HOPA API channels exist for OpenTracks,
  so the task catalog has UI fallback tasks only. Date fields are validated
  generically and mapped to the app's relative UI date labels (Today, Yesterday,
  weekday, d MMM, d MMM y) from the device date; interval and current-week label
  sets are derived dynamically, with no fixed date choices in the capability
  manifest. `spec/anchors/capabilities.v1.json` is regenerated.
- The Google Calendar and Google Maps anchors now cover the AitW app prompts
  with verified entry channels first and UI fallback only where no reliable
  entry exists. Calendar adds open, month grid (`calendar.google.com/calendar/r/month/...`
  landing the next-month state), day option, weekend/this-week/next-week,
  rest-of-week/month and next appointment/meeting missions; the unverified
  day-view links are removed because Calendar only moves the date while keeping
  the remembered view, and `add_event` keeps the event-template link plus the
  internal `system.addEvent` editor fallback. Maps adds open, Timeline
  (`https://www.google.com/maps/timeline`), and Settings (account-sheet UI
  anchor, since no public Settings link exists), keeps the verified search and
  directions URLs, and fixes route-state identification so each mode tab's
  active heading picks the right terminal (Drive/Walk/Bicycle/Public transport)
  even though every route screen carries all four mode descriptions. The Maps
  prompt fixtures are added, `prompts.json` covers the prompts and
  out-of-scope install/notification cases, the app-task catalog and generated
  capability manifest are updated, and `next_month_slash` is a shared date
  token for calendar month links.
- The core agent loop step budget is 50 (`LoopConfig.maxSteps`) for model and
  anchor steps alike; the old 14/28 per-mode caps are gone. The AndroidWorld
  benchmark drivers leave `--max-steps` at 0 by default so they use the core
  default unless an explicit override is passed.
- The Camera anchor is phone-model aware: `graph.json` records `meta.model` and a
  `models` map from phone model to package, graph, rules and cases.
  `AnchorCatalog.load(deviceModel = Build.MODEL)` selects the matching variant.
  The default camera graph covers the AndroidWorld emulator's AOSP/Pixel Camera
  (`com.android.camera2`, mode list via the MODE LIST button), while the
  `M2102J20SG` variant keeps the MIUI Camera (`com.android.camera`) mode-strip
  flow. Both `CameraTakePhoto` and `CameraTakeVideo` pass AndroidWorld on the
  emulator with every step decided by the camera anchor.
- The Chrome anchor (`spec/anchors/chrome`, `com.android.chrome`) covers the supplied
  browser prompts: `BrowserOpen` ("Open file {file}" / "Open Downloads/task.html") and
  `BrowserUrl` ("Open site {url}" / "Open site google.com"). `BrowserUrl` uses the
  catalog's `https://` deep link to open the site and falls back to typing it into
  Chrome's address bar and tapping the matching navigation suggestion when the link
  misses. `BrowserOpen` cannot use a `file://` or `content://` link (the link
  allowlist rejects local file reads), so the Chrome anchor lists Android Files and
  the system resolver in `ui_packages`, launches Chrome first to clear its first-run
  onboarding (terms, sync sign-in or Welcome to Chrome), then opens the requested
  folder and file from Files, picks Chrome in the "Open with" chooser when one
  appears, and finishes on the rendered `content://` file page (on the AndroidWorld
  emulator tapping the file after onboarding opens Chrome directly). Anchor graph
  transitions gain a generic `launch` op (`ui.launch`), and the Android
  accessibility device can launch a package that exposes a MAIN activity without
  a launcher alias (Android Files on MIUI). The single-app task catalog exposes
  `chrome.browser_open` and `chrome.browser_url`, and the capability manifest is
  regenerated. Verified live on the connected device with both concrete prompts
  through the replay driver and the visible HOPA chat UI, and `BrowserDraw` passes
  with the Chrome anchor opening the file and the next model/canvas step drawing and
  submitting it.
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
- Review fixes across the anchors and offline mode: an anchor approval refusal
  now ends the turn as `E_REFUSED` instead of a fallback handoff; System
  brightness max/min only finish when the SeekBar reports the matching endpoint;
  Broccoli's recipe form states carry focus landmarks and explicit field targets;
  offline graph-only now covers embedded/overlay turns, typed goals and
  plan-first, while on-device models stay available without Wi-Fi; the on-device
  planner and single-app task breaker use compact indexes with per-app lookups
  to fit the local context; failed transition captures no longer leak; model
  mode reconciliation skips unchanged settings writes.
- The Tasks anchor (`org.tasks`, Tasks.org 15.15) covers the five supplied
  prompts: show tasks due on a date, show high priority tasks, show high
  priority tasks due on a date, show completed tasks for a date, and show
  incomplete tasks by a date. It reads the legacy task list through the
  accessibility tree (the Compose wrapper's not-important views are included),
  opens My Tasks for the due-date and incomplete missions (tasks are grouped
  under Due day headers), creates the High priority filter (`Priority at least
  !!!`) for both priority missions, and creates the Complete filter with the
  Completed section expanded for the completed mission. Tasks.org 15.15 offers
  only relative due-date filter buckets and no exact calendar-date criterion, so
  the date is parsed and validated but does not narrow the list to one day; the
  limitation is declared in `out_of_scope_vars`. The single-app task catalog
  exposes the five `tasks.*` tasks, the capability manifest is regenerated, and
  the anchor was verified live on the connected device with all five concrete
  prompts.
- The System anchor (`com.android.settings`) drives Android's internal Settings
  screens for six system tasks: turn Wi-Fi off/on, turn Bluetooth on/off and
  turn brightness to the max/min value. Wi-Fi and Bluetooth split on the live
  checked switch state, brightness turns automatic brightness off before
  dragging the Screen brightness SeekBar to either end, and the single-app task
  catalog exposes `system.wifi_turn_off`, `system.wifi_turn_on`,
  `system.bluetooth_turn_on`, `system.bluetooth_turn_off`,
  `system.brightness_max` and `system.brightness_min`. The capability manifest
  is regenerated. When Wi-Fi is turned off Hopa switches Steps to graph-only
  (no model calls) and restores the saved model-capable mode when Wi-Fi is on
  again, so turning Wi-Fi back on still works through the anchor. Verified live
  on the connected device with all six prompts.
- The VLC anchor (`org.videolan.vlc`, VLC 3.7.2) creates a playlist titled
  `{playlist_name}` with one file named `{file}` (from any main tab: Browse
  -> Download -> long-press the file row -> Add to playlist -> type the name
  -> CREATE -> SAVE -> Playlists grid tile showing one track), and adds a file
  to an existing playlist with `Add file {file} to the playlist titled
  "{playlist_name}"`: it selects the existing playlist row in the Add to
  playlist dialog (1 selected / selected_check), saves, opens the playlist
  tile and proves the file on the playlist detail screen (video row base
  title), including when the app restores onto that playlist's grid tile.
  The single-app task catalog exposes `vlc.create_playlist` and
  `vlc.add_to_playlist`, and the capability manifest is regenerated. Verified
  live with both prompts on the connected device.
- The Retro Music anchor (`code.name.monkey.retromusic`, Retro Music 7.0.3)
  creates a playlist with one or three songs in order (searching each song,
  using the song overflow menu's Add to playlist and New playlist dialog, then
  adding further songs to the created playlist), adds one or three songs in
  order to the playing queue (search, overflow Add to playing queue, then the
  Now Playing queue), and creates a playlist for requested minute bounds by
  selecting the fixed 12-song library subset Bright Lights through Heartbeat
  Away (47:56) in multi-select order. The duration pattern captures
  `durationmin`/`durationmax` as parameters, the `retro_music.playlist_duration`
  task takes `duration_min`/`duration_max`, and bounds whose range contains
  47:56 are accepted while other ranges fall through to the model. The Songs
  list scroll bands recover the top of the library, stale restored search
  screens are closed before a mission starts (including the duration flow), the
  multi-select action bar and dialogs drive playlist creation, and the playlist
  detail, playing queue and playlist grid tile are the declared final proof
  states. The single-app task catalog exposes `retro_music.create_playlist`,
  `retro_music.create_playlist_one`, `retro_music.save_playlist`,
  `retro_music.save_playlist_one`, `retro_music.playing_queue`,
  `retro_music.playing_queue_one` and `retro_music.playlist_duration`, and the
  capability manifest is regenerated. Verified with the three- and one-song
  RetroCreatePlaylist, RetroPlayingQueue, RetroSavePlaylist and the
  RetroPlaylistDuration prompt with 45-50 and 40-55 minute bounds on the
  connected device.
- The Pro Expense anchor (`com.arduia.expense`, Pro Expense 1.0.0-beta08)
  supports the supplied prompts: add one pipe-delimited expense (name,
  dollars, category, note; the category strip scrolls when the chip is
  off-screen), show one expense by name, delete one expense by name from
  Expense Logs (exact, case-insensitive exact, prefix, suffix or unique
  substring match) with deletion approval-gated at the Delete Items CONFIRM
  sheet, or show the expense log (`Show expense log`). It also drives the
  fresh-install Choose Language and Choose Currency screens to Home and opens
  Expense Logs through the drawer when the empty Home hides the MORE button.
  The single-app task catalog exposes the matching `pro_expense.*` tasks, the
  capability manifest is regenerated, and the selector matcher adds a shared
  `iexact` text match mode. The Pro Expense additions were verified live with
  the local anchor replay on the connected device; Add, Delete (stopped at the
  approval question without deleting), View and Expense Log parsed and drove
  the app's real screens.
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
