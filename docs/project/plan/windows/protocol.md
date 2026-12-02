# Windows sidecar protocol v1

The .NET host and the Kotlin engine talk in **newline-delimited JSON** over the
sidecar's **stdout** (sidecar -> host) and **stdin** (host -> sidecar). Stderr is
free-form logging and never carries protocol messages.

Version: `1` (the `ready` message carries it). Breaking changes bump the number
and update this file in the same commit. P0 froze this document; P1 implements
`step`, P4 implements the `task.*` view, and W8 adds the
memory/skill families as additive v1 messages. The engine owns the backend
connection, so pairing, status and the phone's approval ask are engine messages
too.

## Messages

### host -> sidecar

| type | fields | meaning |
|---|---|---|
| `hello` | - | optional; the sidecar answers `ready` anyway at start |
| `turn.start` | `id`, `goal`, `conversationId?`, `attachment?`, `planApproved?`, `checkpoints?`, `paused?` | run one turn for this goal in that conversation (a blank id creates one); `planApproved` skips the plan gate, `checkpoints` names what must be visible at the end, `paused` hands the foreground over before the first step |
| `turn.cancel` | - | stop the running turn at the next safe point |
| `turn.pause` | - | pause before the next step and hand the foreground to the person |
| `turn.resume` | - | resume after a takeover; the loop re-observes before deciding |
| `configure` | `bridgeUrl`, `useBridge`, `bridgeToken`, `bridgeRefresh`, `modelProvider`, `modelBaseUrl`, `modelName`, `modelKey`, `tone`, `profile`, `replay`, `planFirst`, `instantCommands`, `vision`, `cloudFallback`, `fallbackProvider`, `fallbackBaseUrl`, `fallbackModelName`, `fallbackModelKey` | settings in memory; secrets are never written to disk here; the fallback key is only sent when the person allowed the local→API fallback |
| `backend.pair` | `id`, `url`, `name` | start pairing through the engine: it mints the QR and replies `backend.pair`, then `backend.qr` and `backend.pair.result` arrive |
| `backend.pair.cancel` | `id` | cancel a live pairing attempt; the reply is `backend.pair.cancel` |
| `backend.status` | `id` | ask for the engine's gateway view; the reply is `backend.status` |
| `gateway.approval.ask` | `id`, `request`, `timeoutMs`, `relay?` | ask the engine to put one approval to the phone; `request` is the typed approval and `relay` the sidecar's card and challenge, copied beside it |
| `device.result` | `id`, `ok`, `error?`, `observation?`, `app?` | the host performed, or refused, a requested device action |
| `browser.result` | `id`, `ok`, `error?`, `text?` | the host performed, or refused, a `web.*` action in the WebView2 surface |
| `approval.result` | `id`, `allow`, `device?`, `phone?` | the answer to one `approval.request`; `device` is `pc` or `phone` and is checked against the live gateway link; `phone` is `{from, approval}` as the phone sent it, for the tap and signature check |
| `file.attach` | `id`, `path` | copy a file into the sidecar's attachment directory |
| `file.remove` | `id`, `path` | drop a pending attachment |
| `memory.list` | `id` | list the remembered facts |
| `memory.add` | `id`, `text` | remember one fact; replies with the new list |
| `memory.delete` | `id`, `text` | forget one fact; replies with the new list |
| `memory.clear` | `id` | forget all facts; replies with the new list |
| `skills.list` | `id` | list trigger → action pairs |
| `skills.add` | `id`, `trigger`, `action` | teach one pair; replies with the new list |
| `skills.delete` | `id`, `trigger` | forget one trigger; replies with the new list |
| `skills.clear` | `id` | forget all skills; replies with the new list |
| `history.list` | `id` | finished turns, flattened for the history screen |
| `usage.summary` | `id` | counters computed from the record chain |
| `recipes.list` | `id` | saved repetitions |
| `recipes.delete` | `id`, `goal` | forget one repetition; replies with the new list |
| `recipes.clear` | `id` | forget all repetitions; replies with the new list |
| `profiles.list` | `id` | the shared profile catalogue and the selected key |
| `profiles.select` | `id`, `profile` | choose a shell; replies with the catalogue and selection |
| `capabilities.summary` | `id` | live platform, profile, model, bridge, gateway and store counts |
| `conversations.list` | `id`, `includeArchived?` | list conversations |
| `conversation.create` | `id` | create an empty conversation |
| `conversation.open` | `id`, `conversationId` | read one conversation |
| `conversation.rename` | `id`, `conversationId`, `title` | rename |
| `conversation.pin` | `id`, `conversationId`, `pinned` | pin or unpin |
| `conversation.archive` | `id`, `conversationId`, `archived` | archive or restore |
| `conversation.delete` | `id`, `conversationId` | tombstone a conversation |
| `conversation.export` | `id`, `conversationId` | export one conversation as JSON |
| `conversation.search` | `id`, `query` | search titles and messages |
| `task.start` | `id` (request), `taskId?`, `goal`, `device?` | create a local task view (P4); the backend assigns the real task id, and the reply's id is generated when `taskId` is blank |
| `task.list` | `id` | list task views (P4) |
| `task.get` | `id`, `taskId` | read one task view (P4) |
| `task.handoff` | `id`, `taskId`, `target` | record the gateway target; the host sends `task.create` to the backend (P4) |
| `task.event` | `id`, `taskId`, `event`, `from`, `at?`, `platform?`, `error?` | apply a gateway task event; `event` is the gateway type (`task.ack` …), `from` is server-set and `platform` maps to the approver label |
| `task.send` | `id`, `toDeviceId`, `goal` | seal the goal with the household key and send one `task.create` to that device; the reply is `task.send` carrying the server's task id or a stable code |
| `devices.list` | `id` | the household's paired devices for a composer's picker; a refusal is `devices.error` with the stable code |
| `board.state` | `id`, `view?` (`myDay`, `group`, `calendar`, `shopping`, `rules`, `preferences`, `activity`; default `group`), `from?` (calendar start date) | family board: one page's view model, computed in the sidecar |
| `board.propose` | `id`, `scope` (`shared`/`private`), `op` (an op body without `opId`/`at`; a create may leave out `item.id`) | family board: propose one change; the sidecar mints the ids (D10) |
| `board.members` | `id` | family board: the roster; `holdsPrivate` per member (the screen names it) |
| `board.keys` | `id` | family board: the private key's state, peers to verify and this PC's fingerprint |
| `board.verify` | `id`, `deviceId?`, `fingerprint` | family board: the person compared this fingerprint on both screens (D16) |
| `alert.answer` | `id`, `key`, `action` (`confirm`, `claim`, `done`, `snooze`) | a toast button; `snooze` is device-local, the others are board ops |
| `alert.snooze` | `id`, `key` | the same as `alert.answer` with `snooze` |
| `secret.loaded` | `privateKeys:[{deviceId, epoch, keyB64}]` | at start, the private-scope keys from Credential Manager, in memory only; the sidecar uses only those of its own device id; no reply; never logged |
| `shutdown` | - | the host is closing; the sidecar exits |

