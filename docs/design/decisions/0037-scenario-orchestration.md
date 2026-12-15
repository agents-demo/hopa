# 0037 — Scenario orchestration: multi-app anchor chains

**Status:** accepted (2026-12-08), revised (2026-12-14), revised (2026-12-15)

## Context

The decision anchors (per-app state graphs + voting rules, cited in code as
"ADR-0027" — that number is taken by Windows semantic parity; this record is
the anchor/scenario authority) answer one app's screens deterministically and
hand anything else to the model. Nothing binds two anchor apps into one goal:
"Find a public transport route from A to B, then send the ETA to C" needs Maps
to finish, its ETA to be read off the route screen, and Gmail to receive that
ETA as the body of an email — with the send still gated.

The project's own status (`docs/project/plan/android/cross-app-features.md`)
lists this as the open gap: "No planner that holds state across apps, no
cross-app checkpoints, no verification handoff."

## Decision

A **scenario** is a chain of app steps, planned by the model one app at a time
and/or matched from known templates, executed app by app, orchestrated by one
runner:

1. **The model interprets the prompt and plans the next app.** When a known
   template (`spec/scenarios/*.json`) covers the goal, its trigger's named
   groups fill the templates without a model call. Otherwise the planner (the
   model, one call per step) reads the goal and the results of the steps
   already done, picks the next app, and — when the app is anchor-supported —
   formalizes the prompt into the app's own mission shape (the catalogue and
   spec: `spec/anchors/<app>/app.json → missions[]`). Every formalized mission
   is re-parsed by the app's own patterns (`MissionParser`); an ambiguous or
   invalid fill stops before anything is tapped (or routes the sub-goal to the
   general loop, which is the honest generalist).
2. **An anchor-supported app runs its formalized mission through the normal
   step loop** (`AnchorDecisionPolicy` → `ActionExecutor`) with the anchor as
   the step's ONLY decider. The model never drives a step of an app the
   planner handed to its anchor: an anchor that abstains or loses the screen
   fails the step honestly and the scenario stops. The gate is unchanged —
   anchors stay deciders, never executors.
3. **The loop waits for the anchor result and plans the next step.** A
   finished screen's scalar values (`collect_value` in the app spec, e.g.
   Maps' ETA at the transit terminals) flow back to the planner, which
   formalizes the next app's mission from them; a known template fills its
   `<result:<app>.<slot>>` placeholders from the same values. A required value
   that never arrived stops the scenario honestly instead of inventing it.
4. **An app the anchors do not cover runs completely in the general agent
   loop**: the model opens the external app and acts through the device
   interface (accessibility or the adb shell), and the chain continues
   afterwards with that step's result.
5. **Sending asks.** An outward step (Gmail Send) is an approval question
   before it runs: a known plan with an outward step asks before anything runs
   (regardless of plan-first), and the anchor always asks at the Send
   transition — the draft with the resolved recipient, subject and body is
   what the person reviews, and the draft's recipient must match the
   mission's. The Sent snapshot proves the send; unproven or unanswered is
   never reported as sent. A question nobody answered in the turn ends it with
   the options, and the person's answer resumes the reviewed step — exactly
   once — through the shared approval store.
6. **Stop on failure.** A failed or handed-over step stops the scenario with
   an honest report; the orchestrator never guesses its way into the next app.

7. **Anchor fallback to the on-device decision model** (2026-12-15 revision,
   Decisions 2 and 6 above): when an anchor step hits an error state, a state
   timeout, or ASK_MODEL (rules abstain), the mmBert tree ranker decides that
   step and every later step of the turn (a per-turn latch). A latched outcome
   never falls through to the standalone tree/model/cloud rungs: a step the
   decision model cannot answer ends with an honest error. The fallback is
   optional (the same tree-ranker toggle as the standalone rung); with it off
   or its weights missing the anchor is the step's only decider and a failure
   stops the scenario, exactly as before. See
   `AnchorWithTreeFallbackPolicy` in `core/agent/decision/anchor` and
   `anchor/fallback-to-decision.md`.

Where it lives: `core/agent/plan` (the step planner, template matching),
`core/agent/turn` (`ScenarioOrchestrator`, the `SCENARIO` turn source),
`core/decision/anchor` (`collect_value` reading, the `ScenarioTemplate`
catalog), `spec/scenarios/` (template data), `anchor/anchor_scenario.py`
(the device-replay twin for the same data).

## Consequences

- A client without a planner keeps the classic path: known templates and
  carried plans run scenarios, and the step loop keeps its anchor rung.
- Commands, graphs and the plan gate run ahead of the orchestrator; the
  orchestrator is the only anchor router when a planner is wired.
- `collect_value` and `ScenarioTemplate` are Python↔Kotlin parity surfaces,
  like the anchor specs; `spec/anchors` byte-identity is unchanged.
- Out of scope for now: Harmony (frozen, ADR-0020) and Windows (its own PC
  graph catalogue); a scenario-level bench shape (the chained flow is
  verified by `anchor_scenario.py` and the app; bench keeps single-app
  tasks, and a send task drafts without sending).
