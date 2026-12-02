# App capabilities screen: device check

Device: Samsung SM-S926B (`R5CX20Q5SYA`), Android 17, 2026-11-30.
Build: `0.1.0` debug, `com.hopa.android`, installed **over wireless debugging**
(`adb -s 192.168.86.20:34375 install -r`), not over USB.

## The screen

`Capabilities > Apps` reads every launcher entry the phone reports:

- **377 apps**, each with version and a system mark;
- stats: Apps / Functions / Links;
- search and filters: All, Functions, Android, Links, System;
- alphabetical sections (`#`, A…Z).

Each app opens one card with the same row rhythm:

1. **App functions** — AppFunctions the app declares.
2. **Android actions** — the `ACTION_*` actions it answers, with share types.
3. **Links that open this app**.
4. **Permissions it asks for** — allowed / not allowed.
5. **Technical details** — collapsed by default.

## App functions

AppFunctions are the typed channel. With the helper running, **11 launcher apps**
report them; Samsung Clock shows **18** (`startStopwatch`, `findTimers`,
`createAlarm`, `createTimer`, …) at schema v1. Each row shows a human label and
the raw name underneath (`Start stopwatch` / `startStopwatch · v1`).

Three real helper bugs were fixed to get the catalogue:

- the platform prints multi-line JSON while the helper protocol reads one line;
  the payload is compacted before the reply;
- a child `cmd` inherited the helper's `CLASSPATH` (the HOPA APK), ran the wrong
  entry point and blocked; children get a clean classpath;
- `shellOut` waited for the child before reading ~900 KB from a pipe, which
  deadlocks; it now reads first and waits after;
- `execute-app-function` ids contain `#`; the helper's id pattern now accepts it.

A debug probe (`FunctionProbe`) showed the system API returns `search=0` without
the assistant role, so the helper is the working source.

## Android actions

The screen probes 15 intent actions (the plan's 16th, `ACTION_DELETE`, is a
system installer action, not the app's). Only the ones the app answers are shown:

| App | Actions |
|---|---|
| WhatsApp | `SEND`, `SENDTO`, `SEND_MULTIPLE` |
| Samsung Clock | `SET_ALARM`, `SET_TIMER` |
| Calendar | `INSERT` (Add to Calendar) |

**Share types** live inside the same card: they are `SEND` / `SEND_MULTIPLE`
probes with `text/plain`, `image/*`, `video/*`, `audio/*`, `application/pdf`.
A row is marked `returns a file` / `returns a photo` only for
`OPEN_DOCUMENT`, `CREATE_DOCUMENT`, `GET_CONTENT`, `IMAGE_CAPTURE` and `PICK`.

Technical details lists all 15 with `yes` / `—`.

## Permissions

Only permissions that can gate an action are read (notifications, exact alarms,
internet, contacts, camera, microphone, location, photos, files, all apps), with
the app's granted state. WhatsApp shows notifications, location, internet, files,
photos, camera, microphone and contacts as allowed; Samsung Clock shows photos as
not allowed.

## Technical details

Collapsed by default; holds the facts that are not an action channel:

- screens (activities), how many are open to other apps, and their class names;
- services, receivers, providers;
- extras: home-screen widget, Quick Settings tile, media app;
- version code, target SDK, min SDK, installer, updated, UID, enabled.

A runtime probe (`FilterProbe`) asked `ActivityInfo` for `intentFilters` on this
build: the field is **absent at runtime**, not merely hidden in the SDK. A full
manifest-filter dump is not readable by a normal app; hosts and MIME types are
probed, not claimed as a complete list.

## Not per-app

- **MCP** is a service endpoint, not an installed app; HOPA has no MCP client
  yet. It belongs to a separate Services section when built.
- **OAuth** is a service-level grant (for example Google Calendar), tracked in
  8.11.
