# Family board W1.7: Scene 1 between two Windows sidecars

Date: 2026-11-29. Task: family W1.7 (the Windows plan of the family board).
Test: `services/backend/src/test/kotlin/com/hopa/backend/board/BoardSceneTest.kt`.

## What ran

- The real backend (`module(ServerConfig(...))` on Netty, a random local port) with
  Postgres 16 in Testcontainers, `PgBoardStore`, `PgDevices` and `PgMemberStore`.
- A group of two seeded through the test harness (`BoardHouseholds.seed`): member A holds
  `board.private`, member B holds nothing; each has one device and a verified account
  (`BoardHouseholds.linkAccount`, so the board plans reminders for them).
- Two real sidecar processes, one per device, started with `--board-check` from
  `apps/windows/sidecar/build/install/hopa-windows-sidecar/lib`. Each runs the same gateway
  link (`BackendClient`), `BoardRuntime`, `BoardHost`, `BoardKeys` and `AlertClock` as the
  window path; the test sets their clocks and sends commands on stdin.

## What it proves

1. A's PC (a holder) bootstraps the private-scope key on first sync (`secret.put` epoch 1;
   the key itself is never printed). B's PC is `not_holder` and replays `shared` only.
2. A proposes a critical pickup at 14:30 and assigns it to B; both ops reach the server sealed
   (D13) and come back in the log (`shared` seq 2).
3. B's PC sees the assignment (owner B, not confirmed).
4. B is asked at 13:30, 13:40 and 13:50 (`confirm:a1`–`a3`); each new attempt replaces the
   previous toast by its key. A's PC shows nothing.
5. Nobody answers: at 14:00 A's PC (the assigner, the holder) shows the escalation `confirm:e1`.
6. B answers "confirm" on the toast: a board op (seq 3). B withdraws `a3`; after its next
   catch-up A withdraws `e1` by its key, and A's board shows the pickup confirmed.
7. No board content in any output or log line: the test plants a unique title and fails if
   it appears in either sidecar's stdout or stderr (inputs are recorded with it redacted).

## How to run it

```powershell
# from the repository root, Docker running
cd apps/android
.\gradlew.bat -p ../windows/sidecar installDist --no-daemon
cd ../..
$env:HOPA_SIDECAR_LIB = "$PWD\apps\windows\sidecar\build\install\hopa-windows-sidecar\lib"
$env:HOPA_EVIDENCE_OUT = "$env:TEMP\scene1.ndjson"   # optional: the transcript
apps\android\gradlew.bat -p services/backend :test --rerun --tests "com.hopa.backend.board.BoardSceneTest" --no-daemon
```

Without `HOPA_SIDECAR_LIB` the test is skipped (CI does not build the sidecar distribution in
the backend job). `--rerun` matters: the sidecar jar is not an input of the backend's test task.

## Result

Passed locally (Windows 11, JDK 17, Postgres 16.16 in Docker). Transcript (`>` a command to a
sidecar, `<` what it printed; ids are random per run):

