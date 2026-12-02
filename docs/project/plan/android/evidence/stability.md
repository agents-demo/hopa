# Stop button and ANR

## Symptom

Tapping the red stop button during a run sometimes showed "HOPA isn't
responding" or closed the app. The run's tool calls run off the main thread, so
the button itself was the only main-thread path in that moment.

## Cause

`ChatViewModel.stop()` called `container.stopTurn()` on the button thread.
`stopTurn()` cancels the run gate and then calls `localEngine.cancel()`, which
aborts a native decode. That abort can block or throw, and both outcomes land on
the main thread: a long block is an ANR, a throw is a crash.

## Fix

- `stop()` now runs `container.stopTurn()` on `Dispatchers.IO` inside
  `runCatching`, so the native abort never touches the main thread.
- `AppContainer.stopTurn()` wraps both cancels (`runGate.cancel()` and
  `localEngine.cancel()`) in `runCatching`, so one failing cancel cannot stop
  the other or escape to the caller.

Commits: `ef3e63db` (fix), merged with the grants work in PR #244.

## Device proof

- Phone `R5CX20Q5SYA`, debug APK.
- Goal: "Open Chrome and go to Google Flights, search Tel Aviv to Rome on
  December 15, then select the first flight. Do not book anything."
- A payment sheet appeared mid-run (Chrome offered a $113 fare); it was denied,
  the run continued to step 1 / 0:31.
- Tap on the stop button at (957, 1902): the chat showed **"Stopped."** within
  2 s, the composer returned to its idle state, and `pidof com.hopa.android`
  still returned 32081.
- 7 s later the same screen was stable, `mCurrentFocus` was the HOPA activity,
  and logcat had no `ANR in com.hopa`, `FATAL EXCEPTION`, `Force finishing` or
  `Input dispatching timed out` lines.

## Still open

The stop path is fixed, but the app can still block the main thread elsewhere:
`ShellClient` socket calls, the ~900 KB app-function catalogue and the
PackageManager walk over installed apps. A debug StrictMode
(`detectDiskReads`/`detectNetwork` with `penaltyLog`) plus moving every such call
to `Dispatchers.IO` is the next stability step; it is tracked separately from
the cross-app checklist.
