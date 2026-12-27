# Architecture reading map

Read these before editing. Paths are relative to the repository root.

| Source | Why it matters |
|---|---|
| `AGENTS.md` | Safety invariants, module boundaries, generated-data rules |
| `docs/design/decisions/0037-scenario-orchestration.md` | Authority for anchors, task catalog, channel order, and generated capabilities |
| `docs/reference/shared-data.md` | Which files are generated and which checks gate them |
| `spec/schemas/app-tasks.schema.json` | Allowed task, parameter, and channel shapes |
| `tools/checks/check-app-tasks.py` | Cross-check between the task catalog and anchor specs |
| `tools/checks/check-anchor-copies.py` | Byte-identity rule for the local-only `anchor/` workspace |
| `tools/scripts/build-anchor-capabilities.py` | How model-facing capabilities are generated |
| `core/decision/src/main/kotlin/com/hopa/decision/anchor/` | How apps, graphs, missions, rules, and collected values are consumed |
| `core/decision/src/main/kotlin/com/hopa/decision/task/` | How catalog channels are resolved before the anchor fallback |

## How the pieces connect

```text
spec/anchors/<app>/{app,graph,rules,cases,prompts}.json
spec/app-tasks/app-tasks.v1.json
        │
        ├─ build-anchor-capabilities.py ──> spec/anchors/capabilities.v1.json
        │                                      │
        │                                      └─ copied into core/decision resources
        │
        └─ copied into the Android decision module and read at runtime
```

A request is resolved in this order:

1. a documented deep link;
2. a declared intent;
3. an existing HOPA API/function, only when the host exposes it;
4. the app's UI anchor.

The task catalog stores channels and the anchor fallback mission. The anchor
graph and rules drive the UI fallback. A channel is usable only when its
landing state is an anchor state and the observed screen matches it.

## Anchor files

- **`app.json`** declares the app identity, home state(s), how to reach home,
  mission patterns and typed fields, terminal/finish states, and optional
  value collection or send-verification metadata. Mission regexes are for
  deterministic parsing and never appear in a model prompt.
- **`graph.json`** describes observed screens as states, their identifying
  conditions/signatures, and transitions. It is live-device data, not a guess
  from screenshots.
- **`rules.json`** chooses the next graph state from the mission kind, UI
  history, and progress. Rules must not key on free-form prompt text.
- **`cases.json`** records expected rule decisions for UI trajectories. The
  Kotlin tests replay every case.
- **`prompts.json`** records prompt parsing cases: `OK` with kind and vars, or
  `NEEDS_MODEL` / `NEEDS_USER`. The capability generator uses `OK` cases as
  examples.
- **`spec/app-tasks/app-tasks.v1.json`** is the single catalog for one-app
  tasks, parameters, channels, landing/progress states, and anchor fallback
  missions.

`anchor/apps/<app>/` is a gitignored, local-only replay workspace. It is not
shipped. When that workspace exists, `spec/anchors/<app>/` and
`anchor/apps/<app>/` must stay byte-identical for every shared JSON file.

## Canonical examples

Read the closest real example before writing a new spec. The loader/test code
is authoritative if an example and the instructions differ.

| Pattern | Example |
|---|---|
| UI-only multi-step app | `spec/anchors/agoda/` |
| Navigation and prompt parsing | `spec/anchors/calendar/` |
| Outward send and proof | `spec/anchors/gmail/`, `spec/anchors/whatsapp/` |
| Values read from a finish screen | `spec/anchors/maps/` |
| Simple capture flow | `spec/anchors/camera/` |

## Boundaries

- The shared engine in `core/` must stay free of Android/UI code.
- Anchors are deciders, not executors. Every action still goes through
  `ActionExecutor` and the approval policy.
- Generated files are never hand-edited. Change the source, run the generator,
  and commit the regenerated result.
- User-visible product changes follow the README/CHANGELOG rule in
  `AGENTS.md`; a skill invocation should not update those unless the resulting
  product behavior actually changed.
