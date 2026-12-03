# Family board W2.2: Windows toasts shown and removed by tag

Date: 2026-11-29. Task: family W2.2 (the Windows plan of the family board), decision WD4.

## What ran

`Hopa.Windows.DevTools.exe --toast-check <dir>` on Windows 11 Pro (10.0.22631), from the Debug
build folder (no installer, so the app registered its app id for the current user itself). The
check shows one board toast through the product's `BoardToasts` and `WinRtToastSurface`, reads
Windows' own notification history for the app id, cancels the toast by its alert key, and reads
the history again. The toast carries test text only.

```
toast surface: Windows toasts (app id HOPA.Windows)
shown by tag toast-check:2026-11-29.confirm:a1: ok
removed by the same tag: ok
```

The toast as shown, with the two answers a confirm reminder offers (`confirm`, `snooze`):

![The board toast](family-W2.2-toast.png)

After the cancel, the toast is gone from the notification center (the history check above). The
screenshot of the empty corner is not kept: it shows only the rest of the desktop.

## Also checked

- Unit tests `BoardToastsTests` (6): the tag is the alert key (a long key becomes a stable
  `h-` hash within Windows' 64-character limit), show and remove use the same tag and the group
  `hopa.board`, the XML escapes the content and offers only known answers, a button answers
  through the sidecar and a refusal logs only its code, the balloon fallback cannot remove and
  says so once, and the notification history records "Reminder" without the text.
- The installer: `apps/windows/installer/Hopa.wxs` sets `System.AppUserModel.ID = HOPA.Windows`
  on the Start-menu shortcut; `wix build` (WiX 5.0.2, as CI) builds the MSI from it.
- The first run on a machine can fail to read the toast setting while Windows picks up the new
  registration; one 500 ms retry covers it, else the window falls back to the balloon and logs it.

## How to run it

```powershell
dotnet build apps/windows/Hopa.Windows.DevTools -c Debug
apps\windows\Hopa.Windows.DevTools\bin\Debug\net10.0-windows10.0.19041.0\Hopa.Windows.DevTools.exe --toast-check $env:TEMP\toast-check
Get-Content $env:TEMP\toast-check\toast-check.txt
```
