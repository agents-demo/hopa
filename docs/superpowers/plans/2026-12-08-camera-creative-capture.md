# HOPA Studio — camera capture and listing pipeline

> **For agentic workers:** work top to bottom. Phase 0 is a gate, not a warm-up: it decides whether the rest of this document gets built at all. Do not start Phase 2 before Phase 0 has numbers.

**Goal:** turn the phone into a small product studio — coached capture, a real matte, non-destructive recipes, batch sessions, and an agent that drafts the listing and stops at the publish button. Cleaning runs on the device; the only network step is the listing draft, and it asks first.

**Non-goals:** generative try-on, scene restyling, "show this in black", auto-publishing without confirmation. Those live in Slice B at the end and are gated on a product decision.

**Architecture:** one capability (`capabilities/creative`) with a staged pipeline behind ports — capture → analyze → matte → compose → recipe → export — and a thin shell in chat plus a **Camera studio** screen reachable from the Capabilities tab (not a Space: Spaces are generated mini-apps). Recipes are JSON, renders are cached, originals are never overwritten. The listing agent is a separate capability (`capabilities/listing`) that consumes a finished capture and the cloud model, never the pixels of the cleaning path.

**Tech stack:** Kotlin, CameraX, Compose, `androidx.exifinterface`, ML Kit Subject Segmentation, alpha matting (closed-form reference implementation in Kotlin or a small ONNX model via ONNX Runtime Mobile), WorkManager, MediaStore, Spaces templates, OpenCV-free geometry helpers.

**Related:** `CLAUDE.md` (golden rules), `docs/design/architecture/overview.md`, `docs/superpowers/plans/2026-12-08-camera-creative-capture.md` (earlier MVP shape, superseded by this file).

## Implementation status (2026-12-08)

The first vertical slice is **verified on a real phone** (Galaxy S24, `Pictures/HOPA`):

- `capabilities/creative/CreativeEngine.kt` — orient → colour → matte (ML Kit subject segmentation) → polish → plate → PNG.
- `PlateComposer` — white/paper/gradient/clear plate, margin, contact shadow.
- `ColourFix` — grey-world white balance and exposure, both clamped to ±8% / ±1 EV.
- `MattePolish` — trim to the subject, largest-component and feather helpers (the last two are not wired yet: on the first real shot they removed the subject, so they need a centrality heuristic before they ship).
- `FrameCoach` + `IntRect` — blur/exposure/fill/clutter scoring and one hint (maths only, not wired to a camera yet).
- `Recipe` + `RecipeCodec` — versioned JSON recipes, source hash, export spec.
- `AlphaMask` — trimap, largest-component cleanup, feather, erode/dilate, with host tests.
- `CameraStudioActivity` - the separate screen, entry from the chat top bar next to Spaces and **only on an empty chat**, camera permission handled, Save to `Pictures/HOPA`, Share through the system sheet, dark studio look with visual swatches and hold-to-compare.
- Host tests: coaching maths, recipe codec, alpha operations — green.

What the first device run showed: the model downloads on first use (the error is surfaced as "Waiting for the subject segmentation optional module to be downloaded"), the second attempt produced a clean cut-out on white with a contact shadow, and Save wrote a 659 KB PNG. The shadow is still a plain ellipse and the debis clean-up is off; both are Phase 2/3 work.

Still missing: Phase 0 measurements, camera coaching UI, manual brush, batch queue, listing agent, CI golden set.

## Global constraints

- **Cleaning is offline.** No pixel leaves the phone in Phases 1–6. The UI may say "runs on this phone" and must stay true.
- **The listing draft is the exception**, and it is opt-in per session: a consent screen lists exactly what is uploaded (the clean render + the typed facts), with the provider named.
- `capabilities/*` import **`core` only**; `core` stays UI-free and host-testable.
- Every device action goes through **`ActionExecutor`**. Publishing a listing is a consequence action: it is classified conservatively and always asks.
- The payment gate is untouched.
- Originals are **immutable**; every render is reproducible from `original` + `recipe`.
- Output cap: 2048 px long edge by default, 3000 px for marketplaces that demand it; PNG for transparency, JPEG q=90 otherwise.
- Third-party code, models and fonts get a **NOTICE** entry and a license check before merge.
- Accessibility: every control labelled, the editor usable with a screen reader, colour never the only signal.
- Performance budget: a 12 MP capture cleaned in **≤ 1.5 s** on a 2023 mid-range phone, peak memory **≤ 300 MB**, and the editor must not drop below 30 fps while brushing.

