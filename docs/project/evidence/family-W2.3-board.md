# Family board W2.3 and W2.4: the board pages and the key page on Windows

Date: 2026-11-29. Tasks: family W2.3 (pages) and W2.4 (key verification), from the Windows plan
of the family board.

## What the window shows

The family board hub (`Ui/Board/BoardWindow`) opens from "Family board" in the sidebar. It is laid
out like the settings hub: one list of pages, one page at a time. Each page reads the sidecar's
`board.state` view model and writes through `board.propose`; the window decides nothing (WD1). The
key page reads `board.keys` and sends `board.verify`.

Family words (Family, Parent, Child, parents' key) appear only on these screens (D19): a member who
holds `board.private` is labelled Parent, everyone else Child.

Screenshots from `Hopa.Windows.DevTools.exe --shot-board <dir>` (the real window over made-up data,
no sidecar):

| Page | Screenshot |
| --- | --- |
| My day: today's events with their local time, this member's open items, the answers the board offers, a pending-changes notice | ![My day](family-W2.3-board-myDay.png) |
| Family: the members as Parent or Child, then every item with its owner | ![Family](family-W2.3-board-group.png) |
| Calendar: each occurrence for seven days, recurrences expanded by the sidecar | ![Calendar](family-W2.3-board-calendar.png) |
| Shopping: the lists per store, bought items marked | ![Shopping](family-W2.3-board-shopping.png) |
| Rules | ![Rules](family-W2.3-board-rules.png) |
| Preferences: must or prefer, and who it is about | ![Preferences](family-W2.3-board-preferences.png) |
| Activity: who did what, undone entries marked | ![Activity](family-W2.3-board-activity.png) |
| Parents' key: this PC's code, and the code another device offered, to compare | ![Key, to compare](family-W2.3-board-keys.png) |
| Parents' key after "The codes match" | ![Key held](family-W2.3-board-keys-held.png) |

## Tests

- `BoardViewModelTests` (9, Windows unit tests): each page's rows from the sidecar's shapes,
  adding a task or a shopping item (no ids: the sidecar mints them), an answer proposes the op,
  a refusal shows only the sentence for its code, the update-required, pending and not-ready
  notices, the key page's compare-and-hold flow, and the Parent/Child labels.
- `EngineBoardTests.TheBoardPagesWorkOverTheEngineProcess` (integration): the view model over a
  real child process speaking the board protocol.
- Sidecar `BoardPagesTest` (3): My day carries every item that happens today (found by the
  screenshots: before, someone else's event today showed without its title), the group page, and
  the calendar's seven-day window.

## Still to run by the owner

The pages against the real sidecar and a second device, and the key page with a real phone's
code, are W2.5 (Scene 1 with the Windows UI).
