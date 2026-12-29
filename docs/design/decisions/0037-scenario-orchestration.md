# 0037 - Scenario orchestration: multi-app anchor chains

**Status:** accepted (2026-12-08), revised (2026-12-14), revised (2026-12-15), revised (2026-12-17), revised (2026-12-21)

## Context

The decision anchors (per-app state graphs + voting rules, cited in code as
"ADR-0027" - that number is taken by Windows semantic parity; this record is
the anchor/scenario authority) answer one app's screens deterministically and
hand anything else to the model. Nothing binds two anchor apps into one goal:
"Find a public transport route from A to B, then send the ETA to C" needs Maps
to finish, its ETA to be read off the route screen, and Gmail to receive that
ETA as the body of an email - with the send still gated.

The project's own status (`docs/project/plan/android/cross-app-features.md`)
lists this as the open gap: "No planner that holds state across apps, no
cross-app checkpoints, no verification handoff."

## Decision

A **scenario** is a chain of app steps, planned by the configured model one
app at a time, executed app by app, orchestrated by one runner:

1. **The configured planner is the only goal router.** The model reads the
   goal and the results of the steps already done, picks the next app, and -
   when the app is anchor-supported - formalizes the prompt into the app's own
   mission shape. There are no regex-triggered scenario templates and no
   special-case app sentences in the planner prompt: a goal is never matched
   against a pre-written phrase to bypass the model. Every formalized mission
   is re-parsed by the app's own patterns (`MissionParser`); an ambiguous or
   invalid fill stops before anything is tapped (or routes the sub-goal to the
   general loop, which is the honest generalist).
2. **Anchor support is generated data, exposed as a skill to external models**
   (2026-12-21 revision). `spec/anchors/capabilities.v1.json` is generated from
   the anchor specs (`spec/anchors/<app>/app.json` and optional
   `prompts.json`) and the single-app task catalog
   (`spec/app-tasks/app-tasks.v1.json`) by
   `tools/scripts/build-anchor-capabilities.py`. It is the model-facing
   contract: app ids/names/packages, mission kinds, descriptions, typed fields,
   choices, defaults, clean templates/examples, send capability, collected
   value slots and one-app tasks. Regexes remain in `app.json` for
   `MissionParser` and never reach a prompt.
   - An **external model** receives the compact capability index (supported
     apps and mission kinds) and asks for one app's detail with a
     `lookup: <app id>` skill line; the planner answers with that app's clean
     capability detail and asks again for the plan.
   - An **on-device model** receives the compact manifest inline and a sampler
     grammar naming the supported app ids. The manifest is filtered to the
     anchor apps installed on the phone when the installed list is known.
3. **An anchor-supported app runs its formalized mission through the normal
   step loop** (`AnchorDecisionPolicy` -> `ActionExecutor`) with the anchor as
   the step's first decider. When the anchor abstains or loses the screen before
   any approval, the same step is handed to the general model loop (with the
   same gate); a refused approval or an approval-involved step is never retried
   through the model, and stops honestly. The gate is unchanged - anchors stay
   deciders, never executors.
4. **The loop waits for the anchor result and plans the next step.** A
   finished screen's scalar values (`collect_value` in the app spec, e.g.
   Maps' ETA at the transit terminals) flow back to the planner, which
   formalizes the next app's mission from them. A required value that never
   arrived stops the scenario honestly instead of inventing it.
5. **An app the anchors do not cover runs completely in the general agent
   loop**: the model opens the external app and acts through the device
   interface (accessibility or the adb shell), and the chain continues
   afterwards with that step's result.
6. **Sending asks once.** An outward step (Gmail Send) is an approval question
   before it runs: a carried plan with an outward step asks before anything
   runs (regardless of plan-first). At the Send transition the anchor asks no
   question of its own; its Send tap reaches `ActionExecutor` unfiltered and
   the executor's approval card ("Send this message?") is the single question.
   That card is fail-closed even with autonomy on, and it never downgrades a
   payment. The anchor keeps the draft check: the draft's recipient must match
   the mission's before the tap is emitted, and the Sent snapshot proves the
   send afterwards; unproven or denied is never reported as sent. Other
   approval transitions (a delete) still ask through the anchor's option
   question and resume - exactly once - through the shared approval store; a
   question nobody answered ends the turn with the options.
7. **Stop on failure.** A step that still fails after its fallback (or whose
   approval was refused) stops the scenario with an honest report; the
   orchestrator never guesses its way into the next app.

8. **Anchor fallback to the on-device decision model** (2026-12-15 revision,
   Decisions 3 and 7 above): when an anchor step hits an error state, a state
   timeout, or ASK_MODEL (rules abstain), the mmBert tree ranker decides that
   step and every later step of the turn (a per-turn latch). A latched outcome
   never falls through to the standalone tree/model/cloud rungs: a step the
   decision model cannot answer ends with an honest error. The fallback is
   optional (the same tree-ranker toggle as the standalone rung); with it off
   or its weights missing the anchor is the step's only decider and a failure
   stops the scenario, exactly as before. See
   `AnchorWithTreeFallbackPolicy` in `core/agent/decision/anchor` and
   `anchor/fallback-to-decision.md`.

