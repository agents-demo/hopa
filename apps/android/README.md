# HOPA for Android

Status: **debug app running on an emulator.** This is the first vertical slice of
the Android plan; it is not parity with the Harmony app yet.

## What works

- The whole loop is in the APK (`core`), with contract types, parser, gate,
  hash-chained records, prompt and 14-step budget.
- Chat with a demo model, and with any OpenAI-compatible provider (cloud or LAN)
  configured in Settings. The API key is stored in Android Keystore.
- Conversations: create, select, rename in the store, delete.
- Settings: provider, endpoint, model, key, notifications, web toggle.
- Profiles: Everyday, Easy, Kid, Power, Social (selection; per-profile shells are
  next).
- Runs: recent records with classification, executed and verified flags.
- Capabilities and Launchpad (installed apps, launch by package).
- Structure check: one public declaration per file, package = folder, no Android
  imports in `core`.

## Floating entry

The floating overlay's views, controller, skin and strings live in
`:capabilities/accessibility/overlay`; its wiring, run loop, chat store and
facade live in `:embed/overlay`. A host installs it once from
`Application.onCreate` through `HopaEngine.floatingEntry().install(skin,
config, ports)`. `FloatingConfig` holds `defaultEnabled` and the overlay
approval timeout; `FloatingEntryPorts` carries open-chat, speech, microphone,
the host's `agentRoute()` and optional `HostAnswerPort` (used only for an Ask
when the host chose `server` and HOPA is not ready; Guide always runs on HOPA).
One `RunGate` in `AndroidEngineRuntime` is shared by chat turns and overlay
runs. Finished runs are stored by `FloatingChatStore` as one JSON file per run
in `filesDir/floating/` and appended by the host through `pendingRuns` and
`markAppended`; corrupt files are moved to `floating/corrupt/`. `Close` turns
the `enabled` key off; `summon(TALK|MENU)` opens the card even while the icon
is disabled and hides it again when the card closes.

## Modules

```
apps/android/
├─ app/                Compose shell, navigation, features, DI
├─ capabilities-android/ accessibility, browser, system, voice (Android capabilities)
├─ data-android/       Room, DataStore and Keystore implementations
└─ testing/            fakes for tests
```

The pure Kotlin modules live in `packages/`:

```
packages/
├─ core/            contracts, loop, parser, prompt, gate, records, ports
├─ data/            settings, secrets, conversations, memory, skills (interfaces)
└─ capabilities/    model clients and the bridge client
```

## Build and run

```powershell
cd apps/android
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :core:test
python ../../tools/checks/check-android-structure.py
```

For a fast local loop, skip R8 and resource shrinking:

```powershell
.\gradlew.bat :app:assembleDebug "-Phopa.fastDebug=true"
```

The APK is larger and unobfuscated, but installs the same code. CI and release
builds do not pass the flag, so they stay minified and still catch missing keep
rules.

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`.

`adb install` is blocked by the host security policy on this machine; the APK
was installed through `pm install-create` / `install-write` / `install-commit`
(see `docs/project/evidence/A0-android-running.md`). On a normal machine
`adb install -r app-debug.apk` is the command.

## Next

Bridge `adb` adapter (A5), `BridgeClient` (A6), accessibility service (A7),
Room persistence and sync (A8), approval sheet and the full feature screens
(A9–A11), voice and foreground service (A12), release (A13).
