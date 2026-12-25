---
name: hopa-anchor-from-runs
description: Use when a HOPA Android goal for an app without an anchor keeps running in the general model loop and you want an anchor to handle it next time, or when adding or editing a decision anchor in spec/anchors/<app> from HOPA run records on the AndroidWorld emulator.
---

# Add a HOPA decision anchor from run records

Worked example: the Contacts `add_contact` anchor (`spec/anchors/contacts/`, commit `d6ec1434`), drafted from the `ContactsAddContact` runs.

## What you need

- Run records of the task: `/home/benzi/workspace/android_world/hopa_eval_results/<Task>_*.json`. Each `records[]` item has `kind`, `ref`, `text`, `app` and `targetKey`; `targetKey` is `NodeAnchor.key` (`type|text=…|desc=…|id=…`). `goal`, `stepSources` and `usage` show what the planner and the model did.
- The emulator with the app installed (AndroidWorld AVD), `adb`, and this repository.
- The engine contract, read before writing JSON: `core/decision/src/main/kotlin/com/hopa/decision/anchor/{AnchorModels,AnchorLoader,MissionParser,ScreenMatcher,AnchorEngine}.kt` and `decide()` in `core/agent/.../decision/anchor/AnchorDecisionPolicy.kt`.

## Steps

1. **Align every successful trace of the task.** The same goal text across traces is fine. Difference between traces is signal: Contacts had three successful runs meet a first-run prompt or a notification ask and one meet neither. Read the AndroidWorld task's `initialize_task` to know the true starting screen (Contacts clears the contacts provider, so the list starts empty).
2. **Read every screen live.** Records carry the step order and the control each step tapped, never the screen's landmarks. Read each screen with `uiautomator dump`, once from a cold start (`adb shell pm clear <app>`) and once from the task's starting state.
3. **Write the anchor files** in `spec/anchors/<app>/`:
   - `app.json`: `name`, `package`, `ui_packages` (packages whose dialogs belong to the flow), `home_state`, `home_states`, `missions`, `strip_app_prefix`/`strip_app_suffix`, `kind_terminals`, `finish_states`.
   - **Mission patterns**: start from the task template and add a couple of natural shapes. Matching is `matchEntire` after whitespace collapse and prefix/suffix stripping, case-insensitive; Python `(?P<name>…)` groups are converted to Java named groups (no underscores). Field kinds: `text` = typable ASCII, no `"`, no `%`, at most 500 chars; `phone` = digits only, 7–15. Guard optional words so they cannot be absorbed into a group (`(?!for\b)` before the first name; a single-name goal otherwise parses as first name `for`, last name `Hugo`). Capture a phone number as `\+?[0-9]{7,15}` with kind `text` if the leading `+` must survive (`phone` drops it and loses the country code).
   - **Near-miss fixtures**: add `NEEDS_MODEL` / `NEEDS_USER` cases for sibling tasks and odd input (a draft contact that must not be saved, a single name, a non-ASCII name, a number with spaces, a trailing instruction).
   - **States** (`graph.json`): `identify.conditions` are evaluated on the accessibility tree. `has_id` / `none_id` match id suffixes; `text` / `none_text` / `text_contains` / `focused_text` take an optional `id` scope. Every state needs `priority > 0` and conditions; priorities must rise along the path so a later state beats the tracked one. Do not key a condition on text the app reformats: Google Contacts rewrites a typed number (`+13920741751` shows as `+1 392-074-1751`), so the phone-entered state uses the row's `delete_button` and the vanished hint (`none_text "Phone"`).
   - **Cold-start screens** go in `home_states` so the anchor leaves them through explicit transitions instead of the Back prelude. List a dialog's package in `ui_packages`. Its resource ids carry the *resource* package: `com.android.permissioncontroller:id/…` even though the package is `com.google.android.permissioncontroller`.
   - **Transitions**: `click` with `find` (`by: resource-id` exact when the view has an id; `by: text` for the Contacts editor's id-less EditTexts). `set_text` types into the currently *focused* EditText, so each field needs `click field → focused state → set_text ${var} → typed state`. A `final: true` state plus `kind_terminals` proves the goal; `then` ends the step right after the action when the next screen is unreliable.
   - `rules.json`: one rule per transition, `intent_kind: mission_kind`, `progress_kind: last_call` equal to the source state, `probability >= 0.2`. A rule may vote `finish` only from a state the mission kind accepts as terminal (or final when no terminals are declared).
   - `prompts.json` (OK cases with exact `vars`, plus NEEDS_USER / NEEDS_MODEL) and `cases.json` (`calls` = history so far, `options` = targets plus `finish`, `expected` = target or `ask_model`). `AnchorFixturesTest` loops over `AnchorCatalog.APPS` and asserts both files.
4. **Validate before Kotlin.** Mirror `MissionParser`, `AnchorEngine.predict` and `ScreenMatcher.holds` in Python over the draft JSON: all fixture prompts and rule cases, extra near-miss probes, and a reachability check. Then dry-run the anchor against the live app with a mirror of `decide()`: `scripts/mirror_engine.py` in this skill (a mirror, not the engine; read its header). Run from the task's starting state with values the draft has never seen and expect `DONE on <final state>`. This is where a wrong selector or a pattern that swallows a word shows up before any build.
5. **Wire it in, test first.** Failing tests first: a goal routes to the app in `AnchorCatalogTargetTest` and a near-miss routes to null; a `<app>: …` reply becomes `PlannedStep.Anchor` in `AnchorPlanSourceTest`; a screen-by-screen walk in `AnchorDecisionPolicyTest`; a planner-to-anchor run with a scripted device in `ScenarioOrchestratorTest`. Then:
   - add the id to `APPS` in `core/decision/.../anchor/AnchorCatalog.kt` (`core/decision/build.gradle.kts` already copies `spec/anchors/*/{app,graph,rules}.json` into resources);
   - add the app and task template to `spec/app-tasks/app-tasks.v1.json` (`tools/checks/check-app-tasks.py` checks placeholders and that the template filled from its examples parses);
   - run `python tools/scripts/build-anchor-capabilities.py` to regenerate `spec/anchors/capabilities.v1.json`.
6. **Run the gates.** `./gradlew :decision:test :agent:test`; `python tools/checks/check-app-tasks.py`; `python tools/scripts/build-anchor-capabilities.py --check`; `python tools/checks/check-android-structure.py`; `python tools/checks/check-tree.py`; ktlint for the changed modules (the repo has pre-existing violations elsewhere; confirm none are on your lines). A user-visible change updates `README.md` and `CHANGELOG.md` in the same commit.
7. **Prove it on the benchmark.** Build `./gradlew :app:assembleDebug "-Phopa.fastDebug=true"` from `apps/android`, `adb install -r app/build/outputs/apk/debug/app-debug.apk`, then from `/home/benzi/workspace/android_world` run `.venv/bin/python run_hopa_task.py --task <Task> --seed <new seed>`. In the newest `hopa_eval_results/<Task>_*.json` every `stepSources` value must be `anchors`, `handoffs` empty, the answer the anchor's `Done: …`, and reward 1.0. Run the default seed as a second instance.
8. **Leave a learning** with `trail note` (the user's yes comes first), then `trail check` and commit.

## Emulator traps (AndroidWorld AVD)

- `uiautomator dump` suppresses and rebinds the other accessibility services, which makes `com.google.androidenv.accessibilityforwarder` crash on rebind ("keeps stopping" / "Application Error"). The dialog lands over the app and the next dump shows only the dialog. Around screen reads: `adb shell settings put secure enabled_accessibility_services <HOPA service only>`, restore the exact original string after, dismiss leftovers with `adb shell am force-stop com.google.androidenv.accessibilityforwarder`, then check `dumpsys accessibility` lists the forwarder as bound and `Crashed services:{}`.
- `pm clear <app>` brings first-run screens back; deny the permission ask once more afterwards so the device ends as found.
- Never force-stop the app under a live permission dialog: the denial then closes the dialog with no app behind it, which reads as "app not in front".
- `uiautomator dump` omits `PopupWindow` content: Contacts' phone-label menu appeared in a screenshot and in HOPA's tree (`android:id/text1` CheckedTextViews) but never in the dump. Read popups from a screenshot plus the model run's `targetKey`s; select the option by its exact text, not by a class filter.
- Do not key a state on a header that collapses when the list scrolls: DocumentsUI hides the entire `breadcrumb_text` bar after a swipe, so folder-list states must use the persistent `header_title` ("Files in <folder>"). Dump after the scroll, not only before it.
- HOPA's accessibility tree keeps hidden nodes that `uiautomator dump` omits (Pixel Camera always has `mode_list_layout`, the Selector rows and `accessibility_affordances`; the text nodes are `visible=false`). `ScreenMatcher` ignores `visible`, so `none_id`/`none_text` on those containers can never match and may match the wrong mode. Use positive landmarks that differ between screens (progress_overlay vs settings_cling vs recording_time_rect), and dump HOPA's own tree when in doubt.
- `uiautomator dump` never gets an idle state while a stopwatch is ticking (Clock running stopwatch and its chronometer notification): it returns `ERROR: could not get idle state` or stale pre-start XML, and can leave an AndroidWorld environment setup hung if the stopwatch was left running. Use HOPA's tree/benchmark for the running state, and clear the Clock app / collapse notifications after a manual stopwatch test.
- AndroidWorld clears the task app at init (Contacts: `pm clear com.android.providers.contacts`), so test contacts vanish on the next run.

## Review points

- Approval flags follow the observed classifications (`read` for every Contacts step, Save included); WhatsApp's `save_contact` does gate its Save. Make that call explicitly and say why in the fixtures' provenance or the PR.
- The anchor answers system prompts on the person's behalf in the narrowest way: Skip on a sign-in prompt, Don't allow on a permission ask; never Sign in or Allow.
- Leave unsupported shapes to the model, and pin each one as a `NEEDS_MODEL` fixture.
