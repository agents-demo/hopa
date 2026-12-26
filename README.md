<div align="center">

<a href="docs/media/HOPA-demo-2026.mp4"><img src="docs/media/banner-2026-duo.svg" alt="HOPA — Say it. Done. HarmonyOS Personal Assistant." width="100%" /></a>

<br/><br/>

[![Status](https://img.shields.io/badge/status-working%20prototype-orange.svg)](docs/project/status.md)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/HarmonyOS-6.1%2B%20%C2%B7%20verified%20on%207.0-0A59F7.svg)](docs/guides/harmony/setup.md)
[![Tests](https://img.shields.io/badge/pc--agent-121%20tests-brightgreen.svg)](services/bridge/tests)

</div>

# HOPA

**You have better things to do than tap through menus.**

Say what you want in your own words. HOPA uses your apps for you: opens them,
taps, reads and answers. Then it tells you what happened — and it asks before
money moves.

**▶ [Watch the 62-second demo](docs/media/HOPA-demo-2026.mp4)** — HOPA saying
hello, then the real Bilibili app and a real Weibo post, end to end.

> **Working prototype on HarmonyOS 7.0.** Chat, browsing, app control through the
> PC bridge, the run pane and the payment gate are real. Next in line: local app
> control (Huawei's ACL), MCP tool calling and Chinese.
> [What comes next →](docs/project/status.md)

## What it looks like

<table>
<tr>
<td width="25%" align="center" valign="top">

<img src="docs/media/android-plush-empty-2026-11-19.png" alt="HOPA home: the plush mascot and two example asks" height="420" />

<br/><sub><b>Home.</b> One sentence, three gentle suggestions.</sub>

</td>
<td width="25%" align="center" valign="top">

<img src="docs/media/chat-bilibili-2026.jpeg" alt="HOPA chat: the most popular Bilibili videos with play counts" height="420" />

<br/><sub><b>Bilibili.</b> Read the feed, answer with play counts.</sub>

</td>
<td width="25%" align="center" valign="top">

<img src="docs/media/chat-weibo-2026.jpeg" alt="HOPA chat: a Weibo post confirmation before publishing" height="420" />

<br/><sub><b>Weibo.</b> Draft the post, ask before publishing.</sub>

</td>
<td width="25%" align="center" valign="top">

<img src="docs/media/activity-2026.jpeg" alt="HOPA Activity: recent actions, runs, usage and scheduled plans" height="420" />

<br/><sub><b>Activity.</b> A receipt for every action.</sub>

</td>
</tr>
</table>

## Why it is different

- **It has hands.** Not a chat that describes taps — a runtime that taps, types,
  launches and reads, then checks the screen actually changed.
- **Money always asks.** A payment is a decision with the item, the total and the
  seller in plain words — never a remembered "yes", never after the fact.
- **It gets out of the way.** While HOPA is working, including anchor-driven
  prompts, the floating mascot disappears over the app it is driving so it
  cannot cover the app's own buttons; it stays on your Home screen so you can
  still ask, and it comes back when the run ends.

<table>
<tr>
<td width="26%" align="center" valign="middle">

<img src="docs/media/mascot-plush-2026.png" alt="HOPA, the round plush mascot with a cream belly" width="160" />

</td>
<td valign="middle">

**The plush behind the loop.** HOPA stands for *HarmonyOS Personal Assistant*.
It blinks while it waits, taps while it works, and hops only when something is
actually done. In Chinese, the idea is **动口不动手** — speak, don’t tap.

</td>
</tr>
</table>

## What you can ask

| On the phone | On the web |
|---|---|
| “Send Alice ‘running 10 minutes late’ on WeChat.”<br/>“Check my messages on Feishu.”<br/>“Find a charger on Xianyu.” | “What are the top stories on Zhihu?”<br/>“What’s trending on Xiaohongshu?”<br/>“Summarize the top videos on Bilibili.” |

Site examples run in the browser HOPA opens for you. App examples need that app
installed; HOPA names a missing app instead of guessing. It also remembers facts
and skills you choose to keep.

## Money is different

> “Order the cheapest one in my cart.”

HOPA shows the item, the total and the seller. You choose **Deny** or **Allow**.
Nothing is paid without you, and a payment is never remembered as a yes. The
approval is written in your language — “Confirm payment?” — never in raw action
names.

## And when your work moves to a laptop

HOPA started on the phone. It also runs on a HarmonyOS 2-in-1, and the two are
one conversation: ask in your hand, open the laptop, and the same thread is
there — with the same answer, the same steps and the same picture of what it did.

On the desk the answer gets a **run pane** beside it: `THIS RUN` with numbered
steps and durations, `WHAT HOPA SAW` — the frame it read at each step — earlier
runs in the same chat, and the cost when it was measured. A run can also choose
its machine — this phone or this laptop — so “open Settings” can act on either,
and the result still lands in the same conversation.

<table>
<tr>
<td width="55%" align="center" valign="top">

<b>The two devices, one conversation</b>

<a href="docs/media/duo-laptop-phone.mp4"><img src="docs/media/duo-laptop-phone.png" alt="HOPA on the laptop: ask it to open Douyin on the phone and tell you what it sees; the phone opens Douyin, the laptop answers. Click for the 20-second clip." width="100%" /></a>

<sub><b>? 20 seconds:</b> asked on the laptop, run on the phone, answered in the
same chat - and the phone goes back to where it was. <i>Click the picture to play
it.</i></sub>

</td>
<td valign="middle">

**What it keeps honest**

- Every number is measured; a failed step is named.
- The bridge line says whether the machine is reachable.
- If the run shown is older than the answer, the title says `LAST RUN` and names
  the question it belonged to.

</td>
</tr>
</table>

## Five modes, one behaviour

| Mode | Reading | Where it runs |
|---|---|---|
| **Everyday** | 13.5 pt | rail/metrics where there is room |
| **Easy** | 15 pt | fewer controls; no rail |
| **Power** | 13 pt | metrics, schedules |
| **Social** | 13 pt | no rail, no metrics |
| **Kid** | 16 pt | no history, parent PIN to leave |

The presentation adapts to the screen; the rules do not. Kid blocks payments and
public posts on the phone, and gates the desk behind a parent PIN.

## How it fits together

```mermaid
flowchart TB
  subgraph Phone["Phone · HarmonyOS"]
    direction LR
    P1[Chat]
    P2[Activity]
    P3[Capabilities]
  end
  subgraph Desk["Laptop · HarmonyOS"]
    direction LR
    D1[Sidebar]
    D2[Chat + run pane]
    D3[Activity · Plans]
  end
  subgraph PC["A PC"]
    B["hopa-bridge bridge
    /chats · /images · /screenshot"]
  end
  Phone -->|hdc reverse tunnel · or cloud relay| B
  Desk -->|same tunnel| B
  B -->|hdc| T["phone / this laptop
  taps · types · reads · launches"]
```

The bridge is the only part that touches a device, and the only part that keeps
state. It lives on a PC — usually the laptop, but it is a separate process, not a
feature of one app.

- **One store.** `GET/POST /chats` merges by content (`role:at:text`), with
  tombstones for deletes, so either app can start or finish a thread.
- **One image store.** Frames are content-addressed on the PC (`/images`), so a
  screenshot taken on the phone is shown on the desk. A path inside one device's
  sandbox would mean nothing on the other.
- **One bridge.** A pooled listener serves every device, routes by
  `X-Hopa-Role` or `/d/<serial>/…`, and authorises each caller once.
- **No cloud account.** For a phone away from the cable, `hopa-bridge relay` on a
  public host plus `hopa-bridge cloud-link` on the PC keeps the same store and
  tokens where they belong.

## Get started

**1. Build the app.**

```powershell
.\tools\scripts\build.ps1
.\tools\scripts\deploy.ps1
```

`deploy.ps1` installs the right HAP per device, restores the reverse tunnel and
starts the bridge. There are two HAPs, one per device, from one codebase.
Installing on a retail phone is its own guide:
[Install on a phone](docs/guides/harmony/install-phone.md).

**2. Connect a model.** Open **Capabilities → Settings**, pick a provider
(OpenAI-compatible, Anthropic, Gemini or DeepSeek), enter endpoint, model and
key. A loaded key stays loaded; leave the field blank to keep it.

**3. Give it hands.** Enable the accessibility service where Huawei allows it.
On the current test phones the ACL is pending, so app control goes through the
PC bridge: start it with `tools\scripts\bridges.ps1`, then connect in
**Settings → Bridge** — or tap **Use the HOPA cloud relay** to fill the relay
address in one tap.

**4. Ask.**

> “What’s trending on Bilibili today?” · “Open Settings and show me Wi-Fi.” ·
> “Draft a one-line message to my team.”

## Good to know

- HOPA sees the screen you see, while the app is open.
- Unknown apps are named, not guessed.
- Login, CAPTCHA and verification codes stay with you. Passwords and OTPs are
  never typed.
- Some apps block automation; HOPA stops and hands over.
- On Android, **Act → How HOPA acts → Steps** offers Auto, Model and Graph;
  Auto also has **Planner first** (default on), so the planner runs before
  deterministic recipe, graph and command shortcuts, or turn it off for
  deterministic-first.
- On Android, **Contacts** is covered by an anchor too: creating a contact with a
  name and phone number, or filling a new-contact draft (names, phone, Home/Work
  label) without saving, runs through the app's screens without the model.
- On Android, **Files** is covered by an anchor too: deleting a named file from a
  folder in the storage area (including folders under the internal storage root)
  walks the Files list to the confirmation dialog, which still asks the person
  before deleting; moving a named file between two storage folders uses the
  selection overflow menu's Move to… picker and proves the file in the destination
  folder.
- On Android, **Camera** is covered by an anchor too: taking one photo or recording
  one video runs through the Pixel camera's photo/video modes without the model.
- On Android, **Markor** receipt transcription opens `receipt.png` in Simple Gallery Pro,
  reads the OCR transaction lines (ISO dates survive privacy redaction), prepends the fixed
  `Date, Item, Amount` CSV header, then creates and saves the named note in Markor. Video
  frame transcription opens the named download in VLC, isolates the yellow caption ink
  from the noisy video frames with a multi-frame OCR majority, appends each distinct frame
  once, then creates and saves the comma-separated transcription note in Markor.
- On Android, **Markor** merge-notes coverage reads each named source note's editor text
  into mission variables (`capture`), then creates the extensionless destination note and
  types the three captured contents separated by blank lines before Save.
- On Android, **Markor** is covered by an anchor too: creating a named folder or a
  `.md`/`.txt` note opens the new-item dialog, replaces the name (and extension), types
  the note text in the editor and taps Save; deleting a named note scrolls the list
  (never matching a decoy prefix) and asks for approval before Delete; deleting all
  notes repeats the selection/Delete/Confirm loop, asking for approval on each note
  until no file rows remain; deleting the newest note selects the first file row and
  asks approval once; updating a note replaces its editor content, saves, then renames
  it through the selection toolbar; adding a header prepends it plus a blank line to
  the visible existing content before the same save/rename flow; editing a note
  prepends/appends text around the visible content or replaces it and saves; creating
  a note from the clipboard pastes through the editor selection menu instead of typing;
  moving a note uses the selection overflow Move dialog, rejects decoy prefixes and
  proves the note in the destination folder.
- On Android, **Settings** is covered by an anchor too: turning Wi-Fi or Bluetooth on/off
  follows the Settings switches and reads their checked state, so an already-correct
  state finishes without flipping the switch (Verify tasks included); turning Wi-Fi off
  then enabling Bluetooth chains both paths with Back navigation; setting screen
  brightness to max/min searches Brightness level and drags the SystemUI slider to its
  edge.
- On Android, **Simple Calendar Pro** also answers event questions: event location
  searches the title, opens the single result and captures the location; date/time
  queries tap the month-grid date cell, read all day-view titles (filtering by the
  requested time row for timed, first-after-time and time-range queries), and return
  comma-separated titles only; a next-meeting-with-person question searches the person,
  captures the event start date/time and formats `<month> <day> <year> <HH>:<mm>`; the
  next-upcoming event uses today's day view filtered to the first row at/after 15:30,
  and next-week queries walk the Monday–Sunday day views with the next-day arrow while
  appending every day's event titles.
- On Android, **Simple Calendar Pro** is covered by an anchor too: creating a dated event
  (absolute date, tomorrow, two weeks from today, or this weekday) uses the
  `system.addEvent` channel to prefill title/description/time/duration, then taps Save
  and confirms the Disclaimer dialog; recurring events also pick Daily/Weekly in the
  repetition dialog before saving; deleting one event searches its exact title, selects
  the result and asks approval before confirming Yes; deleting all events on a relative
  weekday or an absolute October date taps the fixed week-grid cell by day index, then
  loops event editor -> Delete -> approval Yes until the day page is empty.
- On Android, **Chrome** is covered by an anchor too: copying a requested text to the
  clipboard focuses the address bar, types the text, long-presses it and taps Copy.
- The **BrowserMultiply** HTML memory task is handled by a browser anchor: it clears
  Chrome first-run (both welcome variants), launches Files Downloads, opens `task.html`,
  clicks the HTML button five times while capturing the displayed numbers, computes their
  product with `product_of`, types it into the form, and submits. The **BrowserMaze**
  task uses on-device pixel hints for the 4x4 maze grid: the anchor reads the X/goal/walls,
  exposes the next shortest-path direction as a synthetic node, and taps the matching
  Up/Down/Left/Right button until `Success!`. The **BrowserDraw** task reads the three
  target swatches and palette colours from screen hints, chooses the nearest palette
  button, primes the WebView canvas by tapping Submit once, draws one pixel-aligned
  stroke per target colour, and submits again to reach `Success!`.
- On Android, **Clock** also covers creating a timer without starting it by tapping the
  six-digit HHMMSS keypad and proving the final display.
- On Android, **Turn on Wifi, then open an app** is handled by the planner as a Settings
  Wi-Fi step followed by the target app's open-app mission; the Settings open-app mission
  also accepts its already-open Wi-Fi page.
- On Android, the **Camera, Clock, Contacts, Settings and Phone dialer** anchors also open
  their app from an "Open the <app> app." request and finish on the home screen without
  blindly allowing system permission prompts.
- On Android, **OsmAnd** is covered by an anchor too: adding a favorite location marker
  searches the map for the location or coordinates, opens the result, taps Add, names the
  favorite and taps Save; adding a location marker uses the same search and taps Marker.
  Track goals derive the requested waypoint coordinates, create a `.gpx` file in Markor
  (via its new-file dialog and XML editor), then relaunch OsmAnd's map menu → Plan a route
  → Import track and pick the file from Documents in DocumentsUI.
- On Android, **Pro Expense** is covered by an anchor too: adding one or three expenses
  fills each Expense Entry form (swiping the category row per derived category group),
  picks the category and note and saves;
  deleting named expenses (one via its recent row; three in order via Home drawer ->
  Expense Logs, scrolling with read-only swipes until each target row is visible) opens
  the Expense Detail sheet, taps delete and asks approval on the Delete Items CONFIRM.
  Exact-duplicate cleanup opens Expense Logs, finds a row with an identical row
  signature, opens its detail sheet, and deletes the extra copy with approval. Markor
  reimbursable-expense goals launch Markor, parse `my_expenses.txt` CSV rows whose note
  ends with `Reimbursable.`, map each category to its swipe group, strip the suffix from
  the note, and save the two expenses in Pro Expense. Gallery expense questions open
  `expenses.jpg`, read the OCR Expense blocks (tolerating OCR spacing in field labels),
  map category names to swipe groups, and save all three expenses.

- On Android, **Tasks** is covered by anchors for due-date and priority questions: due-date
  questions open the My Tasks list and match each row's due-date widget against the
  prompt's date label (Today/Tmrw/weekday/Oct DD); high-priority questions sort the list by
  priority and answer the first (highest-priority) task title, high-priority due-date
  questions capture the first sorted row matching the requested due label, next-week
  count questions group by due date and count distinct titles under next-week headers, and
  completed-for-date questions group by due date, expand the Completed section, and read
  the first three completed titles (the target rows completed after all random tasks).
- On Android, **OpenTracks** is covered by an anchor for activity questions: it advances
  the two onboarding pages, searches the requested activity category, submits the search,
  and converts the row matching the date label from `H:MM:SS` to minutes, counts rows whose
  date labels fall in the current Monday–Sunday week, takes the largest row distance
  converted to meters, sums the week-row durations in minutes, maps a date interval
  through `range_regex` to sum row distances across the selected days, or opens the two
  rows matching a date and reads each Activity type from the edit screen.
- On Android, **Joplin (Notes)** is covered by anchors for note questions: the to-do
  question opens Search, types the note title, and answers True when the result row has a
  to-do checkbox, else False; meeting-attendee count and recipe-ingredient quantity open
  the matching note and read the answer from its body; folder to-do count searches
  `type:todo notebook:<folder>` and counts the returned checkbox rows. Joplin's note-list screen is
  exempted from the broad password-wording block because titles like “Password Ideas”
  are not credential prompts.
- On Android, **VLC** is covered by anchors too: creating a playlist from named files
  opens Browse → Internal memory → VLCVideos (scrolling the folder list to reveal the
  folder), opens each file row's More Actions via `row_text`, adds it through Add to
  playlist (new playlist sheet on the first file, the existing playlist row for later
  files) and finishes with `then`; creating two playlists follows the same flow for both
  playlists, typing the first and second playlist names into the new-playlist field;
  onboarding only uses SKIP and Don’t allow.
- On Android, **Retro Music** is covered by an anchor too: adding 2–5 named songs, in
  order, to the playing queue opens the Songs tab, scrolls each target row into view with
  a `row_text` menu selector and taps Add to playing queue from the song popup; creating
  a named playlist with 2–5 songs uses Add to playlist, creates the New playlist on the
  first song and taps the existing playlist row by name afterwards; the last song ends
  the turn with `then`; export goes to the Playlists tab, the playlist card's More options
  menu → Save as file and SAVE in DocumentsUI's Downloads sheet. Duration playlists read
  the on-device media durations (when media-audio permission is granted), choose an
  eight-song subset totalling 45–50 minutes, sort the titles alphabetically, and add them
  through the same playlist flow while keeping rows above the bottom bar. Its first-run
  overview only dismisses with Let's go, never granting permissions from the anchor.
- On Android, **Broccoli** is covered by an anchor too: adding one or three recipes fills
  each New Recipe form directly (preserving multiline text-block/CSV record boundaries)
  and saves; deleting listed recipes (one or three in order)
  opens each card (searching each title when the list is noisy), uses More options ->
  Delete and asks approval on each Delete this recipe? confirmation. Exact-duplicate
  cleanup selects the second card with an identical title+description row signature and
  deletes it through the approval-gated confirmation; larger duplicate groups with many
  same-title/description variants scan down to the group of five or more matching cards,
  search that captured title, scroll to the last card (the inserted exact duplicate), and
  delete it through the same approval-gated confirmation; constraint queries finish cleanly
  when no recipe directions mention the requested ingredient. Markor recipe-import
  questions launch Markor, capture every text-block or CSV record from the editor, filter
  by the requested preparation time when present, and fill/save the three matching recipes
  in Broccoli. Image recipe-import questions open `recipes.jpg` in Simple Gallery Pro,
  read the OCR text in reading order, join wrapped field lines, and fill/save all three
  recipes.
- The composite **Markor create-note-and-SMS** task works through the planner splitting it
  into the Markor create-note anchor and the Simple SMS send mission (no new anchor code).

- On Android, **Simple SMS Messenger** is covered by an anchor too: sending a text to a
  number opens a new conversation, confirms the number, types the message, taps SMS send
  (the executor approval card gates the outward send) and proves the sent bubble;
  replying to a number or the most recent conversation opens that existing thread, types
  the reply, sends with the same approval card and proves the sent bubble; sending the
  clipboard content long-presses the message field, taps Paste, and sends with approval;
  resending copies the last sent bubble to the clipboard, pastes it back and sends with
  approval; forwarding a received address copies it, picks the target contact by name in
  the new-conversation list, and pastes and sends with approval.
- On Android, **Simple Gallery Pro** is covered by an anchor too: copying a named DCIM
  file to Download searches DCIM, long-presses, opens Copy to -> Other folder -> Internal
  -> Download, confirms with OK and proves the copied selection state.
- On Android, **Simple Draw Pro** is covered by an anchor too: creating a new drawing
  opens Save as, sets the filename and .png/.svg/.jpg format, walks the folder picker to
  Pictures and saves it.
- On Android, **Clock** is covered by an anchor too: running or pausing the stopwatch
  opens the Stopwatch tab and reads the Start/Pause/Lap landmarks.
- On Android, **Audio Recorder** is covered by an anchor too: recording and saving a
  clip walks the welcome/setup screens, records, stops, and saves with either the
  default name or a requested filename.
- On Android, when a known-app anchor gets stuck, times out or cannot decide, the
  optional on-device decision model (mmBert, downloaded once from Settings)
  takes over the rest of the turn; if it cannot decide either, HOPA stops
  honestly instead of escalating.
- Single-app tasks use one shared task catalog (`spec/app-tasks/app-tasks.v1.json`)
  read by a one-app tool: it tries the app's documented deep link, intent and
  existing internal API before falling back to the UI anchor. The model breaks
  the request into the task and only orchestrates multi-app scenarios. The
  supported anchor apps and mission shapes come from the generated capability
  manifest (`spec/anchors/capabilities.v1.json`); external models can look up
  one app's shapes with a skill request instead of relying on hard-coded
  prompt hints.
- The bridge is for a trusted network, and pairing one device means it may act
  on the others in the pool.
- The mascot shows thinking, waiting, success and failure — and celebrates only
  when an action actually completed.

### Where it is today

| Works | Partial | Next |
|---|---|---|
| Chat, memory, skills, plans, batch, runs, export | Speech (phone) | MCP tool calling |
| App control through the PC bridge | On-device app control (Huawei ACL) | Chinese copy on both apps |
| Shared store, image store, relay, run-on-any-device choice | Desk mode depth (`Easy`/`Kid` are type-and-chrome today) | Taskbar jump actions |
| Run pane on the desk with steps, evidence, cost | Compact run view on the phone | Window repaint after long idle |

The dated, per-capability detail is in
[docs/design/product/coverage.md](docs/design/product/coverage.md); the remaining work with
effort is in [docs/project/status.md](docs/project/status.md).

## For developers

<details>
<summary>Build it, test it, or look under the hood</summary>

<br/>

**Build and install**

```powershell
.\tools\scripts\build.ps1      # both HAPs
.\tools\scripts\deploy.ps1     # install per device, tunnels, bridge
.\tools\scripts\bridges.ps1    # the bridge alone (start/stop/status)
```

**Test**

```powershell
.\tools\scripts\run-tests.ps1
```

The bridge suite alone: `pytest services/bridge` — **121 tests** today,
including the pooled bridge, the shared store, the image store and the relay.
CI also runs ruff, the structure and link checks, the generated-catalogue check
and a secret/license scan.

**What is where**

- `apps/android/` — the active client: Compose shell, Android capabilities and
  storage.
- `apps/windows/` — the next client (planned).
- `apps/harmony/app/` — the shared ArkTS kit: runtime, chat formatting, bridge
  client, conversation contracts.
- `apps/harmony/core/` — the ArkTS core: loop, gate, executor, run records.
- `apps/harmony/phone/` — the phone app (module `entry`).
- `apps/harmony/laptop/` — the laptop app (module `laptop`); frozen.
- `core/contracts/` — shared wire types, port interfaces, model types and
  approval data classes; no logic, no Android imports.
- `core/` - the Kotlin client engine shared by the Android and Windows
  clients: `contracts` (wire types and ports), `codec` (JSON helpers),
  `catalog` (the generated app catalogue and the router), `observation` (the
  screen model), `records` (run history), `prompt`, `agent` (the turn and the
  loop), `providers` (model adapters) and `transport` (bridge and gateway).
- `services/bridge/` — the PC companion and bridge: device control, store,
  images, relay.
- `services/brain/` — the Kotlin reference brain for routing and knowledge.
- `services/evals/` — the reference loop and HOPA-Bench.
- `build-logic/` — the Gradle convention plugins that the Android, Windows and
  backend builds share, since all three include `core/`.
- `docs/` — setup, architecture, contracts and the status.

**Links**

- [Setup and toolchain](docs/guides/harmony/setup.md)
- [Build, sign and install](docs/guides/harmony/build-and-sign.md)
- [PC bridge, tunnels and the cloud relay](services/docs/guides/pc-bridge.md)
- [Architecture](docs/design/architecture/overview.md)
- [Safety model](docs/reference/safety.md)
- [Status and remaining work](docs/project/status.md)

The apps are ArkTS only. Python and Kotlin are development and PC-side tools;
they are not packaged into the HAP.

</details>

## One relay, two devices

HOPA runs both the phone shell and the laptop shell through **one** Render relay.
There is one `/tunnel` endpoint; the phone and laptop use separate tunnel
**sessions** (`default` and `laptop`). The PC runs one bridge pool on 8765 and
one `hdc-tunnel` per session (5556 for the phone, 5557 for the laptop); the pool
routes requests by `X-Hopa-Role` (`phone` or `2in1`).

```mermaid
flowchart LR
    subgraph Devices["Devices"]
        Phone["Phone HOPA<br/>role: phone"]
        Laptop["Laptop HOPA<br/>role: 2in1"]
        PhoneHdcd["phone hdcd<br/>127.0.0.1:5555"]
        LaptopHdcd["laptop hdcd<br/>127.0.0.1:5555"]
    end

    subgraph Cloud["One Render relay"]
        Relay["hopa-relay.onrender.com<br/>/tunnel + bridge API"]
        PhoneSession[("session: default")]
        LaptopSession[("session: laptop")]
    end

    subgraph PC["PC"]
        Link["cloud-link"]
        Pool["bridge pool :8765<br/>routes by X-Hopa-Role"]
        PhoneTunnel["hdc-tunnel :5556"]
        LaptopTunnel["hdc-tunnel :5557"]
    end

    Phone -- "HTTPS bridge calls" --> Relay
    Laptop -- "HTTPS bridge calls" --> Relay
    Relay -- "long-poll" --> Link
    Link --> Pool
    Pool -- "phone" --> PhoneTunnel
    Pool -- "2in1" --> LaptopTunnel
    Phone -- "WSS tunnel" --> PhoneSession
    PhoneTunnel -- "WSS host" --> PhoneSession
    Phone -- "TCP 127.0.0.1:5555" --> PhoneHdcd
    Laptop -- "WSS tunnel" --> LaptopSession
    LaptopTunnel -- "WSS host" --> LaptopSession
    Laptop -- "TCP 127.0.0.1:5555" --> LaptopHdcd
```

| Piece | Count | Note |
|---|---|---|
| Render relay | **1** | one service, one `/tunnel` endpoint |
| Tunnel sessions | **2** | `default` = phone, `laptop` = laptop |
| PC hdc tunnels | **2** | `127.0.0.1:5556` and `127.0.0.1:5557` |
| PC bridge pools | **1** | port 8765, routes by `X-Hopa-Role` |
| Conversation stores | **1** | the pool's `/chats` is shared |

The laptop's local 8767 bridge is a fallback, not a second relay. On a fresh
laptop, `hdc tmode port 5555` opens the device-side hdcd TCP port (it reboots
the laptop once); after that the laptop app's tunnel can reach
`127.0.0.1:5555` and the PC needs no USB.

`.\tools\scripts\run-agent.ps1` starts the pool, cloud link and both hdc
tunnels. `.\tools\scripts\run-laptop.ps1` launches the laptop in cloud mode
(`HOPA_LAPTOP_CLOUD=1`); `-Local` keeps the 8767 fallback.

## Contributing

Read [CONTRIBUTING.md](CONTRIBUTING.md). Run the tests before a pull request.
Do not weaken the payment gate: a change that makes payment skippable, or moves
it after execution, will not be accepted. Report security issues privately
through [SECURITY.md](SECURITY.md).

## License

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
