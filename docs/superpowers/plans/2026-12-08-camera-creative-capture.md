# Camera Creative Capture — Implementation Plan

> **For agentic workers:** work top to bottom, one checkbox at a time. Every step that changes behaviour ends with a host test or a device check; do not mark a box done on "it compiles".

**Goal:** point the phone at an object and get back a **better-looking, usable image** — a clean product shot, a straightened scan, a collage — produced **on the device**, with no photo leaving the phone.

**Non-goals (this plan):** generative try-on ("show this jacket in black"), background *replacement* with invented scenes, and any hosted image model. Those are Slice B at the end of this document and are gated on a product decision about uploading photos.

**Architecture:** a new `capabilities/creative` HAR that owns the pixel work behind a small `core` contract, registered actions executed through `ActionExecutor`, and one chat-level entry point ("Clean up") on an image attachment. The result is written to app storage, previewed in chat, and can be saved to the gallery or shared. No new networking.

**Tech stack:** Kotlin, Compose, `androidx.exifinterface`, ML Kit Subject Segmentation (behind an interface, with a fake for tests), `Canvas`/`Bitmap` compositing, Spaces templates for the Studio.

**Spec:** this file. Related: `docs/design/architecture/overview.md` (module boundaries), `CLAUDE.md` (golden rules).

## Global constraints

- **Nothing is uploaded.** The pipeline is offline; the UI says "runs on this phone" and that must stay true.
- `capabilities/creative` imports **`core` only** — never a sibling capability, never `feature/*`.
- `core` stays UI-free and host-testable; all pure logic (geometry, colour, naming) lives there or in a testable object inside the capability.
- Every user-visible device action goes through **`ActionExecutor`**; the image job is classified **not payment**, but exporting to another app is an action with a consequence and must ask.
- The payment gate is not touched by this feature in any way.
- Third-party assets/dependencies get a **NOTICE** entry and a license check before merge.
- Output size cap: 2048 px on the long edge, ≤ 3 MB PNG (or JPEG q=90 for photos).
- Accessibility: every control has a label; the result card is reachable by screen reader.

## Review focus

- **Matte quality on hair, straps and glass.** A product shot with a halo is worse than no feature. Cut-outs must be reviewed on 3 real objects: a bottle with reflections, a dark cable on a dark table, a person's shoulder.
- **Edges at export.** The composed image is checked at 100% zoom for a 1 px seam where matte meets background.
- **Colour.** White balance and exposure correction must not turn a warm cream product grey; compare before/after side by side.
- **Privacy copy.** No screen may imply upload; the consent screen only exists in Slice B.
- **Storage.** A burst of 20 captures leaves no orphan files in cache; the cap is enforced and old scratch files are pruned.
- **Small screens.** The studio sheet must be usable at 360 dp width with the keyboard closed.

---

## Task 1 — Contract in `core` (0.5 day)

**Files:** `core/src/main/kotlin/com/hopa/core/creative/Creative*.kt`, `core/src/test/kotlin/com/hopa/core/creative/*`

- [ ] Define `CreativeJob(id, source: CreativeSource, style: CreativeStyle, options: CreativeOptions)`.
- [ ] Define `CreativeStyle` enum: `PRODUCT_WHITE`, `PRODUCT_GRADIENT`, `TRANSPARENT`, `SCAN_BW`, `SCAN_COLOR`.
- [ ] Define `CreativeResult(captureId, path, width, height, style, note)`.
- [ ] Define `CreativeCapability { suspend fun clean(job: CreativeJob): Result<CreativeResult> }` — the only port the UI sees.
- [ ] Define `MattePort { suspend fun cutout(source: Bitmap): Bitmap }` so the ML implementation is replaceable and tests use a fake.
- [ ] Unit-test `CreativeStyle` naming/export defaults (extension, mime, quality) — pure functions only.
- [ ] `./gradlew :core:test :core:check` green.

**Done when:** `core` compiles on the host, tests cover naming/export defaults, no Android imports in the new files.

## Task 2 — `capabilities/creative` module (0.5 day)

**Files:** `apps/android/capabilities/creative/**`, `apps/android/settings.gradle.kts`, `apps/android/build-profile.json5` if required by the structure check, `apps/android/feature/execution` action descriptors if the executor lives there.

