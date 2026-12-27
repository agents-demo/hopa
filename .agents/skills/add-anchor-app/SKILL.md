---
name: Add anchor app support
description: Add a new Android app to HOPA anchor support, using verified deep links, intents, or exposed APIs first and a UI anchor graph when no interface covers the requested prompt.
---

# Add anchor app support

Use this skill when asked to add an Android app to HOPA's anchor support or to
extend an existing anchor to new prompts. The deliverable is app data under
`spec/anchors/<app>/`, any matching tasks in
`spec/app-tasks/app-tasks.v1.json`, and the regenerated
`spec/anchors/capabilities.v1.json`.

Read the skill's references only as the working guide. When they disagree with
`AGENTS.md`, ADR-0037, code, or a checker, the repository wins.

## Non-negotiable rules

- **Never install, uninstall, update, or reset an app or device.** The app must
  already be installed. If it is missing, or no single ready device can be
  identified, notify the user and stop before writing any file.
- **Do not guess the package, device, or scope.** Collect the Android package,
  target device when more than one is attached, and the prompts that must work.
  If the package was not supplied, it may be resolved from installed packages
  and confirmed with the user. If the prompts are missing, ask for them.
- **Probe safely.** Phone interaction is for read-only navigation, inspection,
  and reversible UI exploration. Never perform a real send, payment, booking,
  deletion, purchase, or account change to observe a screen. Do not install
  helper apps or grant permissions during probing.
- **A deep link is navigation, not completion.** A send still needs the existing
  approval gate and proof from the Sent state or another declared proof state.
- **Do not put app-specific logic in Kotlin.** Add or update shared data and
  generators; never hardcode links, intents, selectors, or mission parsing in
  `core/` or `apps/`.
- **No secrets or account data in git.** Screenshots, raw UI dumps, device
  serials, credentials, and personal data stay out of tracked files.

## Workflow

### 1. Read the current architecture

Before touching the phone or files, read the sources named in
`references/architecture.md`. Confirm the current data flow, safety
invariants, generated artifacts, and checker rules. Use the live schemas,
loaders, and checkers as the source of truth for field shapes.

### 2. Preflight the device and package

Follow `references/device-probing.md`. Select an explicit device when needed
and verify that the package is installed. Report the exact blocker and stop
without edits when:

- no device is ready or authorized;
- there is no unambiguous target device;
- the package is not installed;
- the user's required prompts or intended outcomes are unknown.

### 3. Decide channel versus UI coverage

Copy `templates/coverage-matrix.md` into the working notes (not into `spec/`)
and fill one row per supplied prompt.

Inspect the installed package for exported activities, intent filters, App
Links, and documented launch behavior. Probe only safe deep links and intents
on the device. Check whether HOPA already exposes a usable API/function channel;
an exported Android component is not by itself a HOPA channel.

A prompt is covered by an interface only when the probe reaches an observed
landing screen and the expected task result is genuinely satisfied or
subsequent proof is defined. Otherwise mark it `UI anchor`. Record failed or
unverified ideas outside `spec/` rather than encoding guesses.

### 4. Write the shared data

Follow `references/anchor-authoring.md` and the current examples it names.

- **Always add `spec/anchors/<app>/app.json` and `graph.json`.** Every app in
  the task catalog must name an anchor with these files, landing states, and
  an anchor fallback.
- **Interface-covered prompts:** add their parameters, ordered channels,
  landing/progress states, and fallback mission to
  `spec/app-tasks/app-tasks.v1.json`. Keep the graph to the states needed to
  verify those channels; do not invent an interactive graph that was not
  observed.
- **Prompts without a verified interface:** capture the needed states on the
  phone, then add the full UI anchor: mission patterns and `prompts.json`,
  `graph.json`, `rules.json`, and `cases.json`. Cover the supplied prompts and
  representative abstentions/out-of-scope prompts.
- Add the generic `anchor` task for the app, following existing catalog entries.
- If the local-only `anchor/apps/` workspace already exists, keep
  `anchor/apps/<app>/` byte-identical to `spec/anchors/<app>/`. From a clean
  checkout, write only under `spec/`; creating a partial `anchor/apps/` tree
  breaks the copy check.
- Regenerate `spec/anchors/capabilities.v1.json` with
  `python tools/scripts/build-anchor-capabilities.py`. Never hand-edit it.

### 5. Validate

Run the checks in `references/validation.md`. On-device replay is useful
evidence but never replaces the offline checks; a check that was not run must
be reported as not run, not as passed.

**Retest through HOPA's visible chat UI, not the debug goal hook, when the
person asks for a HOPA chat test.** Follow
`references/validation.md` § "Visible HOPA chat retest". The debug-only
`DebugGoal` broadcast is headless measurement: it writes
`files/eval/result-<id>.json` and never updates the visible chat conversation,
so it cannot verify that the prompt and answer appear in HOPA chat. Keep
`uiautomator dump` away from pending approvals and approval-gated actions; it
can disconnect the accessibility service and make an approved action fail.
Approval cards are always pressed by the person, never by the agent.

### 6. Report

Finish with:

- the coverage matrix (prompt, verified interface, landing state, UI-anchor
  need);
- files added or changed and generated files regenerated;
- validation commands and results, including on-device verification;
- blockers, unverified channels, and anything deliberately left out.
