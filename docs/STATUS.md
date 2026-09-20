# ScreenLens - honest status report

Written at the end of the M0-M9 build. Every claim below is either backed by a measurement recorded
in `docs/DECISIONS.md` / `docs/DEVICE_NOTES.md`, or explicitly marked as unverified.

## Reference device

| | |
|---|---|
| Device | vivo iQOO Neo8 Pro (V2302A / PD2302) |
| ROM | OriginOS 6, Android 16, **API 36** |
| CPU | arm64-v8a, MediaTek MT6985 |
| Screen | 1260 x 2800 @ 560 dpi |
| Google services | **present and running** (Play Services 26.33.32, Play Store 40.1.20) |

Two facts here contradict the brief: the device is a **vivo/OriginOS** phone, not an OPPO/ColorOS
one ("Orange 6" meant OriginOS 6), and it **does have Google Play Services**, which the brief states
as a premise for hard constraint 2.

## What was built, and what was actually verified

| Milestone | State | Evidence on hardware |
|---|---|---|
| M0 device audit | done | Raw `getprop` output in DEVICE_NOTES; capture path decided from the measured API level |
| M1 scaffold | done | Kotlin + Compose app builds, installs, runs |
| M2 overlay + gesture | done | **80/80** long-presses across Chrome, WeChat, Quark, Xiaohongshu; drag snaps to the edge; taps outside the bubble reach the app underneath |
| M3 capture | done | 1260x2800 captured and downscaled to a 1600 px long edge; **80-254 ms**; the thumbnail is visibly the live screen |
| M4 OCR | done | Chinese screen **17 blocks in 301 ms**; an English paragraph returned **verbatim** in 147 ms; boxes drawn over the frame |
| M5 offline packs | done (machinery) | A real 53 MB artifact **resumed from 37,383,985 bytes** and verified; a deliberately wrong hash was **rejected and the file deleted** |
| M6 online translation | done | **1306 ms**, **one** upstream request, 109 characters sent; the Chinese screen came back as correct English |
| M7 auto-answer | done | Gate refuses while off (0 requests); detector scores 1.0 on a real multiple-choice question and 0.0 on a statement; one live request returned **"A. Paris"** in 835 ms |
| M8 trigger modes | done | User-selectable manual/real-time; at a 2 fps target **1.93 useful recognitions/s**, at the 5 fps ceiling **2.31/s** |
| M9 polish | done | Card-based UI, full Simplified Chinese translation, history with online/local badges, signed release APK |

## What is NOT done - read this part

**Offline translation does not exist.** This is the single largest gap. The pack catalogue, resumable
download and checksum verification all work and are verified, but **ONNX inference and SentencePiece
tokenisation are not implemented**, and the OPUS-MT packs cannot be produced without a Python
toolchain that this machine does not have. **Translation is therefore online-only, which does not
satisfy the brief's hard constraint 3.** This was a deliberate, human-approved v1 scope decision
(D3) and it is repeated here rather than buried.

**Offline translation works.** zh -> en runs on the device with no network: 这是一个测试句子。 came
back as "It's a test sentence." in 84 ms. What is still missing is packaging and hosting - the pack
format and resumable verified download exist, but no catalog is published, so a pack has to be placed
on the device by hand. The en -> zh pack has not been tested. See DECISIONS D35.

**In-place translation is built but not exposed.** The renderer that replaces on-screen text where it
stood works and was measured (21 patches, 1.7 s), but it is only reachable from the debug entry point;
the manual long-press still produces the result card. Slivers of the original text can remain visible
at patch edges - reviewed and accepted by the human. See DECISIONS D33.

**Other gaps, in order of how much they matter:**

- **The non-Google OCR floor is a stub.** `RapidOcrEngine` reports itself unavailable and explains
  why. Until it exists, OCR requires ML Kit, i.e. Google services - a real deviation from hard
  constraint 2, approved as the hybrid in D13.
- **In-place overlay rendering is not implemented.** Brief 4.6 marks it a stretch goal behind a flag.
  Results appear in the app and on the captured frame; nothing is drawn over other live apps.
- **Real-time mode recognises but does not translate.** Translating every changed region would send
  unbounded requests to the user's paid endpoint. Gating it properly is the next step.
- **The MediaProjection capture backend is an explicit not-implemented stub.** Only the API 30+
  accessibility path exists, which is correct for this device but leaves API < 30 unsupported.
- **Battery drain was never measured as a number.** This ROM's `batterystats` did not yield a
  per-package figure. The proxy measured is CPU time: 213 ms per pass at 2 fps, 107 ms at a 5 fps
  target. No mAh figure is claimed.
- **Several code paths exist but were never executed:** the debug-frame PNG writer, the FLAG_SECURE
  black-frame detector, and the answer gate's *denial* paths (duplicate text, rate limit). They
  compile; that is the extent of the claim.
- **The privacy dialog itself was never rendered.** The gate behind it is verified; the dialog's
  appearance and accept/cancel flow are not.
- **OCR misreads icons as text.** A back arrow became the kana く, a hamburger menu became 三. This
  can flip a block's detected script. Mitigations are identified in D24 but not applied.
- **Only one physical device was ever available**, so nothing in the brief's cross-device test matrix
  (section 10) could be exercised.

## Deviations from the brief, all recorded in docs/DECISIONS.md

1. **Kotlin + Jetpack Compose, not Flutter** (D1). The brief's section 5 sketched Flutter while its
   R11 said the choice must be deliberate.
2. **ML Kit is used, as a hybrid** (D13), refining hard constraint 2's "do not use ML Kit" into "never
   a hard dependency, always a non-Google fallback" - except that the fallback is still a stub.
3. **v1 is online-first** (D3), deferring the offline pipeline.
4. **A debug-only intent entry point exists** in the debug build. It is guarded by
   `BuildConfig.DEBUG`, and R8 removes it from release builds - **verified by searching the DEX of
   both APKs**: present in debug, absent in release. It exists because injected touch events do not
   activate this app's Compose buttons on this device.

## A tooling problem that is still unexplained

Injected touch events are delivered to this app's window but never activate a Compose button, while
the same injection works in other apps and key events work everywhere. It was bisected extensively
(see the OPEN BLOCKER section of `docs/DEVICE_NOTES.md`) and is not explained. Verification of M7
onwards used the debug entry point instead. **If this is an app bug rather than an environment
quirk, it is unfixed.**

## Build and install

    ./gradlew assembleDebug      # or assembleRelease
    adb install -r app/build/outputs/apk/debug/app-debug.apk

Release signing reads `keystore.properties` from the repository root, which is gitignored; with no
such file the release build is simply unsigned. Release is minified with R8 (51.9 MB unsigned,
**44.0 MB** with shrinking).

## Honest one-line summary

The screen-reading, recognition, online translation, question-answering and mode-selection features
all work and were measured on real hardware. **The offline half of the product was not built**, so
the app currently depends on Google services for OCR and on a user-supplied network endpoint for
translation.
