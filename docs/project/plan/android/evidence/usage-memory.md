# App usage memory: code and tests

Device test pending: the phone was disconnected after the capability screen run.

## What it does

- `TaskClass.of(goal)` maps a goal to a small task family (taxi, food, groceries,
  hotel, flight, calendar, message, music, navigation, notes, reminder, photo,
  files, shopping). Unknown goals get no class, so a one-off sentence never
  becomes a preference.
- After a turn that used an app (`ui.launch` with a package), the choice is
  stored: `task -> package`, with a count and the last-use time. Picking a
  different app for the same task replaces the choice. A `web.navigate` to the
  same site is **not** an app choice: the first probe opened `https://uber.com`
  in the browser, and recording `com.ubercab` from the URL would have been
  false.
- `UsageMemoryStore.promptText()` gives the model a factual block:
  `App choices the person made before: taxi -> com.ubercab (2x); … Prefer those
  apps when they fit the task.`
- The Apps screen shows **Remembered choices** with a per-row forget and
  **Clear all**. The store lives in its own preferences file
  (`hopa_usage`), so clearing it never touches keys or the model.

## Tests

- `TaskClassTest` (5): taxi, food vs groceries, calendar vs reminder, longest
  keyword wins, unknown goal.
- `UsageMemoryTest` (3): count and replace, tasks stay apart and clear, prompt
  block empty/factual.

Green build: `:app:assembleDebug :stores:test :catalog:test :capabilities:test`
plus ktlint for the touched modules.

## Not inferred

Only the app field of a run record is read. Clipboard, notifications, contacts
and message content are not used to build a preference.
