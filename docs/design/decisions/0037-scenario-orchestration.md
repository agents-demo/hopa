# 0037 — Scenario orchestration: multi-app anchor chains

**Status:** accepted (2026-12-08)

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

A **scenario** is a chain of anchor missions, planned by the model and/or
matched from known templates, executed by the anchors, orchestrated by one
runner:

1. **The model interprets the prompt - once, and only to plan.** When no
   known template covers the goal, the model picks the apps and fills each
   app's mission template (the anchor's string interface,
   `app.json → missions[]`) in one call. When a known template
   (`spec/scenarios/*.json`) covers it, the trigger's named groups fill the
   templates - same shape, no model call. Either way, every filled mission
   is re-parsed by the app's own patterns (`MissionParser`); an ambiguous or
   invalid fill stops before anything is tapped.
2. **The anchors execute - the model never drives a step.** Each step runs
   its mission through the normal step loop (`AnchorDecisionPolicy` →
   `ActionExecutor`) with the anchor as the step's ONLY decider. There is no
   model rung inside a scenario step: an anchor that abstains or loses the
   screen fails the step honestly and the scenario stops. The gate is
   unchanged - anchors stay deciders, never executors.
3. **Results flow to the next step.** A finished screen's scalar values
   (`collect_value` in the app spec, e.g. Maps' ETA at the transit
   terminals) fill the next step's `<result:<app>.<slot>>` placeholders. A
   required value that never arrived stops the scenario honestly instead of
   inventing it.
4. **Sending asks.** A plan with an outward step (Gmail Send) is an approval
   question before anything runs — regardless of plan-first — and the anchor
   still asks at the Send transition; the Sent snapshot proves the send.
   Unproven or unanswered is never reported as sent.
5. **Stop on failure.** A failed or handed-over step stops the scenario with
   an honest report; the orchestrator never guesses its way into the next app.

Where it lives: `core/agent/plan` (plan types, template matching),
`core/agent/turn` (`ScenarioRunner`, the `SCENARIO` turn source),
`core/decision/anchor` (`collect_value` reading, the `ScenarioTemplate`
catalog), `spec/scenarios/` (template data), `anchor/anchor_scenario.py`
(the device-replay twin for the same data).

## Consequences

- Single-app prompts behave exactly as before: the scenario path only
  activates when a template matches or the caller carries a plan.
- `collect_value` and `ScenarioTemplate` are Python↔Kotlin parity surfaces,
  like the anchor specs; `spec/anchors` byte-identity is unchanged.
- Out of scope for now: Harmony (frozen, ADR-0020) and Windows (its own PC
  graph catalogue); a scenario-level bench shape (the chained flow is
  verified by `anchor_scenario.py` and the app; bench keeps single-app
  tasks, and a send task drafts without sending).