### sidecar -> host

| type | fields | meaning |
|---|---|---|
| `ready` | `version` | the loop is loaded and can take a turn |
| `configured` | `id`, `bridge`, `model` | settings accepted; the summary carries no secrets |
| `log` | `text` | a human-readable line for the host's log |
| `step` | `id` (turn), `index`, `action`, `classification`, `tier`, `approved`, `executed`, `verified`, `error?`, `at`, `durationMs` | one action finished; the rail can fill live |
| `device.request` | `id`, `op`, plus op fields | perform one device action on the host |
| `browser.request` | `id`, `op` (`navigate`, `read`, `click`, `type`), plus op fields | perform one `web.*` action in the host's WebView2 window |
| `approval.request` | `id`, `title`, `body`, `amount`, `merchant`, `consequence`, `isPayment`, `action`, `relay?` | ask the person; `relay` carries the A2UI card and the challenge for a phone to answer safely |
| `session` | `token`, `refresh` | the sidecar rotated the bridge pair; the host persists it |
| `backend.pair` | `id`, `accepted`, `error?` | whether the engine started the pairing attempt; never carries a secret |
| `backend.qr` | `link`, `png` | the QR a live pairing shows; the link and the PNG are the session's secret until a phone vouches |
| `backend.pair.result` | `ok`, `deviceId?`, `householdId?`, `error?` | the pairing finished (a failure names the reason) |
| `backend.pair.cancel` | `id`, `cancelled` | the pairing attempt was cancelled |
| `backend.status` | `id?`, `paired`, `deviceId?`, `householdId?`, `online`, `phoneOnline`, `phoneDeviceId?` | the engine's gateway view; a reply when `id` is set, an event otherwise |
| `gateway.approval.ask` | `id`, `allow`, `reason?`, `phone?` | the phone's answer; `phone` is `{from, approval}` unchanged, absent when there was no phone (`reason: "no-phone"`) |
| `turn.end` | `id`, `conversationId`, `title`, `answer`, `steps[]`, `chainOk`, `plan[]`, `checkpoints?`, `modelInput?` | the turn finished; `plan` is the steps waiting for approval on a plan-first turn; `checkpoints` is `{complete, missing[]}` when the request named any; `modelInput` is `uia-tree` when a model read the accessibility tree |
| `conversation.*` | echo `id` plus the payload | replies to the conversation messages above |
| `memory.list` | `id`, `ok`, `items:[string]` | the memory facts; also the reply to add/delete/clear |
| `skills.list` | `id`, `ok`, `items:[{trigger, action}]` | the learned pairs; also the reply to add/delete/clear |
| `memory.error` / `skills.error` | `id`, `ok:false`, `code`, `error` | a malformed or unsupported memory/skill request |
| `history.list` | `id`, `ok`, `items:[{conversationId,title,runId,createdAt,steps,executed,failed}]` | finished turns |
| `usage.summary` | `id`, `ok`, `total`, `executed`, `failed`, `payments`, `lastSevenDays`, `topActions:[{kind,count}]` | usage counters |
| `recipes.list` | `id`, `ok`, `items:[{goal,app,steps,at,replayable,screenHash,endHash}]` | saved repetitions; also the reply to delete/clear |
| `history.error` / `usage.error` / `recipes.error` | `id`, `ok:false`, `code`, `error` | a refused read or mutation |
| `profiles.list` | `id`, `ok`, `selected`, `items:[{key,label}]` | the shared profile catalogue |
| `profiles.error` | `id`, `ok:false`, `code`, `error` | an unknown profile |
| `capabilities.summary` | `id`, `ok`, `platform`, `profile`, `model*`, `bridge`, `gateway*`, `memory`, `skills`, `recipes`, `runs`, `windowsApps` | the live capability probe |
| `file.attached` | `id`, `attachment?`, `error?` | the attachment was accepted or refused |
| `file.removed` | `id`, `ok` | the pending attachment was dropped |
| `task.*` | echo `id` plus the task payload | replies to the task messages above |
| `task.error` | `id`, `ok:false`, `code`, `error` | a task message was refused (a bad request in P4) |
| `task.send` | `id`, `ok`, `taskId?`, `code?` | the server accepted the `task.create` (`taskId` is its id) or refused it (`code`); the goal is never echoed |
| `devices.list` | `id`, `ok`, `items:[{id,memberId,platform,name,lastSeenAt?,revokedAt?,current}]` | the picker's devices; revoked ones stay in the list so the caller can show them as such |
| `devices.error` | `id`, `ok:false`, `code`, `error` | a refused device list; the code is stable, never a token |
| `chat.changed` | `conversationId` | a backend sync pass changed this conversation; reload it. Never carries message text |
| `board.state` | `id`, `ok`, `page`, `memberId`, `today`, `timezone`, `scopes[]`, `updateRequired`, `keptAside[]`, `pending`, `members[]`, plus the page's part (`items`, `occurrences`, `from`, `lists`, `rules`, `preferences`, `activity`) | one board page; board content for this screen only, never logged |
| `board.proposed` | `id`, `ok`, `opId` | the change is shown and queued |
| `board.members` | `id`, `ok`, `memberId?`, `members:[{id,name,holdsPrivate,hasAccount,permissions}]` | the roster |
| `board.keys` | `id`, `ok`, `state`, `epoch?`, `ownFingerprint`, `toVerify:[{deviceId?,fingerprint}]`, `unverifiedTargets[]`, `lostEpoch?` | the private key's state; no key material |
| `board.changed` | `seqs:{shared, private?}`, `updateRequired` | the board changed; pages ask again with `board.state` |
| `board.dropped` | `opId`, `code` | an own proposal will never be on the board (the reducer's code, or the server's `E_*`) |
| `board.error` | `id`, `request`, `ok:false`, `code`, `error` | a refused board request; screens read `code` only (`stale`, `forbidden`, `not_found`, `invalid`, `conflict`, `not_ready`, `update_required`, `scope_not_held`, `unknown_fingerprint`, `unknown_alert`, `E_SCHEMA`, `E_UNSUPPORTED`, `E_INTERNAL`) |
| `alert.show` | `key`, `title`, `body`, `itemId`, `scope`, `urgent`, `actions[]` | show one toast tagged `key`; title and body are never logged |
| `alert.cancel` | `key` | remove the toast tagged `key` |
| `alert.answered` | `id`, `ok`, `opId?` | the reply to `alert.answer`/`alert.snooze` |
| `secret.put` | `scope`, `deviceId`, `epoch`, `keyB64` | keep this private-scope key in Credential Manager, under the device it was issued to; key material, never logged on either side |

