# ScreenLens

Real-time on-screen OCR translation and AI answering for Android.

Point the phone at any app, long-press a floating bubble, and the foreign text on screen turns
into your language - and if it is a question, the configured AI answers it.

## What this app is, honestly

- **Android only.** iOS exposes no public API for continuous capture of other apps plus overlay
  drawing on top of them, so the core feature is impossible there.
- **No Google dependency at runtime.** No ML Kit, no Firebase, no Play Services. It must install
  and run on a Google-free Chinese ROM.
- **Offline-capable, online-smart.** Core OCR runs fully on device. Translation works offline
  once a model pack is downloaded, and gets much better when the user plugs in an
  OpenAI-compatible endpoint of their own.
- **Sideload only for now.** Accessibility + overlay + screen capture is a permission
  combination that stores review harshly. v1 targets personal use, not store readiness.

## Repository layout

    screenlens/
      app/src/main/kotlin/com/screenlens/
        MainActivity.kt                Compose entry point
        diagnostics/                   device audit (M0)
        ui/                            Compose screens
      docs/
        ARCHITECTURE.md                how the pieces fit (written as milestones land)
        DECISIONS.md                   dated record of every non-obvious choice
        DEVICE_NOTES.md                raw adb output per tested device
      tools/                           model conversion and packing scripts (M5)

Planned packages as milestones land: `capture/`, `service/`, `overlay/`, `ocr/`,
`translate/`, `data/`.

## Building

Requires JDK 17 and an Android SDK with platform 36.

    ./gradlew assembleDebug

The APK lands in `app/build/outputs/apk/debug/`.

> **Note for this development machine.** The DSH file sandbox blocks Gradle's cache directory
> and all outbound network, so builds must be run with full file access. See
> `docs/DECISIONS.md` D9.

## Device onboarding walkthrough (OriginOS / vivo / iQOO)

> **The reference device is a vivo iQOO Neo8 Pro running OriginOS 6 on Android 16 (API 36)** -
> not an OPPO ColorOS phone. See `docs/DEVICE_NOTES.md`. The steps below are written for
> OriginOS. Menu names on vivo ROMs are translated inconsistently, so treat the labels as
> approximate and verify on the device; the in-app onboarding wizard deep-links to the real
> pages and shows live status.

The app cannot grant these to itself. Work through them in order.

1. **Install the APK** and open the app once so Android registers it.

2. **Display over other apps** (SYSTEM_ALERT_WINDOW).
   Settings -> Apps -> ScreenLens -> *Display over other apps* -> allow.
   Without this no bubble and no result card can be drawn.

3. **Accessibility service** (BIND_ACCESSIBILITY_SERVICE).
   Settings -> Shortcuts & accessibility -> Accessibility -> Downloaded apps -> ScreenLens ->
   enable. On API 30+ this is what makes silent screenshots possible.
   Note the device is API 36, so the capture path is `AccessibilityService.takeScreenshot()`,
   which is rate limited by the system to roughly one call per 0.3 s.

4. **Notifications** (POST_NOTIFICATIONS, Android 13+).
   Required for the mandatory foreground-service notification. If denied, the real-time loop
   cannot legally run.

5. **Autostart and battery whitelist - the ROM-specific step, and the one people skip.**
   Settings -> Battery -> *Background power consumption management* -> ScreenLens -> allow, and
   Settings -> Apps & permissions -> *Permission manager* -> *Auto start* -> ScreenLens -> allow.
   OriginOS aggressively kills and freezes background processes (the ROM exposes
   `persist.vivo.support.freeze_fgapp=true` and a frozen-uid list), so without this the
   accessibility service will be killed silently and the bubble will simply stop responding.
   The app's diagnostics screen reports when its own accessibility service is dead.

6. **Screen capture consent** - only on API < 30, or when MediaProjection is selected manually.
   Android shows a system dialog per session; on API 34+ it must be re-granted for every new
   capture session.

### Known limitations

- **FLAG_SECURE screens return black frames.** Banking apps, payment flows and DRM video cannot
  be captured by any non-root app. The app detects the black frame and explains it rather than
  showing an empty result.
- **Accessibility screenshots are rate limited** to roughly one call per 0.3 s, so real-time
  mode is low-frequency change detection (1-2 FPS, hard ceiling 5), not live subtitling.
- **A true system-wide long-press is not achievable.** Accessibility long-click events only
  arrive from native views, so Canvas-, game- and Flutter-drawn UIs produce nothing. The
  draggable bubble is the supported trigger.
- **Offline translation is usable, not good.** Without Google's models, quality is visibly
  below the online engine. Every result is labelled with the engine that produced it.

## Privacy

- Screenshots are processed in memory and are never persisted, except in an explicit debug mode.
- Nothing leaves the device unless the online engine is selected and used.
- Auto-answer is a separate, off-by-default toggle with a first-run privacy notice.
- A single global kill switch stops capture, overlay and network immediately.

## Status

> **Read [docs/STATUS.md](docs/STATUS.md) for the honest account of what works, what was measured on
> hardware, what is untested and what was cut.** The short version: everything except the offline
> translation pipeline works and was verified on a real device.



- **M0 device audit: DONE.** Reference device measured as iQOO Neo8 Pro / OriginOS 6 /
  Android 16 / API 36 / arm64-v8a. Capture path decided: `AccessibilityService.takeScreenshot()`.
  Raw output in `docs/DEVICE_NOTES.md`.
- **M1 scaffold: DONE.** Kotlin + Compose project builds a debug APK that installs and runs.
- **M2 overlay + gesture: DONE.** Draggable trigger bubble in a `specialUse` foreground service,
  400 ms long-press with haptic feedback. Measured **80/80** long-presses across four third-party
  apps (Chrome, WeChat, Quark, Xiaohongshu) via `tools/m2_longpress_acceptance.ps1`; drag snaps to
  the nearest edge; touches outside the bubble reach the app underneath.