- [ ] Create the HAR module with `namespace = com.hopa.capabilities.creative`, minSdk 30.
- [ ] Wire the module into `settings.gradle.kts` and the app's dependencies; run `tools/checks/check-android-structure.py`.
- [ ] Implement `CreativeCapture : CreativeCapability` with a `MattePort` constructor argument (default = ML implementation).
- [ ] Register actions with `ToolRegistry` / `ActionExecutor`: `creative.clean` (user-initiated, not payment), `creative.export` (asks before leaving the app).
- [ ] Classify both in `ApprovalPolicy`; confirm `isPayment = false` and that no existing classification changed.
- [ ] Host test: a fake `MattePort` returns a solid mask; the job writes a 512×512 PNG into a temp dir and returns its path.

**Done when:** structure check 0 problems, `:capabilities:creative:testDebugUnitTest` green, executor routes the action with no direct capability call from UI.

## Task 3 — Pixel pipeline (1.5 days)

**Files:** `capabilities/creative/src/main/kotlin/.../pipeline/*.kt`, tests beside them.

- [ ] `loadOriented(uri)`: decode with `ImageDecoder`/`BitmapFactory`, apply EXIF rotation, downscale to the 2048 cap.
- [ ] `MattePort` implementation on ML Kit Subject Segmentation; if the model is unavailable, fall back to a luminance/edge matte and record `note = "fallback matte"`.
- [ ] `refineMatte(mask)`: feather 1–2 px, remove islands smaller than 0.1% of area, keep the largest component.
- [ ] `compose(foreground, style)`: white plate, vertical gradient plate, transparent, or scan background; 1 px inner shadow under the object.
- [ ] `exposureAndWhiteBalance(bitmap)`: grey-world estimate clamped to ±8%, gamma-corrected so cream stays cream.
- [ ] `scanDeskew(bitmap)`: detect the dominant quad, perspective-correct, then binarise (`SCAN_BW`) or keep colour (`SCAN_COLOR`).
- [ ] `export(bitmap, style)`: PNG for transparent, JPEG q=90 otherwise; write through a temp file then rename (no half-written files).
- [ ] Unit tests for the pure parts: matte feathering on a synthetic 10×10 mask, island removal, white-balance clamp, gradient stop positions, file naming.
- [ ] Golden-image test: a 64×64 synthetic "object on noise" through the whole pipeline, compared against a committed fixture with a 2% pixel tolerance.

**Done when:** golden test passes on CI, and manual runs on 3 real photos produce no halo at 100% zoom.

## Task 4 — Chat entry point (1 day)

**Files:** `apps/android/feature/chat/**`, `apps/android/app/src/main/kotlin/com/hopa/app/feature/chat/*`, `capabilities/chat` action wiring as needed.

- [ ] When `state.attachment` is an image, show a **"Clean up"** chip next to the attachment strip.
- [ ] Tapping it opens a small sheet: style (`Product · white`, `Product · gradient`, `Transparent`, `Scan`) + a primary button; no style is preselected for scans vs products — pick by mime/aspect.
- [ ] Progress state on the chip ("Cleaning…") with a cancel that actually cancels the coroutine.
- [ ] On success, append a **result card** to the conversation: before/after thumbnail, "Saved to HOPA", actions `Save`, `Share`, `Clean again`.
- [ ] On failure, a plain sentence in the card, never a stack trace; the original attachment stays.
- [ ] The output path goes through the same `Attachment` rules (size/type) so nothing downstream breaks.
- [ ] Screenshot test for the new card (Roborazzi) with a fixture image.

**Done when:** a photo attached in chat can be cleaned and the card appears; cancel leaves no file.

## Task 5 — Save and share (0.5 day)

**Files:** `capabilities/creative`, `app/src/main/AndroidManifest.xml`, `res/xml/file_paths.xml`.

- [ ] `save`: write to `Pictures/HOPA` via MediaStore (`RELATIVE_PATH`), show a snackbar "Saved to Pictures/HOPA".
- [ ] `share`: FileProvider URI + `ACTION_SEND` with `image/png|jpeg`; the existing share sheet handles the rest.
- [ ] Both go through `ActionExecutor`; `share` shows the standard chooser and records the action.
- [ ] Test on a device that the file survives a reboot and is visible in the gallery.
- [ ] Cleanup: scratch files older than 24 h in `cache/creative` are deleted on app start.