## Device operations in v1

| op | fields | host does |
|---|---|---|
| `observe` | - | returns a UI Automation tree and an observation |
| `tap` | `ref?`, `x?`, `y?` | pattern first, then a click |
| `doubleTap` | `ref?`, `x?`, `y?` | two presses |
| `longPress` | `ref?`, `x?`, `y?` | one held press |
| `type` | `text`, `ref` | `ValuePattern`, then the keyboard; **ref required** |
| `swipe` | `fromX`, `fromY`, `toX`, `toY` | a drag |
| `key` | `key` (`back` or `home`) | Escape or show-desktop |
| `launch` | `app` | launch and prove the foreground |
| `foreground` | - | the foreground process name |
| `openLink` | `url` | open an http/https/ms-settings URI and report the foreground |
| `screenshot` | - | `image` (base64 PNG) or no frame for a protected window |
| `stop` | `app` | ask the window to close; a save prompt is reported, never killed |
| `apps` | - | the Start-menu list: `[{package, label}]` |

A `device.result` carries `ok`, and on success any of `observation`, `app`,
`text` (which path an action took), `image` (base64 PNG) or `apps`
(`[{package, label}]`). An unimplemented op must answer `ok: false` with an
`error` the user can read; silence is a bug.

A `browser.result` carries `ok` and, on success, `text`. `web.read` returns the
page as `URL`, `TITLE`, one `[wN] role "label"` line per control, then `TEXT`;
`web.navigate`, `web.click` and `web.type` return a short sentence. A missing
WebView2 runtime answers `ok: false`; it is never reported as an empty page.