- **M3 capture: DONE.** `CaptureSource` abstraction with an accessibility implementation
  (`AccessibilityService.takeScreenshot`, API 30+) and an explicit not-implemented MediaProjection
  stub. Measured on device: full 1260 x 2800 frame downscaled to a **720 x 1600** result
  (1600 px long edge) in **127 ms**, source `accessibility`. The in-app thumbnail is visibly the
  live screen, satisfying M3's "not stale, not black" criterion.
- **M4 OCR: DONE.** ML Kit Text Recognition v2 (bundled Chinese model) behind an `OcrEngine`
  interface, returning text, axis-aligned boxes, confidence and detected script per block; bounding
  boxes are drawn over the captured frame in the app. Measured: Chinese screen **17 blocks, 301 ms**;
  English paragraph recognised verbatim, **10 blocks, 147 ms**; capture adds 80-124 ms.
- **M5 model packs (skeleton): DONE.** Versioned JSON catalog with a configurable base URL and
  per-file SHA-256, resumable download over HTTP `Range`, checksum verification, and on-disk
  activation state (`ABSENT` / `PARTIAL` / `COMPLETE`). Verified on device: a real 53 MB artifact
  resumed from 37,383,985 bytes and completed with a matching hash; a deliberately wrong declared
  hash was rejected and the corrupt file deleted. **The OPUS-MT conversion and ONNX inference are
  not built**, so translation remains online-only - see the gap list below.
- **M6 online translation: DONE.** OpenAI-compatible chat completions client with SSE streaming,
  a persistent LRU cache keyed by (normalised text, source, target, engine), and user-supplied base
  URL / key / model with presets. Measured against a real endpoint: **1306 ms**, **one** upstream
  request, 109 characters sent; the Chinese settings screen came back as correct English. The API key
  lives only in the device's private preferences and never enters this repository.
- **M7 auto-answer: DONE.** A second pass, gated by an off-by-default toggle behind a privacy
  notice, with a conservative question detector and a request gate (stable text, unique-hash dedupe,
  6 requests/minute). Verified on device: the gate refuses while disabled (`answer_requests: 0` with
  OCR text present); the detector scores a real multiple-choice question at confidence 1.0 and a
  plain statement at 0; and one live request returned **"A. Paris"** in 835 ms, rendered separately
  from translation and labelled AI-generated.
- **M8 trigger modes: DONE.** The user explicitly chooses between **self-directed** (the bubble;
  nothing happens until asked) and **real-time** (the app watches and translates what changes), with
  a first-enable warning about battery, heat and request volume. The loop is self-pacing, throttled
  and only recognises changed regions. Measured over 20 s windows: at a 2 fps target it delivers
  **1.93 useful recognitions/s**; at the brief's 5 fps ceiling it manages only **2.31/s**, because the
  system rate-limits accessibility screenshots and rejects about half the attempts.
- **In-place translation (brief 4.6): DONE.** With **"Replace the text on screen"** enabled, a
  long-press paints the translation over the original text: one non-touchable overlay window draws
  every patch, each filled with the colour sampled from the text it covers, with the font size
  binary-searched to fit. Verified on the real long-press path over a third-party screen - 14 patches,
  974 ms - and the overlay removes itself when the foreground app changes. Off by default, with the
  result card as the fallback. Some blocks leave a trailing word of the original visible; see
  DECISIONS D33 and docs/RESEARCH_NOTES.md.
- **Interface: redesigned.** A dark control surface with one cool accent reserved for "live", a home
  screen that answers only "is it ready and what do I press", and six secondary screens for everything
  that needs reading. The translation engine is chosen on the home screen, next to the button that uses
  it. See docs/FEATURES.md.
- **Offline translation: WORKS.** OPUS-MT runs on the device through ONNX Runtime, with a
  SentencePiece Unigram tokenizer written in Kotlin. Measured on hardware: 这是一个测试句子。 ->
  "It's a test sentence." in 84 ms, with no network at all. The pack is not yet hosted, so installing
  one is still a manual step. See DECISIONS D35.
- **M9: done.**

### Debug-only test hook

Because injected touch events do not activate this app's Compose buttons on the reference device
(see docs/DEVICE_NOTES.md), the debug build accepts an intent extra naming an action:

    adb shell am start -n com.screenlens/.MainActivity \
        --es screenlens_debug_action detect_text --es textB64 <base64 text>

It is guarded by `BuildConfig.DEBUG` at the call site, so a release build has no path to it, and
it performs nothing a user could not do from the UI. It exists to make verification possible, not
to add product behaviour.

### Known gaps carried into M4

These are written down rather than glossed, per the brief's honesty requirement:

- The persisted debug-frame PNG path has never executed: the "Save debug frames" switch cannot be
  toggled from the adb test harness (Compose's Switch is not exposed as `android.widget.Switch`
  to uiautomator). Needs a real tap, or a debug-only way to set it.
- `ImageOps.isBlankFrame` (the FLAG_SECURE detection) is written but never exercised against a
  real secure app.
- **Icons are misread as text** (back arrow → く, hamburger → 三, another icon → 白), which can flip
  a block's detected script. Mitigations identified but not yet applied - see DECISIONS D24.
- ML Kit's text recogniser reports **no per-block confidence**, so `OcrBlock.confidence` is always
  null from that engine. The field exists for engines that do report it.

See `docs/DEVICE_NOTES.md` for what has actually been verified on hardware versus what is only
believed to work, and `docs/DECISIONS.md` for the reasoning behind each choice.