## Review focus

- **Edge quality on hair, straps, glass and reflective labels** — the reason this is not a one-week feature.
- **Shadows** — a cut-out with no contact shadow reads as a sticker; a fake blur reads as cheap. The shadow has to sit under the object, not around it.
- **Colour** — cream stays cream, black keeps detail, white keeps the texture of the fabric.
- **Determinism** — same original + same recipe must produce a byte-identical render on the same device and a perceptually identical one across devices.
- **Batch ergonomics** — 10 items in one sitting without the app becoming a spreadsheet.
- **The consent screen for the listing draft** — a person must be able to say "no" and keep the clean photos.

---

# Phase 0 — Prove the quality (gate, ~2 weeks)

Nothing else starts until this produces numbers. The risk is not effort, it is whether the matte and the capture are good enough to be worth a product.

### Task 0.1 — The object set

**Files:** `tools/creative/set/` (photos + `manifest.json`), `tools/creative/set/README.md`

- [ ] Photograph **30 real objects**: 3 glass/reflective, 3 black-on-dark, 3 white, 3 with hair/fur, 3 with fine straps/cables, 3 metal, 3 textile, 3 paper/documents, 3 miscellaneous, 3 "hard and ugly on purpose".
- [ ] Each object in **3 conditions**: good daylight, indoor lamp with hard shadow, cluttered background.
- [ ] Store originals (JPEG, unedited), a license note (own photos), and an expected-style hint in `manifest.json`.
- [ ] Commit only what is needed for tests; keep the full set out of git if it exceeds 20 MB, with a download script instead.

**Done when:** 270 photos exist locally, 30 in the fixture set, and the manifest lists them.

### Task 0.2 — Baseline pipeline

**Files:** throwaway script under `tools/creative/`, no app code yet.

- [ ] Run the set through: ML Kit subject segmentation → largest component → feather 1 px → white plate.
- [ ] Produce a contact sheet per object (original / matte / composite) as PNG.
- [ ] Score each composite: `halo` (mean edge fringe), `holes` (interior alpha gaps), `cut` (missing parts), and a human 1–5 rating.
- [ ] Record the numbers in `tools/creative/set/results.md`.

**Done when:** the table exists and the three worst classes are named.

### Task 0.3 — Gate decision

- [ ] If median human rating **≥ 3.5** and halo on the worst class is acceptable, continue with this plan.
- [ ] If not, stop and re-scope: either invest in capture coaching first (Phase 1) or in a learned matting model (Task 2.3), and re-run the baseline before touching UI.
- [ ] Write the decision and the numbers into this file under "Gate result".

**Gate result:** _not yet run_

---

# Phase 1 — Capture coaching (~1.5 weeks)

### Task 1.1 — Camera session

**Files:** `capabilities/creative/src/main/kotlin/.../capture/*`

- [ ] CameraX preview + capture, `ImageCapture` with a 3-shot burst.
- [ ] Tap to focus/exposure, pinch to zoom, torch toggle with a hint when EV is low.
- [ ] Write into `captures/<id>/original-<n>.jpg` with a `session.json` (timestamp, lens, exposure, focus distance if available).

### Task 1.2 — Live coaching

**Files:** same package, `analyze/*`

- [ ] Blur score (variance of Laplacian on a downscaled luma plane) → "hold still".
- [ ] Exposure histogram → "too dark" / "blown highlights".
- [ ] Subject bounding box fill ratio → "step closer" / "step back".
- [ ] Background clutter score (edge density outside the subject box) → "move to a plain surface".
- [ ] Framing overlay with a safe margin; warn when the subject touches the frame edge.
- [ ] All thresholds in one `CoachingThresholds` object, unit-tested on synthetic frames.