## Memory and skills

The sidecar stores memory facts in `memory.json` and trigger → action pairs in
`skills.json` under the data directory. Both implement the same
`com.hopa.stores` contracts as Android, and their prompt text is identical. A
turn passes the current text in `TurnContext.memory` and `TurnContext.skills`;
the host never needs to resend them. Facts and triggers are user content: log
counts, not their text.

`history.list` and `usage.summary` are projections over `records.json`;
`recipes.list` reads the shared `RecipeStore`. All three are read-only except
the recipe delete/clear commands. None of them writes a second copy of the data.

## Approval rules

- `approval.request` is sent only when the real `ApprovalPolicy` says the action
  needs one. The host cannot pre-approve, batch or remember a decision.
- A missing, late or malformed `approval.result` counts as **deny**.
- The sidecar waits at most **120 s**; then the action is denied and recorded
  with `executed: false`.
- A payment is denied unless the person answers this exact request. No token,
  flag or environment variable changes that.

## Task shapes (P4)

`task.list` -> `{"type":"task.list","id":"…","ok":true,"tasks":[{"id":"t-1","state":"queued",…}]}`

`task.needs_approval` creates a task in `needs_approval` with
`{goal, approval:{title, body, amount, merchant, consequence, isPayment, action}}`.
The target answers with `task.result` carrying `{approval:{allow}}`.

