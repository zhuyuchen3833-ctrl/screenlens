# Prior art survey for in-place translation

Before building the in-place renderer, comparable open-source projects were surveyed so that
problems with known answers would not be re-solved from scratch. This note records what was found and
what was adopted.

**No third-party code was copied.** The findings below are design ideas; everything in `overlay/` was
written from scratch. Raw downloads of another project's README and file tree were used during the
survey and then deleted rather than committed, because they are not ours to redistribute.

## Projects found

| Stars | Project | Language | Last push | Notes |
|---|---|---|---|---|
| 855 | ciddwd/overlay-translator (Apache-2.0) | Kotlin | 2026-09-13 | Closest match: no-root, capture to on-device or cloud OCR to LLM or machine translation to overlay rendering. 1080 files, 51 of them under its `overlay` package |
| 19 | liuqiaokun/ai-screen-translator | - | 2026-02-22 | AI screen translation with overlay output |
| 8 | PaoloESAN/LN-Translator-Mobile | Kotlin | 2026-08-14 | Light-novel translation via Gemini, overlay output |
| 4 | LinYiXin123/taotao-screen-translator | Kotlin | 2026-04-27 | Accessibility text extraction plus OCR |
| 2 | ChiuKuanHsun/Mangayaku | Kotlin | 2026-07-26 | Manga translation **in place**, with bubble detection |

## What the closest project does that is worth knowing

**1. Background handling is three-tiered, not one-tiered.**

- preferred: a **bitmap patch** - the original region is repaired and an image composited over it;
- fallback: **erase** - fill the region with a sampled colour;
- last resort: **no erase at all** - draw outlined text straight over the original.

The last tier is the interesting one: the outline colour is chosen by maximising contrast against the
sampled foreground, so on a photographic or gradient background outlined text reads better than a
patch that cannot be made to match. This implementation currently does the middle tier only.

**2. Rotate the view, not the rectangles.** Their geometry helper anchors a rotation pivot to the
matching capture corner and exposes a transform that converts capture-space rectangles back into view
space, undoing the view's own turn. The consequence worth taking is that the overlay view is sized to
the captured region and positioned at its origin, which makes capture-to-view an identity mapping.

**3. Estimate the original text size before fitting the translation.** Their estimator derives a
maximum text size from the source box - median glyph height, or area-per-glyph capped by the box's
minor axis - then binary-searches for the largest size that still fits, mirroring the framework's own
TextView auto-size. This implementation follows the same two steps.

**4. Track per-block render state explicitly.** A block can be "translated but has no background patch
yet", and their fallback policy computes exactly that set, so nothing is silently left half drawn.

## Product ideas noted, not built

- **"Translate when the screen stops changing"** as the default real-time trigger instead of a fixed
  interval. This is a better answer than a rate cap to the problem M8 hit: a static screen then
  generates no requests at all.
- **Trigger from the system text-selection menu**, which sidesteps the floating bubble entirely.
- **Volume-key chord** as a trigger, so a game is not obscured.
- **A translation memory with per-app glossaries**, so names and terminology stay consistent and
  repeated sentences reuse earlier translations.
- Dedicated vertical and RTL text drawing.

## What this project adopted

| Adopted | Where |
|---|---|
| Binary search for the fitting font size | `overlay/InPlaceView.kt` |
| Estimate the original size from the source box first | `OverlayService.renderInPlace` |
| One overlay window drawing every patch | `overlay/InPlaceOverlay.kt` |
| Sampled background colour per patch | `overlay/PatchColorSampler.kt` |
| Explicit per-block skip reasons | the `inplace_*` lines in the event log |

| Not adopted yet | Why |
|---|---|
| Bitmap patch / background repair | by far the heaviest part of their implementation, and the erase tier covers ordinary interfaces |
| Outlined-text tier | unnecessary until the erase tier visibly fails on photographic backgrounds |
| View rotation | the reference device is used in portrait; rotation adds a class of bug for no present benefit |