### Task 1.3 — Best frame

- [ ] Score the burst on sharpness + exposure + fill; keep the best, delete the rest after the pick.
- [ ] Unit test the scorer on a synthetic burst (sharp/dark/blurred).

**Done when:** a person can shoot 10 objects with hints and the picked frame is never the blurred one.

---

# Phase 2 — The matte (~2 weeks)

### Task 2.1 — Ports and trimap

**Files:** `capabilities/creative/.../matte/*`, contract in `core`

- [ ] `MattePort` in `core` with `suspend fun matte(source: Bitmap, hint: MatteHint?): Bitmap`.
- [ ] Trimap generation from the ML mask: erode/dilate with configurable radii, keep the largest component, drop islands < 0.1% area.
- [ ] Unit tests on synthetic masks: erosion/dilation sizes, island removal, border handling.

### Task 2.2 — ML baseline behind the port

- [ ] ML Kit Subject Segmentation adapter; model download handled with a progress state and an offline fallback.
- [ ] Fallback matte (luminance + edge) used only when the model is unavailable, always reported in the recipe as `"matte": "fallback"`.

### Task 2.3 — Alpha matting

- [ ] Closed-form matting (the Levin reference algorithm) on the trimap band, or a small learned matting model via ONNX Runtime Mobile if Phase 0 shows closed-form is not enough on hair.
- [ ] Run on the band only: cap the working resolution to 1024 px for the band, upscale the alpha.
- [ ] Golden tests: hair fixture, glass fixture, cable fixture, compared with a tolerance.
- [ ] Performance test: band matting under 400 ms on the device matrix.

### Task 2.4 — Manual correction

- [ ] Brush with add/remove, size slider, 100-step undo/redo.
- [ ] Recompute only the touched tiles (dirty-rect matting), not the whole image.
- [ ] The correction is stored in the recipe as a list of strokes (points + radius + mode), not as a bitmap.

**Done when:** the three worst Phase-0 objects can be corrected by hand in under 20 seconds each.

---

# Phase 3 — Recipes and colour (~1.5 weeks)

### Task 3.1 — Recipe format

**Files:** `core/.../creative/CreativeRecipe.kt`, JSON via kotlinx.serialization

- [ ] `Recipe(version, sourceHash, crop, style, matteMode, strokes, shadow, background, export)`.
- [ ] Versioned: an old recipe must render on a new app version or fail loudly, never silently.
- [ ] Round-trip test: recipe → JSON → recipe equals the original.
- [ ] Migration test: a v1 recipe fixture renders after the format grows.

### Task 3.2 — Compose

- [ ] Work in linear light: sRGB → linear → composite → sRGB, tested with a 5-stop grey ramp.
- [ ] Contact shadow: a blurred, offset silhouette under the object, strength tied to the object's average luma.
- [ ] Background presets: pure white (255), warm paper, soft vertical gradient, transparent.
- [ ] 1 px inner rim to avoid a cut-out seam; verified at 400%.

### Task 3.3 — Colour correction

- [ ] Grey-world white balance clamped to ±8%, exposure correction clamped to ±1 EV.
- [ ] Optional "true colour" toggle that disables both, since sellers sometimes want the honest photo.
- [ ] Golden test: a cream garment stays cream, a black garment keeps fold detail.

### Task 3.4 — Marketplace presets

- [ ] Presets with size and background rules: `general-2048`, `etsy-2000`, `depop-1080x1350`, `vinted-1080`, `ebay-1600`, `amazon-white` (255 background, no shadow).
- [ ] Each preset is data, not code; a test asserts the output dimensions and corner pixel values.

**Done when:** the same original renders identically twice, and each preset passes its dimension/background test.

---

# Phase 4 — Batch (~1 week)

### Task 4.1 — Session model

