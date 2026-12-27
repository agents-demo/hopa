# Validation and completion

Run checks from the repository root unless noted. Install/build prerequisites
are in `AGENTS.md`.

## Required data checks

```sh
python tools/checks/check-app-tasks.py
python tools/scripts/build-anchor-capabilities.py --check
python tools/checks/check-anchor-copies.py
python tools/checks/check-tree.py
```

Expected results:

- the task catalog has no schema or cross-reference problems;
- the capability manifest is current;
- the copy check passes, or reports that the local-only anchor workspace is
  absent and skips;
- no tree violations are introduced.

## Decision tests

From `apps/android` on POSIX:

```sh
./gradlew :decision:test
```

On Windows:

```powershell
.\gradlew.bat :decision:test
```

These tests load every anchor app and replay `cases.json` and `prompts.json`.
They also verify that the generated task catalog/capabilities are readable by
the engine.

## On-device verification

Verify the supplied prompts end to end on online device
through the supported path:

- for a channel: launch it, confirm the observed landing state, and confirm the
  intended task outcome or proof;
- for a UI anchor: confirm state identification and the next decision at each
  step, stopping before any action that requires approval or is irreversible;
- for a send: confirm the draft/pre-send checks and the declared proof state
  without bypassing `ActionExecutor` or the approval card.

If the local-only `anchor/` workspace has replay tooling, run only the commands
that exist there and record the result. Absence of that workspace means live
replay was not run; it does not block the required offline checks.

### Visible HOPA chat retest

When the requested verification is a retest on HOPA itself, use HOPA's visible
chat UI. Do not substitute the debug-only `DebugGoal` broadcast: it runs the
goal headless, writes `files/eval/result-<id>.json`, and does **not** update the
selected chat conversation, so the visible chat still shows the old prompt.

1. Prefill the original prompt in HOPA's chat composer (this does not send):
   ```sh
   adb shell am start -W -a android.intent.action.VIEW \
     -d "hopa://ask?text=<url-encoded-prompt>"
   ```
   `hopa://ask?text=...` puts the text in the composer; tap the chat Send
   control yourself only to start the test turn.
2. For a single-app anchor, HOPA may launch the target app. When the target
   reaches the draft/approval screen, bring HOPA's activity back to the front
   so its approval card is visible:
   ```sh
   adb shell am start -n com.hopa.android/com.hopa.app.MainActivity
   ```
   Wait for the person to press **Allow**; never press it for them, and never
   auto-approve.
3. While the approval card is pending, do not run `uiautomator dump` or
   parallel accessibility probes. `uiautomator dump` can briefly disconnect the
   accessibility service; if the person approves in that window the action
   fails with `E_DEVICE: accessibility is enabled but not connected yet`. Use
   `screencap`, `dumpsys activity activities`, and `logcat` until the approval
   is finished.
4. Confirm the **new** prompt bubble and HOPA's answer appear in the chat. For
   a send, also confirm a new outgoing bubble/timestamp on the target screen
   and that the approval card was actually shown and approved.
5. Do not repeat an identical send to the same conversation as a chat retest
   without checking that the anchor actually drafts and reaches the approval
   card. An already-present sent bubble with the same text can satisfy the
   declared proof state and finish with "Done" without a new send; use a unique
   message text or fresh conversation state when re-verifying a send.
6. If test-only HOPA settings were changed (for example `stepSource=graph` via
   `DebugGoal CONFIGURE`), restore the user's settings (`step_source=auto`,
   etc.) before the final chat retest and report the change.

## Completion criteria

Do not call the task complete while any of these is unresolved without being
reported:

- package not installed or no usable device (hard stop, no edits);
- a channel was added without an observed landing state;
- a required prompt has neither a verified channel nor a working UI anchor;
- generated capabilities are stale;
- task catalog or anchor copy checks fail;
- decision tests fail;
- raw captures, account data, or device serials leaked into tracked files.