9. **One-app tool with a single JSON catalog: deep link -> intent ->
   internal API -> anchor UI** (2026-12-17 revision): the model's job is the
   cross-app sequence; the inside of one app is handled by a one-app expert
   tool (`AppTaskTool` in `core/decision/task`). For a single-app request the
   multi-app orchestrator calls a **model break prompt** (`SingleAppTaskBreaker`
   in `core/agent/plan`) that turns the request into the tool's structured
   contract `{app, task, arguments}` using the catalog digest. That break
   prompt is the classic no-planner route: when a multi-app planner is wired,
   the planner routes the goals not already covered by a deterministic recipe,
   graph or command (including single-app ones), so a multi-action request
   cannot be collapsed into one app task. The model never
   writes URLs, intents or API payloads. The tool reads one file,
   `spec/app-tasks/app-tasks.v1.json` (checked by
   `tools/checks/check-app-tasks.py`), validates the arguments, and resolves
   the ordered channels: deeplink, intent, then an existing internal HOPA API
   (`system.addEvent`, or `api.call` / `app.function` only when the host
   declares it available), and finally the app's anchor UI fallback. The same
   tool resolves each app step planned by the multi-app model orchestrator
   (`AnchorPlanSource` / `ScenarioOrchestrator`) and the anchor's pending
   question resume; no link or intent is hardcoded in Kotlin.
   The catalog's channels currently cover Gmail's prefill-only `ACTION_SENDTO`
   / `mailto:` compose and the `mail.google.com` App Link inbox; Maps URLs for
   home, search and directions carrying origin, destination and travel mode,
   plus the `google.com/maps/timeline` App Link (Maps settings has no public
   App Link and uses the account-sheet UI anchor); Calendar month-view App
   Links, the event-template link and the internal `system.addEvent` editor
   fallback (Calendar's day/week paths only move the date in the remembered
   view, so day/week/schedule queries use the UI anchor); Instagram App Links
   for profile, post, hashtag, location, story camera and home plus the text
   `ACTION_SEND` share to Direct (prefill only); WhatsApp `wa.me` links,
   `whatsapp://send?text=`, text `ACTION_SEND` and verified group-invite,
   channel, event and call-link App Links (prefill/navigation only); Agoda
   and the UI-only tasks fall through to the anchor with no fabricated
   channel. Each channel is a normal action through `ActionExecutor` and the
   gate; the policy accepts a channel only when the observed screen is in its
   expected landing states, otherwise it tries the next channel and then the
   anchor's normal UI operations (home prelude and graph rules). A deep link
   is navigation, not a result: a send still asks through the executor's
   approval card before the tap and is proven in Sent (or from the sent
   bubble/Status screen state declared by
   `verify_send.mode = "state"`), an unsupported Maps mode gets no link, and
   the action's path tier is `intent`. The generic `anchor` task carries the
   raw request for the app's mission parser; `anchor/anchor_replay.py` remains
   the local-only Python replay twin.

Where it lives: `spec/app-tasks/` (the one task catalog),
`spec/anchors/capabilities.v1.json` (the generated model-facing manifest),
`tools/scripts/build-anchor-capabilities.py` (the generator),
`core/decision/anchor` (`AnchorCapabilityCatalog`, `collect_value` reading and
the anchor decision policy), `core/decision/task` (the catalog loader,
`AppTaskTool`), `core/agent/plan` (the multi-app planner and the single-app
break prompt), `core/agent/turn` (`ScenarioOrchestrator`, the `SCENARIO` turn
source).

## Consequences

- There is no scenario-template path: a configured planner owns goal routing,
  and a client without a planner keeps the classic path (carried plans run
  scenarios, and the step loop keeps its anchor rung).
- The model-facing anchor capabilities are a generated artifact: change the
  anchor specs or the task catalog and run
  `tools/scripts/build-anchor-capabilities.py`; CI checks it with `--check`.
  No app-specific prompt patches or regex hints are allowed in the planner.
- Stored recipes, hand-written graphs (`graphs.v1.json`) and canonical commands
  that already cover the goal run ahead of the planner, and a planner `model:`
  step never consults the hand-written graphs. The orchestrator is the only
  anchor router when a planner is wired.
- `collect_value` is a Python<->Kotlin parity surface, like the anchor specs;
  `spec/anchors` byte-identity is unchanged.
- Out of scope for now: Harmony (frozen, ADR-0020) and Windows (its own PC
  graph catalogue); a scenario-level bench shape (the chained flow is
  verified by the app; bench keeps single-app tasks, and a send task drafts
  without sending).