- [ ] A session = N items, each with 1–4 photos and one recipe.
- [ ] Item list with thumbnails, per-item progress, "apply style to all".
- [ ] Reorder and delete without touching originals.

### Task 4.2 — Queue

- [ ] WorkManager `OneTimeWorkRequest` per item, unique name, `ExistingWorkPolicy.KEEP`.
- [ ] Progress reported through WorkManager progress data, surfaced in the item row and in a notification.
- [ ] Cancel one / cancel all, with the temp files removed.
- [ ] Survives process death: reopening the app resumes the queue.

### Task 4.3 — Export

- [ ] Naming: `session/01-jacket-front.png`, zero-padded, slugged.
- [ ] Export to `Pictures/HOPA/<session>` via MediaStore, plus a zip for sharing.
- [ ] A manifest `session.json` inside the folder with recipe and source hash per file.

**Done when:** 10 items, 3 photos each, 30 renders, survive a mid-run app kill and finish after relaunch.

---

# Phase 5 — The listing agent (~2 weeks)

> First network step in the product. It is opt-in per session and it uploads the **clean render**, not the original.

### Task 5.1 — Consent

- [ ] A screen before the first draft: what is sent (clean render + typed facts), to which provider, for what, and what is kept.
- [ ] "Keep it local" leaves the photos and skips the drafts.
- [ ] Store the decision per session, not globally; changing provider asks again.

### Task 5.2 — Facts

- [ ] `capabilities/listing` reads the clean render + typed facts (brand, size, condition, price hint).
- [ ] Vision call through the existing model client with a strict JSON schema: title, description, category, attributes, defects.
- [ ] Validation: length per marketplace, banned words, no invented measurements.
- [ ] Failure is honest: "Couldn't read this photo" and the clean images stay.

### Task 5.3 — Marketplace rules

- [ ] A data file per marketplace: title length, description limit, required fields, photo count, forbidden claims.
- [ ] A linter that reports every violation per marketplace; no silent truncation.

### Task 5.4 — Fill the form

- [ ] Accessibility actions to open the marketplace app and fill a draft.
- [ ] Stop at the publish button; screenshot the filled form for the person to review.
- [ ] Publish is an `ActionExecutor` action classified as a consequence: explicit confirmation, recorded, never bypassed.
- [ ] A dry-run mode that fills nothing, for testing on a real device without risking a live listing.

**Done when:** one item goes from 4 photos to a filled, unpublished draft in a real marketplace app, and the publish button is the only thing left to press.

---

# Phase 6 — The shells (~1.5 weeks)

Built last, on top of a pipeline that already works.

### Task 6.1 — Chat

- [ ] `Clean up` chip on an image attachment.
- [ ] Style sheet: 3 presets + `More`, with the marketplace preset list behind `More`.
- [ ] Progress with real cancel; result card with before/after, `Save`, `Share`, `Again`, `Open Studio`.
- [ ] Failure card: a sentence, the original untouched, `Try again`.

### Task 6.2 — Camera studio screen

- [ ] Entry in the **Capabilities** tab: `Camera studio — Product shots, scans, collages`.
- [ ] Screen: camera, last capture, style row, `Create`.
- [ ] Editor screen: crop, brush, shadow toggle, background, zoom to 400%.
- [ ] Batch list screen.
- [ ] Empty state that explains the flow in one sentence.
- [ ] Optionally a `Product shot` item in the composer's `+` sheet, next to Photo / Camera / File.

### Task 6.3 — Overlay (optional, after 6.1)

- [ ] If the floating assistant is open on a product screen, offer "Photo of this?" — never automatic.

---

# Phase 7 — Quality infrastructure (~1.5 weeks)

### Task 7.1 — Golden set in CI

- [ ] 30 fixtures (small, downscaled to 512 px) committed, with expected composites.
- [ ] Perceptual comparison (SSIM ≥ 0.99 on the same device class, LPIPS threshold across devices).
- [ ] The suite fails on a matte regression, not on a font change.

