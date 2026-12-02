# Family board W2.5: Scene 1 with the Windows UI

Date: 2026-11-29. Task: family W2.5. Run on the owner's PC, at her request, by driving the real
HOPA window with Windows UI Automation (the same accessibility API a person's clicks go through);
nothing was faked in the window, the sidecar or the backend.

## Setup

`tools/scripts/board-scene-local.ps1 -NoPrompts`: the real backend with Postgres 16 in Docker
(`BoardSceneServe`), a group of two holders of `board.private` seeded through the test harness.
"Dad" is the real HOPA window (Debug build, `net10.0-windows10.0.19041.0`) with its own data
folder; "Mom" is a headless sidecar (`--board-check`) driven by the script. No real household,
phone or HOPA data was used.

## What happened

| Step | Result | Screenshot |
| --- | --- | --- |
| Mom's device creates the parents' key and offers it to the PC | The PC's key page shows Mom's code to compare, and does not hold the key yet | ![key to compare](family-W2.5-1-key-to-compare.png) |
| The code shown matches Mom's device; "The codes match" | The PC holds the parents' key (version 1) | ![key held](family-W2.5-2-key-held.png) |
| Mom assigns a critical pickup, 6 minutes ahead, to Dad | A Windows toast asks Dad to confirm, with I'm on it / Done / Later | ![toast](family-W2.5-3-toast.png) |
| | My day shows the pickup with the same answers | ![my day](family-W2.5-4-my-day.png) |
| Nobody answers | Mom's device gets the escalation `confirm:e1` | (script transcript) |
| Dad presses "I'm on it" on the PC | Mom's escalation is withdrawn by its key; the pickup is confirmed on both devices | ![confirmed](family-W2.5-5-my-day-confirmed.png) |
| | Dad's toast is withdrawn by its tag | ![toast gone](family-W2.5-6-toast-gone.png) |
| A normal chat turn, "say hello" | Answered (this PC has no model configured, so the stub model answered) | ![chat](family-W2.5-7-chat.png) |
| An action through `ActionExecutor`, "open Notepad" | "Open app", verified; no approval asked (not a payment, low risk) | ![action](family-W2.5-8-chat-action.png) |

Timeline (driver log): key compared 21:38:56, PC holds the key 21:38:58, pickup on My day 21:40:02,
Mom's escalation 21:43:01, Dad's answer 21:43:04, escalation withdrawn 21:43:11.

The action screenshot comes from the run just before (same build, same steps): in this run Notepad
opened in front of the chat and showed the owner's own files, so that screenshot was deleted.

## Found and fixed by these runs

- **Kept keys were not tied to their device.** Credential Manager kept the parents' key by epoch
  only. A key kept for an earlier admission (another group, an earlier test run) was loaded as the
  new group's epoch-1 key, so the PC claimed to hold the key without any comparison; in real use
  it would read nothing and seal private items nobody else could open. Keys are now kept and loaded
  with the device id they were issued to (`secret.put` / `secret.loaded` carry `deviceId`), the
  sidecar ignores keys of any other device, and entries in the old format are removed at start.
- The scene script opened an older build of the window (an old target framework folder), and
  needed `JAVA_HOME`; both fixed.
- A toast left by a window that was closed before it could withdraw it stays on screen (an urgent
  reminder waits to be dismissed). Expected with one data folder per run; recorded as a known gap
  for a PC whose data folder changes.

## Not covered

- A real model turn: this PC has no model configured, so the chat used the stub model.
- A toast button pressed after HOPA was closed (needs a COM activator; known gap).