```
A < {"type":"board-check.ready"}
A < {"type":"secret.put","scope":"private","epoch":1}
A < {"type":"board.changed","seqs":{"shared":0,"private":0},"updateRequired":false}
A < {"type":"board.changed","seqs":{"shared":0,"private":0},"updateRequired":false}
B < {"type":"board-check.ready"}
A > {"type":"clock","at":"2026-12-01T12:00:00.000Z"}
A < {"type":"ticked","at":"2026-12-01T12:00:00.000Z","shown":[],"withdrawn":[]}
B > {"type":"clock","at":"2026-12-01T12:00:00.000Z"}
B < {"type":"board.changed","seqs":{"shared":0},"updateRequired":false}
B < {"type":"ticked","at":"2026-12-01T12:00:00.000Z","shown":[],"withdrawn":[]}
A > {"type":"sync"}
B < {"type":"board.changed","seqs":{"shared":0},"updateRequired":false}
A < {"type":"board.changed","seqs":{"shared":0,"private":0},"updateRequired":false}
A < {"type":"synced","ok":true,"seqs":{"shared":0,"private":0},"keys":"held"}
B > {"type":"sync"}
B < {"type":"board.changed","seqs":{"shared":0},"updateRequired":false}
B < {"type":"synced","ok":true,"seqs":{"shared":0},"keys":"not_holder"}
A > {"type":"propose","scope":"shared","op":{"v":1,"kind":"create","item":{"id":"pickup-1","type":"event","title":"<title>","start":"2026-12-01T14:30:00.000Z","end":"2026-12-01T15:00:00.000Z","importance":"critical"}}}
A < {"type":"proposed","opId":"571cc79c-9816-4b96-aad1-fda699c1f1d5"}
A > {"type":"propose","scope":"shared","op":{"v":1,"kind":"assign","itemId":"pickup-1","version":1,"ownerId":"9b3670a8-ea43-4bc9-94e0-4679f795e11a"}}
A < {"type":"board.changed","seqs":{"shared":1,"private":0},"updateRequired":false}
A < {"type":"proposed","opId":"48fcce27-ec4c-488c-b0d5-e9d4054ae38d"}
A > {"type":"sync"}
B < {"type":"board.changed","seqs":{"shared":1},"updateRequired":false}
B < {"type":"board.changed","seqs":{"shared":2},"updateRequired":false}
A < {"type":"board.changed","seqs":{"shared":2,"private":0},"updateRequired":false}
A < {"type":"board.changed","seqs":{"shared":2,"private":0},"updateRequired":false}
A < {"type":"synced","ok":true,"seqs":{"shared":2,"private":0},"keys":"held"}
B > {"type":"sync"}
B < {"type":"board.changed","seqs":{"shared":2},"updateRequired":false}
B < {"type":"synced","ok":true,"seqs":{"shared":2},"keys":"not_holder"}
B > {"type":"items"}
B < {"type":"items","items":[{"id":"pickup-1","scope":"shared","version":2,"status":"open","ownerId":"9b3670a8-ea43-4bc9-94e0-4679f795e11a","confirmed":false}]}
B > {"type":"clock","at":"2026-12-01T13:30:00.000Z"}
B < {"type":"alert.show","key":"pickup-1:2026-12-01.confirm:a1","itemId":"pickup-1","urgent":true,"actions":["confirm","done","snooze"]}
B < {"type":"ticked","at":"2026-12-01T13:30:00.000Z","shown":["pickup-1:2026-12-01.confirm:a1"],"withdrawn":[]}
A > {"type":"clock","at":"2026-12-01T13:30:00.000Z"}
A < {"type":"ticked","at":"2026-12-01T13:30:00.000Z","shown":[],"withdrawn":[]}
B > {"type":"clock","at":"2026-12-01T13:40:00.000Z"}
B < {"type":"alert.cancel","key":"pickup-1:2026-12-01.confirm:a1"}
B < {"type":"alert.show","key":"pickup-1:2026-12-01.confirm:a2","itemId":"pickup-1","urgent":true,"actions":["confirm","done","snooze"]}
B < {"type":"ticked","at":"2026-12-01T13:40:00.000Z","shown":["pickup-1:2026-12-01.confirm:a2"],"withdrawn":["pickup-1:2026-12-01.confirm:a1"]}
B > {"type":"clock","at":"2026-12-01T13:50:00.000Z"}
B < {"type":"alert.cancel","key":"pickup-1:2026-12-01.confirm:a2"}
B < {"type":"alert.show","key":"pickup-1:2026-12-01.confirm:a3","itemId":"pickup-1","urgent":true,"actions":["confirm","done","snooze"]}
B < {"type":"ticked","at":"2026-12-01T13:50:00.000Z","shown":["pickup-1:2026-12-01.confirm:a3"],"withdrawn":["pickup-1:2026-12-01.confirm:a2"]}
A > {"type":"clock","at":"2026-12-01T14:00:00.000Z"}
A < {"type":"alert.show","key":"pickup-1:2026-12-01.confirm:e1","itemId":"pickup-1","urgent":true,"actions":[]}
A < {"type":"ticked","at":"2026-12-01T14:00:00.000Z","shown":["pickup-1:2026-12-01.confirm:e1"],"withdrawn":[]}
B > {"type":"clock","at":"2026-12-01T14:00:00.000Z"}
B < {"type":"ticked","at":"2026-12-01T14:00:00.000Z","shown":[],"withdrawn":[]}
B > {"type":"answer","key":"pickup-1:2026-12-01.confirm:a3","action":"confirm"}
B < {"type":"answered","key":"pickup-1:2026-12-01.confirm:a3","action":"confirm"}
B > {"type":"sync"}
B < {"type":"board.changed","seqs":{"shared":3},"updateRequired":false}
B < {"type":"board.changed","seqs":{"shared":3},"updateRequired":false}
B < {"type":"synced","ok":true,"seqs":{"shared":3},"keys":"not_holder"}
B > {"type":"clock","at":"2026-12-01T14:01:00.000Z"}
B < {"type":"alert.cancel","key":"pickup-1:2026-12-01.confirm:a3"}
B < {"type":"ticked","at":"2026-12-01T14:01:00.000Z","shown":[],"withdrawn":["pickup-1:2026-12-01.confirm:a3"]}
A > {"type":"sync"}
A < {"type":"board.changed","seqs":{"shared":3,"private":0},"updateRequired":false}
A < {"type":"board.changed","seqs":{"shared":3,"private":0},"updateRequired":false}
A < {"type":"synced","ok":true,"seqs":{"shared":3,"private":0},"keys":"held"}
A > {"type":"clock","at":"2026-12-01T14:01:00.000Z"}
A < {"type":"alert.cancel","key":"pickup-1:2026-12-01.confirm:e1"}
A < {"type":"ticked","at":"2026-12-01T14:01:00.000Z","shown":[],"withdrawn":["pickup-1:2026-12-01.confirm:e1"]}
A > {"type":"items"}
A < {"type":"items","items":[{"id":"pickup-1","scope":"shared","version":3,"status":"open","ownerId":"9b3670a8-ea43-4bc9-94e0-4679f795e11a","confirmed":true}]}
```