### Task 7.2 — Device matrix

- [ ] A 2022 mid-range phone, the current flagship, and a 2-in-1 tablet.
- [ ] Performance test: 12 MP → clean ≤ 1.5 s, memory ≤ 300 MB, no jank in the editor.
- [ ] A low-storage check: 50 captures with 200 MB free.

### Task 7.3 — Telemetry that respects privacy

- [ ] Local counters only: styles used, average time, failure kinds. No pixels, no filenames.
- [ ] A debug screen to export the counters as JSON for a bug report.

---

# Phase 8 — Docs, notices, release (~0.5 week)

- [ ] `docs/design/architecture/overview.md`: capability, storage layout, offline promise, consent point.
- [ ] `docs/design/product/creative-capture.md`: what it is, what it is not, screenshots.
- [ ] `NOTICE`: ML Kit, matting model, any ONNX model weights.
- [ ] `CHANGELOG.md` entry.
- [ ] `.github/workflows/ci.yml`: `:capabilities:creative:testDebugUnitTest`, golden suite, ktlint for the new modules.
- [ ] Delete `tools/creative/` scratch scripts or move them under `tools/creative/bench/` with a README.

---

# Slice B — generative try-on (gated, separate decision)

Not part of the ~10 weeks above. Do not start without a written decision record.

```
DeepSeek vision (уже есть ключ)  →  описывает вещь, пишет промпт   (дёшево)
        ↓
image-edit провайдер (отдельный ключ, платно за кадр)  →  картинка
```

- [ ] `docs/design/decisions/00XX-image-edit-provider.md`: provider, price per image, retention, what the UI says, how a refusal degrades to the offline styles.
- [ ] Consent before the first upload, showing the exact payload preview and **both** recipients (DeepSeek for the prompt, the image provider for the pixels).
- [ ] `ModelClient.edit(image, prompt)` behind a provider port; the key stored like the text key.
- [ ] Try-on flow: capture → "Preview on this photo" → max 2 variants → `Keep` / `Discard`.
- [ ] Cost guard: one request per tap, no retries, separate counter from the text budget.
- [ ] Honest failure: "Couldn't generate a preview", offline styles still offered.
- [ ] If the generated image is used for a live listing, it goes through the same publish gate.

---

# Effort

| Phase | Weeks |
|---|---|
| 0 — quality gate | 2 |
| 1 — capture coaching | 1.5 |
| 2 — matte + manual | 2 |
| 3 — recipes + colour | 1.5 |
| 4 — batch | 1 |
| 5 — listing agent | 2 |
| 6 — shells | 1.5 |
| 7 — quality infra | 1.5 |
| 8 — docs/release | 0.5 |
| **Total** | **~13.5** |

The earlier estimate of 9–10 weeks assumed Phases 1, 4 and 7 partly overlap. Treat 13–14 as the honest number with one engineer and no surprises.

# Definition of done

- A person shoots 10 objects with coaching, gets 10 clean sets in a folder, and drafts 10 listings.
- Every clean render is reproducible from `original` + `recipe` on any device.
- The three worst Phase-0 classes are at least "acceptable" by hand and by the golden set.
- Nothing uploads without an explicit, per-session consent showing exactly what is sent.
- Publishing stops at a confirmation; the payment gate is untouched.
- Golden suite runs in CI and fails on a matte regression.

# Risks

| Risk | Mitigation |
|---|---|
| Matte is not good enough on hair/glass | Phase 0 gate; closed-form vs learned matting decided by numbers |
| Capture coaching annoys more than helps | Thresholds from the real set; hints are one line, dismissible |
| Recipes drift between versions | Versioned JSON + migration fixtures in CI |
| Batch drains the battery | WorkManager with a charging preference for exports, progress visible, cancel all |
| Vision upload scares people away | Per-session consent, "keep it local" first-class, provider named |
| Marketplace rules change | Rules as data, linter tests, no silent truncation |
| Autofill breaks on an app update | Dry-run mode + a device test per marketplace per release |
