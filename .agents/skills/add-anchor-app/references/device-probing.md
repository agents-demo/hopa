# Device probing

All commands are examples. Use an explicit device with `-s <serial>` whenever
more than one can be attached, and adapt host-side text filtering to the shell
you are using.

## Preflight

Check attached devices and choose exactly one ready target:

```sh
adb devices -l
adb -s <serial> get-state
```

Resolve the app's installed package and version. A missing path means the app
is not installed; stop and notify the user.

```sh
adb -s <serial> shell pm path <package>
adb -s <serial> shell dumpsys package <package>
```

Do not run `install`, `uninstall`, `pm clear`, or settings/permission-grant
commands. Do not create accounts or log in on the user's behalf.

## Inspect exported entry points

Start with the installed package's own metadata:

```sh
adb -s <serial> shell dumpsys package <package>
```

Look for:

- activity intent filters, custom URI schemes, and verified App Link hosts;
- exported activities/services/providers and their permissions;
- launcher activity and package version.

For a deep link, resolve and open it only when it is a safe, read-only
navigation:

```sh
adb -s <serial> shell cmd package resolve-activity --brief \
  -a android.intent.action.VIEW -d "<uri>"
adb -s <serial> shell am start -W -a android.intent.action.VIEW -d "<uri>"
```

For an explicit activity or declared intent, use `am start -W` with the
activity/intent details observed in the installed manifest. A successful
launch is not enough: inspect the resulting screen and record the landing
state.

Useful observation commands:

```sh
adb -s <serial> shell dumpsys activity activities
adb -s <serial> shell dumpsys window
adb -s <serial> shell uiautomator dump /sdcard/hopa-ui.xml
adb -s <serial> exec-out cat /sdcard/hopa-ui.xml
adb -s <serial> shell screencap -p /sdcard/hopa-ui.png
adb -s <serial> pull /sdcard/hopa-ui.png <local-path>
```

Do **not** run `uiautomator dump` while a HOPA approval card is pending or an
approval-gated action is in flight. On the test device, `uiautomator dump`
temporarily unbinds and rebinds the accessibility service; if the person
presses Allow during that window, the approved action can fail with
`E_DEVICE: accessibility is enabled but not connected yet`. While waiting for
approval, use `screencap`, `dumpsys activity activities`, and `logcat` instead,
and avoid running observation commands in parallel with the person's tap.

Remove the temporary device files when finished. Use the pull method for PNGs
on Windows shells that may corrupt binary redirection.

## HOPA API/function channels

Only add `api.call` or `app.function` when the capability is already exposed
by HOPA and documented in the repository. Search the existing catalog and
host capability registration; do not invent provider names, operations,
function IDs, or parameters. An exported Android content provider is evidence
of an Android component, not proof of a supported HOPA channel.

## Safe exploration and capture

- Navigate only through safe screens. Do not trigger real sends, payments,
  bookings, deletions, calls, purchases, or irreversible account changes.
- If a prompt requires an outward action, stop at the pre-send/draft screen and
  design validation around the existing approval gate and proof state.
- Use test/demo content or an empty state. Never copy personal data into
  tracked files.
- Capture enough states to identify stable landmarks: resource IDs, visible
  text, content descriptions, and distinguishing absence conditions. Avoid
  selectors that depend only on coordinates, account-specific content, or
  transient text.
- Note dialogs, permission prompts, ads, onboarding, updates, and loading
  states that can break identification. The home state must be reachable and
  stable before writing graph rules.

## Where artifacts go

Raw XML dumps, screenshots, and working notes go under the gitignored
`anchor/apps/<app>/` workspace only, and only when that workspace already
exists. They must never be added under `spec/`. Before making a file tracked,
remove device serials, account names, phone numbers, email addresses, and other
personal data.