`task.start`, `task.get`, `task.handoff` and `task.event` share the task object
below. P4 implements a **local view of a backend gateway task**
(ADR-0024). States and event names are the gateway's, from ADR-0022 and
`contracts/schemas/gateway.v1.schema.json` — this is not a second state machine:

```json
{"id":"t-1","state":"queued|delivered|acked|progress|needs_approval|done|failed|cancelled",
 "from":"pc","to":"phone",
 "events":[{"index":0,"type":"task.create|task.needs_approval|deliver|task.ack|task.progress|task.result|task.error|task.cancel","from":"pc","at":0}],
 "postconditions":["…"],"approver":{"device":"pc|phone","at":0}}
```

`task.start` creates a view in `queued`. `task.handoff` records the target; the
host sends `task.create` to the gateway, and the sidecar learns of delivery
through `task.event`. `task.event` applies one gateway event and moves the state
exactly as `TaskRouter` does. `task.get` returns the view; `task.list` returns
the array. `from` is the server-set device id mapped to `pc`/`phone`; a client
cannot name another device. An `approver` on a result comes from the gateway
`platform` (`windows -> pc`, `android -> phone`) and the authenticated sender —
an `allow` that claims the phone but arrived from the PC side is refused. P4
also carries `task.needs_approval` as its own state: the host sends the approval
request on the gateway, the phone answers with `task.result` containing
`{approval:{allow}}`, and the sidecar records `approver.device` from the answer
source. A host with no live phone link gets a local sheet and never claims a
phone approval.

## Rules

- One message per line, UTF-8, no pretty printing.
- `id` is unique per request. The sidecar waits at most **20 s** for a
  `device.result`, then the action fails with a device error.
- The sidecar waits at most **30 s** for a `browser.result`; a page load is
  slower than a UIA action, and a timeout is a browser error.
- The host waits at most **120 s** for a `turn.end`.
- A `turn.end` without a matching `turn.start` is ignored and logged.
- The sidecar never writes logs to stdout; a stray `println` breaks the stream.
- No secrets travel after `configure`: `session` carries tokens because it is the
  rotation the host must persist, and it is never logged.
- `step` is additive. A host that ignores it still behaves correctly.

## Example

```
host -> {"type":"hello"}
sidecar -> {"type":"ready","version":1}
host -> {"type":"turn.start","id":"g-1","goal":"click the notepad text area"}
sidecar -> {"type":"step","id":"g-1","index":0,"action":"ui.tap","classification":"read","approved":null,"executed":true,"verified":true,"error":null,"at":1763000000000,"durationMs":41}
sidecar -> {"type":"turn.end","id":"g-1","conversationId":"c-1","title":"click the notepad text area","answer":"Done.","steps":[…],"chainOk":true}
host -> {"type":"shutdown"}
```