**Done when:** saved images appear in the gallery, shared images open in another app, and cache stays under 50 MB after 20 captures.

## Task 6 — Studio in Spaces (1.5 days)

**Files:** `apps/android/feature/spaces/**`, `apps/android/core/catalog` templates if a template entry is needed.

- [ ] New tool template **"Product shot"** in the Spaces template list (the same gate as other tools applies).
- [ ] Studio screen: camera button, last capture thumbnail, style row, `Create` — no chat, no prompt typing.
- [ ] Capture reuses the existing `TakePicture` + FileProvider plumbing from the composer.
- [ ] Result screen: full-bleed preview, `Save`, `Share`, `Another`.
- [ ] Multi-photo: accept 2–4 images from `SEND_MULTIPLE` and compose a simple grid collage (no ML) with a chosen background.
- [ ] Screenshot test for the studio empty state and the result screen.

**Done when:** the Studio can be opened from Spaces, capture→clean→save works end to end, and the multi-photo path produces a collage from 3 files.

## Task 7 — Docs, notices, CI (0.5 day)

- [ ] `docs/design/architecture/overview.md`: new capability, permissions (camera already present), storage, "nothing uploaded".
- [ ] `NOTICE`: ML Kit Subject Segmentation license line.
- [ ] `CHANGELOG.md` "Unreleased — app" entry.
- [ ] `.github/workflows/ci.yml`: add `:capabilities:creative:testDebugUnitTest :capabilities:creative:ktlintCheck` if the module is not covered by an aggregate task.
- [ ] `docs/design/product/creative-capture.md`: short user-facing description + screenshots.

**Done when:** CI builds the new module and the docs mention it; no NOTICE gaps.

## Task 8 — Device verification (0.5 day)

- [ ] Bottle with reflections → white plate, no halo, label legible at 100%.
- [ ] Dark cable on dark table → matte holds, no grey fringe.
- [ ] Person's shoulder → hair edge acceptable, no "cut-out sticker" look.
- [ ] Receipt → `SCAN_BW` deskewed and readable.
- [ ] 3-photo collage from the gallery's multi-share.
- [ ] Save → gallery visible; Share → opens in Photos and in a messaging app.
- [ ] Airplane mode: every style still works (proves offline).
- [ ] 20 captures in a row: no orphan files, no OOM on a mid-range phone.

**Done when:** all boxes above are checked on a real device, with screenshots in the PR.

---

## Slice B — generative try-on (NOT approved; decision first)

Do not start until there is a written decision record, because it changes the product's privacy promise.

- [ ] `docs/design/decisions/00XX-image-edit-provider.md`: which provider, what leaves the device, retention, cost per image, what the UI says.
- [ ] Add `ModelClient.edit(image, prompt): ImageResult` behind a provider that stores its own key in secure storage, like the text key.
- [ ] Consent screen shown **before the first upload**, with a preview of exactly what will be sent; a refusal keeps the offline styles available.
- [ ] Try-on flow: capture → "Preview on this photo" → generated variants (max 2 per request) → `Keep`/`Discard`.
- [ ] Cost guard: one request per tap, no retry loops, and the daily budget from the text model is **not** reused (separate counter).
- [ ] Failure is honest: "Couldn't generate a preview" with the offline styles still offered.
- [ ] If the result is used to list an item for sale, the flow goes through the normal action classification; no new bypass.

## Definition of done (Slice A)

- `creative.clean` is reachable from chat and from the Studio.
- Every style works with the network off.
- Nothing is uploaded; no new permission beyond the existing camera.
- Tests: pure logic + golden image + one screenshot per new screen.
- Docs and NOTICE updated; CI green.
- A person can go from "photo on the phone" to "clean product shot in the gallery" in under 30 seconds.

## Risks

| Risk | Mitigation |
|---|---|
| ML Kit model download fails or is unavailable | `MattePort` fallback + `note` surfaced in the card |
| Halos on hair/glass | Refine step + the three-device-object review in Task 8 |
| APK growth | Measure before/after; the segmentation model is the only large addition |
| White balance destroys product colour | Clamp to ±8%, golden test on a cream object |
| Users expect try-on and get only cleaning | Copy says "clean up", not "try on"; try-on lives behind Slice B |
| Storage creep | Cache prune on start + MediaStore for the real save |
