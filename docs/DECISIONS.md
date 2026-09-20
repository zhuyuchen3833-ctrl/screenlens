# Decisions

Append a dated entry every time a non-obvious choice is made. Newest last.

## 2026-09-17 - Project kickoff, architecture baseline

### D1. UI stack: native Kotlin + Jetpack Compose (not Flutter)

The brief's section 5 sketches a Flutter shell, but risk R11 explicitly says the choice
"must be deliberate" and lists it as an open question. Confirmed with the human: native.

Rationale:
- The brief itself states that nearly all logic lives in Kotlin; Flutter would own only
  onboarding, settings and history, yet every OCR/translation result would still have to be
  marshalled across a MethodChannel.
- Avoids the Dart AOT / non-ASCII path class of build failures entirely.
- Keeps AccessibilityService, overlay windows, MediaProjection and ONNX Runtime in one
  language, with no cross-boundary lifetime problems.
- Smaller APK and a simpler dependency story.

Trade-off accepted: no Flutter tooling, and UI iteration is slower than hot reload.

### D2. Milestone order: M0 is genuinely blocking

The human is connecting a physical device. M0 (device audit) is being done first because the
measured API level selects the capture architecture, and guessing it would waste the whole
capture layer. Until the audit is recorded, no capture code is written.

### D3. v1 scope: online-first, offline pack manager as a skeleton

Hard constraint 3 ("must work offline") and risk R4 ("the offline pipeline is the single most
expensive part") pull against each other. Confirmed with the human: v1 ships the online engine
plus the offline *framework* (pack format, checksum verification, resumable download,
engine-selection plumbing), while the actual OPUS-MT conversion and SentencePiece port are
deferred. This is a deliberate, recorded deviation from the letter of hard constraint 3 and
must be repeated in the final status report.

### D4. Offline model packs are hosted on ModelScope

Risk R5. Hugging Face is not reliably reachable from mainland China. ModelScope chosen as the
primary host. The pack manifest still carries a configurable base URL so a self-hosted mirror
can be substituted without an app update.

### D5. No default AI provider; no embedded key

Risk R6. The human has no endpoint or key yet. Therefore v1 ships with **no working default**:
the online engine is inert until the user enters a base URL, key and model. Development and
testing use a local mock (and optionally a LAN Ollama/LM Studio instance). A shared key is
never embedded in the APK.

### D6. Result card first, in-place overlay behind a feature flag

Brief 4.6 marks in-place overlay as a stretch goal. Confirmed with the human: v1 renders a
floating result card; per-block translated patches over the source text stay behind a flag and
the card remains the fallback whenever box geometry is unreliable.

### D7. ML Kit is rejected, despite brief section 1.2

The brief contradicts itself: hard constraint 2 and section 4.3 explicitly forbid ML Kit, while
section 1.2 argues it is strongly preferred and section 13 asks whether GMS can be installed.
Hard constraint 2 wins, because the reference device has no Google Play Services and the
non-negotiable requirement is that the app runs on a Google-free Chinese ROM. Section 1.2 is
recorded here as a **rejected** alternative, not as a pending option.

Consequence accepted: offline translation quality will be visibly worse than Google's offline
models (risk R3), and every result must carry an engine badge saying which engine produced it.

### D8. Toolchain versions pinned to what the mirrors actually serve

Verified against maven.aliyun.com on 2026-09-17 rather than assumed:

| Component | Version | Notes |
|---|---|---|
| Android Gradle Plugin | 9.4.0 | newest non-alpha on the mirror |
| Kotlin | 2.4.20 | stable |
| Compose BOM | 2026.09.00 | newest on the mirror |
| androidx.activity:activity-compose | 1.13.0 | stable; 1.14.0 is alpha |
| ONNX Runtime Android | 1.30.0 | for M5; present on the Aliyun public mirror |
| Gradle | 9.3.1 | already present in the local wrapper cache |
| compileSdk / targetSdk | 36 | only android-36 is installed locally |
| minSdk | 26 | |

### D9. Builds require danger-full-access in this environment

Measured, not assumed. Under the DSH `workspace-write` sandbox:

- Flutter cannot open its own `bin/cache/lockfile` and exits 1 **with no output at all**;
- outbound network for spawned processes is blocked entirely (even `https://www.baidu.com`
  fails to connect);
- the Gradle cache (`~/.gradle`), the Android SDK and the Flutter SDK all live outside the
  session workspace.

Therefore every `gradlew` invocation is run with `danger-full-access`. This is an environment
constraint, not a project preference.

### D10. Gradle 9.6.0 is required by AGP 9.4.0 (measured)

The first build failed with a precise, useful error rather than a guess:

    Minimum supported Gradle version is 9.6.0. Current version is 9.3.1.

The locally cached distribution (9.3.1, left over from another project) is therefore unusable
with the newest AGP. The wrapper now pins `gradle-9.6.0-bin.zip` and downloads it once.
Recorded because "reuse the cached Gradle" was an attractive shortcut that turned out to be
wrong, and the next person should not retry it.

### D11. M0 result: the reference device is OriginOS/API 36, and the capture path follows

Brief risk R1 said the device name "Orange 6" was ambiguous between ColorOS 6 (API 28) and
OriginOS 6 (API 36). Measured: **OriginOS 6 on Android 16, API 36**, on a vivo iQOO Neo8 Pro,
arm64-v8a, 1260x2800 @ 560 dpi.

Decision: the primary capture source is `AccessibilityService.takeScreenshot()` with
`android:canTakeScreenshot="true"`. MediaProjection is retained but demoted to a user-selectable
fallback, because at API >= 34 it requires a fresh consent for every capture session and would
make the long-press flow unusable.

Full raw output: `docs/DEVICE_NOTES.md`.

### D12. Correction: the brief's stated device premise is factually wrong

Hard constraint 2 asserts that the reference device has no Google Play Services and no Play
Store. Measurement shows **Play Services 26.33.32 and Play Store 40.1.20 are installed and
running**, alongside ~20 other Google packages. Only *network reachability* to Google is absent
(`ping www.google.com`: 100% packet loss, expected on a mainland China network with no tunnel).

This is reported rather than acted on, because it reopens a question the brief treats as closed
and the brief explicitly forbids resolving such items silently. It is raised with the human in
the same turn this was measured. Hard constraint 2 remains in force until the human says
otherwise; no code has been written that depends on Google services.

### D13. OCR and translation engines: hybrid - ML Kit when present, non-Google fallback always

The human confirmed the hybrid approach after being shown the GMS measurement in D12.

Rationale. The brief's hard constraint 2 exists to guarantee the app "must fully install and run
on a Google-free Chinese ROM". That requirement is about the *floor*, not about banning a better
engine when one happens to be available. The hybrid keeps the floor and raises the ceiling:

- Every engine sits behind one interface (`OcrEngine`, `TranslationEngine`).
- At runtime the app probes whether ML Kit is usable. If it is, the user may select it.
- If it is not, or the user declines, the pure on-device RapidOCR + OPUS-MT path is used.
- **The non-Google path is mandatory and must always build and work.** ML Kit must never be a
  hard dependency of app startup, and its absence must not disable any feature outright.

This is a deliberate, human-approved refinement of hard constraint 2. It must be stated plainly
in the final status report, because a reader of the brief would otherwise expect ML Kit to be
wholly absent from the codebase.

Consequences accepted:
- Two OCR implementations and (eventually) two translation implementations to maintain.
- The ML Kit path cannot be exercised on a Google-free device, so it needs device-specific
  testing; conversely the fallback path must be tested *with* ML Kit present to prove the probe
  and the fallback actually work.
- Hard constraint 2's literal text ("Do NOT use ML Kit") is no longer satisfied verbatim.
  The user owns this trade-off.

### D14. The reference device can be given a network tunnel

The human confirmed the phone can be pointed at a VPN or at a proxy running on the PC. This
means the online translation path (M6) and the ML Kit model download can both be verified on
real hardware rather than only against a local mock. `docs/DEVICE_NOTES.md` still records a
100% packet loss to www.google.com as of the M0 audit, so the tunnel has to be established
before those tests.

### D15. AGP 9 has built-in Kotlin: the kotlin.android plugin must not be applied

Second build failure, again with a precise message rather than a guess:

    The 'org.jetbrains.kotlin.android' plugin is no longer required for Kotlin support since
    AGP 9.0. Solution: Remove the 'org.jetbrains.kotlin.android' plugin from this project's
    build file: app\build.gradle.kts.

So the standard pre-AGP-9 recipe (apply `com.android.application` **and**
`org.jetbrains.kotlin.android`) is now wrong. The working configuration is:

- root: `com.android.application` 9.4.0 and `org.jetbrains.kotlin.plugin.compose` 2.4.20,
  both `apply false`;
- :app: apply `com.android.application` and `org.jetbrains.kotlin.plugin.compose` only;
- no `kotlin { compilerOptions { ... } }` block - AGP owns the Kotlin compilation now, and JVM
  target comes from `compileOptions`.

The Compose compiler plugin is still applied explicitly, and that combination configures cleanly.

### D16. compileSdk is 37, targetSdk stays 36

Third failure, also precise:

    Dependency 'androidx.compose.ui:ui-android:1.12.1' requires libraries and applications that
    depend on it to compile against version 37 or later of the Android APIs.
    :app is currently compiled against android-36.

Compose BOM 2026.09.00 pulls Compose 1.12.1, which requires compileSdk >= 37. Android SDK
platforms are now minor-versioned, so the install target is `platforms;android-37.0` (a bare
`platforms;android-37` no longer exists - sdkmanager reports "Failed to find package").

Installed: `platforms;android-37.0`, `platforms;android-37.2`, `build-tools;37.0.0`.

**compileSdk 37 / targetSdk 36** is deliberate and is the documented reason for splitting them:
compileSdk only decides which APIs are visible to the compiler, while targetSdk opts into
runtime behaviour changes. The reference device is API 36, so targetSdk 37 would opt the app
into behaviour the device cannot even exercise, and would need re-verification.

### D18. M2 verification had to be redesigned because this ROM drops app logcat

The first attempt at proving the long-press worked relied on `Log.i(TAG, "bubble_long_press")` plus
a logcat grep. It reported zero hits and looked exactly like a code bug. It was not: this ROM
suppresses app-level logcat entirely (`persist.sys.vivolog.state=off`), while log lines written by
the adb shell itself still arrive. The trigger had in fact been firing the whole time - visible
only as system-emitted `VRI[Toast,type=2005]` draw events.

Rather than weaken the check, the app now also appends every trigger to
`files/trigger_events.log` in app-private storage, read back with `adb shell run-as`. That is
exact, countable, and immune to the ROM's filtering.

A second false start: the press point was computed from the window's *layout* coordinates
(0, 933). The real on-screen frame is `[0,1059][196,1255]` because the window is inset by the
126 px status bar, so every press landed on empty space. The acceptance script now re-reads the
frame from `dumpsys window windows` for each app, which also handles immersive apps that move the
bubble.

Both mistakes produced **false negatives** - working code, broken test. Recorded so the next
person does not "fix" code that is fine.

### D19. M2 acceptance results (measured on the reference device)

`tools/m2_longpress_acceptance.ps1`, 20 presses per app at 550 ms each:

| App | Fired |
|---|---|
| com.android.chrome | 20 / 20 |
| com.tencent.mm (WeChat) | 20 / 20 |
| com.quark.browser | 20 / 20 |
| com.xingin.xhs (Xiaohongshu) | 20 / 20 |
| **Total** | **80 / 80** |

An earlier run scored com.quark.browser 16/20 while that app was still starting. Re-run with a
longer settle it scored 20/20 twice, then 20/20 again in the final four-app run. The lost presses
were a launch transient, not a defect; the script's settle time is now 9 s and the reason is
commented in the script.

The remaining M2 requirements were each verified rather than assumed:

- **Draggable with edge snap**: dragged right, the frame moved from x=0 to x=1064, which is
  exactly `1260 - 196`; dragged back left it returned to x=0.
- **Does not steal touches from the app underneath**: with the bubble live over Settings, a tap at
  (694, 462) - far outside the bubble's 196 px box - navigated Settings into a subscreen.
- **Window flags**: `dumpsys` confirms `NOT_FOCUSABLE | NOT_TOUCH_MODAL` and the *absence* of
  `NOT_TOUCHABLE`. `NOT_TOUCHABLE` must be set only on genuinely non-interactive overlay windows;
  setting it on the bubble would make the bubble itself untouchable.
- **Foreground service** accepted with `types=0x40000000` (FOREGROUND_SERVICE_TYPE_SPECIAL_USE).

### D20. The accessibility service must be exported, and this ROM\'s settings UI hides it

Two findings that cost real time and would cost it again.

**(a) `android:exported` must be true on an accessibility service.** It was first declared
`exported="false"`, on the instinct that "less exported is safer". That instinct is wrong here:
the service is bound by `system_server`, which runs as uid 1000 - a different UID - and a
non-exported component is not resolvable across UIDs. The consequences observed:

- the service never appeared in accessibility settings;
- `adb shell settings put secure enabled_accessibility_services ...` silently did **not** stick
  (read back `null`);
- `dumpsys package` still showed it declared, which made the manifest look correct.

After changing it to `exported="true"` (verified in the built APK with `aapt2 dump xmltree`),
both the setting and the listing behaved. The actual protection is
`android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"`, a signature-level
permission only the system holds - not the export flag.

**(b) OriginOS 6 does not list third-party accessibility services in its settings UI.**
Even once the service was registered and bound (`ConnectionRecord ... cp:system`), it never
appeared in the accessibility list, at any scroll position, while ~20 other apps\' services did.
It is nevertheless fully known to the platform: the app asks `AccessibilityManager` directly and
writes the answer to `files/accessibility_inventory.txt`:

    package=com.screenlens
    total_installed_services=20
    OURS com.screenlens/com.screenlens.service.ScreenLensAccessibilityService capabilities=128
    our_service_count=1

This is why the app now ships `AccessibilityInventory`: on this ROM the vendor UI is not a
reliable signal, so the app asks the system and reports the answer in a place `adb` can read.

### D21. `adb shell am force-stop` silently disables the accessibility service

Measured the hard way. After `am force-stop com.screenlens`, the long-press still fired but no
capture happened. The cause was not the capture code:

    $ adb shell settings get secure enabled_accessibility_services
    null
    $ adb shell settings get secure accessibility_enabled
    0

The force-stop had cleared the enablement, so the service instance was gone and the capture
source correctly reported itself unavailable. Re-asserting the two settings restored the binding
immediately.

Consequence for this project: **any test script that force-stops the app must re-assert the
accessibility settings afterwards**, otherwise subsequent runs fail for a reason that has nothing
to do with the code under test. This is recorded in `docs/DEVICE_NOTES.md` too.

### D22. M3 acceptance results (measured on the reference device)

The in-app readout after a long-press, with Chrome in the foreground:

    Attempts: 2
    720 x 1600 px  (downscaled from 1260 x 2800)
    source: accessibility    latency: 127 ms

and the thumbnail rendered beneath it is visibly the live Chrome page, so the frame is neither
stale nor black. That satisfies the brief\'s M3 criterion ("the image shown is verifiably the
current screen, not a stale or black frame").

- Capture path is `AccessibilityService.takeScreenshot()` at the full 1260 x 2800 and is
  downscaled to a 1600 px long edge before anything else touches it, exactly as brief 4.1 asks.
- End-to-end latency from long-press to published result: 127-162 ms across runs.
- The capture is recorded in `files/trigger_events.log` as `capture_ok`, so it is countable over
  adb despite this ROM dropping app logcat (D18).

**Not yet verified, and deliberately listed rather than glossed:**

- The persisted debug-frame PNG. The "Save debug frames" switch could not be toggled from the test
  harness (Compose\'s Switch is not exposed as `android.widget.Switch` to uiautomator), so the
  code path that writes a PNG to `files/debug_frames/` has not executed once. It is written and
  compiles, nothing more.
- The FLAG_SECURE black-frame detection. No secure app was exercised yet, so
  `ImageOps.isBlankFrame` is likewise unexercised.
- `MediaProjectionCaptureSource` is an explicit not-implemented stub (see D23).

### D23. The capture instrumentation gap is closed, and both branches are verified

D22 listed a defect in the verification harness itself: `OverlayService.performCapture` returned
early in the "no capture source available" case and never wrote to `files/trigger_events.log`, so
that failure was invisible in the acceptance log. Fixed by routing every path through a single
`finishCapture(outcome)` exit point that always publishes, records and announces, and by making
the recorded line self-contained.

Measured on the device, one run, both branches:

    bubble_long_press 1789664045241
    capture_failed UNAVAILABLE 1789664045245
    bubble_long_press 1789664059305
    capture_ok 720x1600 src=accessibility 94ms 1789664059464

The first pair was produced with accessibility disabled (`accessibility_enabled=0`), which is
exactly the state that used to produce silence. The second pair was produced after re-enabling the
service. The log line now carries dimensions, source and latency, so the acceptance log alone
identifies what happened without needing the app UI or a screenshot.

Design note: the reason this class of bug is now structurally impossible is that there is exactly
one return path from a capture attempt. A future branch cannot forget to record, because recording
is not the branch's responsibility.

### D24. M4 OCR results (measured on the reference device)

Engine: ML Kit Text Recognition v2, **bundled** Chinese model (chosen over the unbundled variant by
the human, accepting the APK size cost - see D25). Recognition runs on the 1600 px long-edge frame,
never the full 1260 x 2800 capture.

| Screen | Blocks | Capture | OCR | Text |
|---|---|---|---|---|
| vivo Settings, Chinese | 17 | 124 ms | 301 ms | all Chinese blocks correct |
| example.com, English | 10 | 80 ms | 147 ms | full paragraph verbatim |

The English result is worth quoting because it is the harder case for a Chinese-primary model: the
recogniser returned *"This domain is for use in documentation examples without needing permission.
Avoid use in operations."* exactly, plus "Example Domain" and "Learn more". The Chinese run read
个人资料 / 69岁扶墙抽卡 / 安全与密码 / 账号资产 / 拟我形象 / 云服务 / 查找 / 家人共享 / 设备管理
correctly, which is the M4 acceptance criterion for both languages.

So end-to-end a single long-press costs roughly **0.2-0.4 s** (capture + OCR) before translation is
even involved.

**Known issue found by this test: icons are misread as characters.** Three examples in one run:

- the back-arrow glyph was read as hiragana く, which made the block `<vivo账号` classify as
  JAPANESE;
- Chrome's hamburger menu was read as the Han character 三;
- another toolbar icon came back as 白.

The script detector was correct given its input - the input was wrong. This matters because a stray
character can flip a block's detected script, and script drives the later source-language
decision. Candidate mitigations, none of them applied yet: drop blocks that are one or two
characters and lie in the status or toolbar band, filter by box aspect ratio, or require a minimum
character count before a block influences language detection. Recorded rather than silently
tolerated.

### D25. M5 pack manager: what was built, and what was proven on the device

Scope follows D3: v1 is online-first, so M5 delivers the pack **machinery** (format, resumable
download, checksum verification, storage layout) and not the OPUS-MT conversion, which needs a
Python toolchain this machine does not have.

Built: a versioned JSON catalog (manifest version, configurable base URL, per-file size and
SHA-256), `ModelPackManager` with an on-disk layout of `files/packs/<id>/<file>` and
`<file>.part`, an observable `PackStore`, an `OfflineTranslationEngine` behind the shared
`TranslationEngine` interface, and a pack section in the UI.

**Resume was proven, not assumed.** A real, immutable 53 MB artifact was used as the payload.
The download was started, interrupted with `am force-stop` at 37,383,985 bytes, the app
relaunched, and the run resumed:

    Resuming onnxruntime-android-1.30.0.aar at 37383985 bytes (server accepted the Range request)
    Verified 53040218 bytes; sha256 e7fb945e402205f6...
    Pack dev-payload-onnxruntime-android is complete and verified.

The final file is exactly 53,040,218 bytes, the `.part` file is gone, and the state reads
`[COMPLETE]`. So the `Range` request, the 206 handling, the append, the hash and the rename all
work against a real server.

**The verifier was itself verified.** A checksum check that always passes is worse than none, so a
second catalog entry declares the **correct size but an all-zero hash** for a 2301-byte file:

    SHA-256 mismatch: the catalog declares 0000000000000000000000000000000000000000000000000000000000000000
    but the download hashes to bd69b382dba8e2b7ae3846375eb2f1389017eb908987277051ae4e3acec8c938.
    The corrupt file was deleted.

The computed hash equals the file's real hash, which proves the download was byte-perfect and the
*only* reason for rejection was the declared hash. State returned to `[ABSENT]` and the directory
was left empty.

One detail worth recording: the size-mismatch path deliberately **keeps** the partial file so the
download can resume, while the checksum-failure path **deletes** it. The two are not
interchangeable, and the empty directory after the negative test is what distinguishes them.

### D26. My own test payload was wrong, and the manager caught it

The first attempt at the negative test pointed at
`.../androidx/core/core/1.13.0/core-1.13.0.pom`, which I had hashed without checking the HTTP
status. It was not a POM: it was a **689-byte 404 HTML error page**. The app correctly reported:

    HTTP 404 from https://maven.aliyun.com/repository/public/androidx/core/core/1.13.0/core-1.13.0.pom

rather than treating the error body as a successful download. Worth keeping as evidence that the
response code is checked before any bytes are trusted, and as a reminder to verify a URL's status
before hashing it.

### D27. `adb install` reports failure on this device even when the install succeeds

Observed repeatedly: `adb install -r` prints

    Failure [INSTALL_FAILED_ABORTED: User rejected permissions]

while the package is in fact updated - confirmed every time by comparing
`dumpsys package com.screenlens | grep lastUpdateTime` before and after. The device appears to
show an install confirmation that gets auto-dismissed, and adb surfaces that as an abort.

**Consequence: never trust the install result on this device.** The reliable check is the
`lastUpdateTime` comparison, and the test scripts now use it.

### D28. M6 online translation: what was built, and what was measured

Built: an OpenAI-compatible chat completions client with **SSE streaming**, a persistent LRU
translation cache, user-editable base URL / key / model with convenience presets, and a result
labelled with an engine badge.

Vendor neutrality is structural, not aspirational: the only place any provider appears is the
preset table. The wire format is plain OpenAI chat completions, so a self-hosted Ollama, a
mainland aggregator, or anything else OpenAI-shaped works by typing its base URL.

**Measured on the device, with a real endpoint:**

    Translated with deepseek-chat in 1306 ms.
    last request sent 109 characters upstream; cache holds 1 entr(ies)
    Translation [ONLINE_AI / deepseek-chat] 1306 ms

Exactly **one** upstream request for the whole test - the cache held one entry afterwards, which
is how that is known rather than assumed. The source was a Chinese vivo settings screen captured by
the M3/M4 pipeline; the returned English was correct, including a faithful rendering of the odd
account name 69岁扶墙抽卡 as "69 years old, pulling gacha while leaning against the wall".

**The API key never enters the repository.** It is written only to the device's private
SharedPreferences, is never logged, and is never rendered back into the UI - the field reports
whether a key is stored, not what it is. Verified by grepping the working tree before committing.

### D29. Two more Android-specific traps, both hit in M6

**`org.json` on Android has no `putJSONArray`.** It exists elsewhere but not in the platform's
implementation, so the messages array is built with an explicit `JSONArray`. Build error was
`Unresolved reference 'putJSONArray'`.

**The JVM signature clash struck a second time.** `var status` generates `setStatus`, so
`fun setStatus(...)` is a platform declaration clash, not an overload. PackStore had already hit
this and the comment there says so; TranslationStore then repeated it. The pattern to remember:
mutators on an object that exposes Compose state must not be named `setX` for a property `x`.

### D30. M7 auto-answer: verified, and the debug-only entry point that made it possible

Built: a second pass separate from translation, a conservative question detector, a request gate
(stable text + unique-hash dedupe + per-minute cap), a persisted off-by-default toggle behind a
privacy notice, and an answer rendered separately from any translation and labelled AI-generated.

**The blocker that shaped this milestone.** Injected touch events reach this app's window but never
activate a Compose button, while the same injection works in other apps and key events work
everywhere. That is documented in full in docs/DEVICE_NOTES.md. Rather than leave M7 onwards
unverifiable, a **debug-build-only intent entry point** was added (`debug/DebugEntryPoint.kt`),
guarded at the call site by `BuildConfig.DEBUG` so a release build contains no path to it. It
performs no action a user could not perform from the UI, and it deliberately respects the real
privacy gate rather than bypassing it.

**Measured on the device:**

| Check | Evidence |
|---|---|
| The gate refuses while the feature is off | `answer_requests: 0`, status "auto-answer is disabled, so no request was sent", with OCR text present so the refusal was not caused by missing input |
| Privacy acknowledged then enabled | `answer_acknowledged: true`, `answer_enabled: true` |
| Detector, positive | "What is the capital of France? A. Paris B. Lyon C. Nice D. Brest" -> `is_question: true`, confidence 1.0, reasons: question mark + interrogative "what" + 4 option markers |
| Detector, negative | "The meeting is scheduled for Tuesday in room 4." -> `is_question: false`, confidence 0 |
| Detector on real OCR text | 21 recognised blocks -> "no interrogative signal found" |
| A real answer request | `answer_requests: 1`, **"A. Paris"**, deepseek-chat, 835 ms, status labelled `AI-generated - verify before relying on it` |
| Rendering | "Source text (unchanged)" / the question / "AI-generated answer - deepseek-chat 835 ms (may be wrong; verify it)" / "A. Paris" / Explain more / Why |

Exactly **one** upstream request for the whole milestone.

**Not verified, and listed rather than glossed:**

- The gate's **denial** paths (duplicate text, rate limit). The debug entry point constructs a fresh
  gate per call, so dedupe can never fire through it. The logic is written; its refusal behaviour is
  untested.
- The privacy **dialog** itself. The hook calls `acknowledgePrivacy` directly, so the underlying
  gate is verified but the dialog's appearance and accept/cancel flow were never rendered.
- The stability window is implemented but only meaningful once M8's real-time loop exists.

### D31. Two shell/injection traps found while building the M7 harness

**`am start` does not re-deliver an intent unless the activity is `singleTop`.** With the default
launch mode, starting an activity that is already at the top of its task merely brings it to the
front; `onNewIntent` never fires and any extras are silently dropped. This produced a false result
during M7 testing - a negative control appeared to return the positive result because the second
action never ran. MainActivity is now `singleTop`, which is also the right behaviour for a settings
screen (it stops duplicates stacking).

**A multi-word argument cannot survive PowerShell -> adb -> device shell.** adb joins argv with
spaces and the remote shell splits it again, so `--es text "What is 2+2?"` arrives mangled. The
debug hook therefore accepts `textB64` and base64-decodes it.

### D32. M8 trigger modes: the user chooses, and real-time measurements are honest

The human asked for the mode to be an explicit user choice rather than an app decision:
**real-time translation** where the app keeps watching, or **self-directed** where the user decides
when and what to translate. Brief 4.2 asks for the same distinction, so the two line up.

Built: a persisted, off-by-default mode setting with a plain-language description of each option's
cost; a first-enable warning covering battery, heat, request volume and the fact that this is not
live subtitling; a self-pacing throttled loop; a coarse-grid frame differ that OCRs only the changed
box; and a measured-numbers readout.

**Measured on the device, same screen, 20 s windows:**

| Target | Loop rate | Produced a recognition | Avg frame cost | Skipped |
|---|---|---|---|---|
| 2 fps | 1.98 fps | **1.93 fps** (39/40) | 213 ms | 1 |
| 5 fps | 4.73 fps | **2.31 fps** (47/95) | 107 ms | 48 |

**The brief's 5 fps ceiling is not reachable in practice, and that is the important result.** At a
5 fps target the system's accessibility-screenshot rate limit (roughly one per 0.3 s) rejects about
half the iterations - the log shows `skipped: RATE_LIMITED` - so the honest practical ceiling is
around **2.3 recognitions per second**, not 5. At 2 fps the limit is not hit at all.

Incremental recognition works: a typical iteration reports something like
`region 386x180 (change 0.3%)`, i.e. it cropped and recognised a small changed box rather than the
whole frame.

**A measurement bug found and fixed during this work.** The first version reported
`1000 / frameMs` as "measured fps", which read **5.10 fps while the loop was genuinely running at
2 fps** - it was the frame *processing* rate, not the loop rate. It now reports the loop rate, and
separately the rate at which iterations actually produced a recognition, because quoting only the
former would overstate what the user receives.

**Not done, and stated plainly:**

- **Battery drain was not measured as a number.** Extracting a per-package mAh figure from this
  ROM's `batterystats` did not work reliably, so none is reported. The measured proxy is CPU time:
  at 2 fps the app is working ~213 ms out of every 500 ms; at a 5 fps target, ~107 ms out of 200 ms.
- **In-place overlay rendering is not implemented.** Brief 4.6 marks it a stretch goal behind a
  feature flag, and the result card remains the fallback; the OCR boxes are drawn over the captured
  frame in the app (M4), which is not the same thing as patching the live screen.
- **Real-time results are recognised but not auto-translated.** That is deliberate: translating every
  changed region would send unbounded requests to the user's paid endpoint. Gating it properly is
  the next step, and the M7 request gate is the shape it will take.

### D33. In-place translation: replacing the original text where it stands

The human asked for the translation to appear **in the place of the original text**, replacing it, in
the spirit of Google's web page translation. This is the brief's section 4.6 in-place rendering.

**S0 was a calibration step, and it paid for itself.** Before writing any renderer, markers were drawn
at known view coordinates and the window's real geometry was read back:

    display       : 1260 x 2800
    overlay view  : 1260 x 2674      <- not the display height
    overlay origin: (0, 126)         <- not the origin

A `TYPE_APPLICATION_OVERLAY` window is inset by the status bar even with
`FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS`. The mapping is therefore a **translation**, not a
scale, and the top 126 px simply cannot be drawn on. Assuming the origin instead of measuring it would
have displaced every patch by 126 px, and that is not a bug one can reason backwards from a screenshot.

**Measured end to end:** 24 recognised blocks, 21 patches drawn, 3 dropped as offscreen (they sit above
the window origin), translation 1.7 s, total about 2.2 s from trigger to visible replacement.

**Six defects found while building it, all recorded because each one is a trap:**

1. **`WindowManager.addView` from a worker thread.** The translation callback runs on an executor, and
   `addView` needs a Looper. The symptom was `Can't create handler inside thread ... that has not
   called Looper.prepare()`. `InPlaceOverlay` now marshals every public entry point to the main thread,
   so callers do not have to know.
2. **`maxTokens = 256` is far too small for a screen of blocks.** Exceeding it made the server close
   the stream mid-reply, which surfaced as a *network* error at a suspiciously round 10 seconds. The
   block translator now asks for 4096.
3. **The model echoes the numbering.** Asked for a JSON array of numbered lines, it returned
   `["1. ...", "2. ..."]`. Every element is now un-numbered, or every patch would have rendered "1. ".
4. **A length mismatch must refuse, not guess.** When the reply had the wrong number of elements the
   pipeline drew nothing. Pairing a translation with the wrong box is worse than showing none.
5. **The translator was absorbing the caller's exceptions.** The callback was invoked inside the
   `try`, so an exception thrown by the *renderer* was caught and reported as a network failure -
   which is precisely the wrong direction to send a reader. The outcome is now computed first and
   delivered afterwards.
6. **A Kotlin `Char` literal cannot hold two characters.** `replace('\n', '\\n')` is
   `ILLEGAL_ESCAPE`; the diagnostic string needed double quotes.

**A misdiagnosis worth recording.** The first screenshots appeared to show the original text bleeding
through the patches, which reads as "the fill is translucent". A full-screen opaque fill test proved
the window composites opaquely, and pixel sampling inside the patch rectangles found pure fills. What
was actually happening is that a patch drawn exactly on an ML Kit box leaves slivers of the original
visible at the edges, because those boxes hug the glyphs. Patches are now grown by 10% of the box with
a 6 px floor, clamped to the view. **Slivers can still be seen on close inspection; the human reviewed
the result and accepted it in that state.**

**Wired to the long-press, behind a flag.** The user asked for it to run from the long-press. It now
does, controlled by a **"Replace the text on screen"** switch that is off by default - which is the
feature flag brief 4.6 requires, with the result card as the fallback whenever the switch is off.

Verified on the real path, not via the debug hook: with the switch on and the vivo account screen in the
foreground, a long-press on the bubble produced

    inplace_shown patches=14 too_small=0 offscreen=4 translate=974ms

and the photographed result shows 个人资料 replaced by "Profile", 安全与密码 by "Security & Password",
家人共享 by "Family Sharing", and the account name by its English rendering.

**Stale overlays remove themselves.** A patch sits where the original text was, so the moment the app
underneath changes it is describing content that is no longer there - which is worse than showing
nothing, because it looks authoritative. The overlay records which package it was drawn over and the
accessibility service's window-state events clear it as soon as the foreground package differs:

    inplace_cleared package_changed to com.android.chrome

There is also a manual "Clear the on-screen translation" button, and the switch being turned off clears
it too.

**Known limitation, accepted.** Blocks whose recognised box is narrower than the rendered text leave a
whole trailing word visible - "Profile 资料" rather than "Profile". The padding helps but does not
eliminate it, because the gap is a property of ML Kit's boxes rather than of the drawing. The human
reviewed this and accepted it; a proper fix is the bitmap-patch tier noted in docs/RESEARCH_NOTES.md.

### D34. CJK text does not wrap on spaces, which broke every Chinese translation

Reported by the human as "English still cannot be translated into Chinese correctly". The translation
itself was fine - the log showed "Example Domain" correctly returned as 示例域名 - but the rendering
was wrong: **Chinese was drawn as a single line running far outside its patch**.

The cause is that the wrapper split on spaces:

    val words = text.split(' ')     // wrong for CJK

Chinese, Japanese and Korean have no spaces. An entire paragraph is therefore one "word", the binary
size search finds no size that fits, and the text is drawn at the minimum size on one unbroken line.
The wrapper now tokenises into Latin words *and individual CJK characters*, so CJK breaks between
characters the way those scripts actually wrap.

A second, related fix: the font estimate used the block's full height, so a three-line paragraph
suggested a glyph as tall as the paragraph. `OcrBlock` now carries the engine's line count and the
estimate is per line, which is what the original text size actually is.

### D35. Offline translation: OPUS-MT on ONNX Runtime, with no Python toolchain

The brief's hard constraint 3 requires translation without a network, and the original plan assumed
that meant a Python toolchain to convert and quantise OPUS-MT. Two discoveries removed almost all of
that work.

**1. The conversion was already done.** `Xenova/opus-mt-zh-en` and `opus-mt-en-zh` publish ONNX
exports with quantised variants, alongside `source.spm`, `target.spm`, `vocab.json` and
`config.json`. No Python, no PyTorch, no conversion step, no model authoring.

**2. The hardest part of a SentencePiece port is absent.** The published tokenizer declares
`{"type": "Precompiled", "precompiled_charsmap": null}`, so the compiled normalisation trie that makes
SentencePiece awkward to reimplement has nothing to do. What remains is metaspace handling and a
Unigram Viterbi search - about 150 lines.

**No VPN is needed.** Hugging Face itself is unreachable from here (15 s timeout), but `hf-mirror.com`
mirrors it and answers in 0.25 s, faster than the tunnel was. Python and PyPI mirrors are reachable if
they are ever needed. Verified rather than assumed, because the previous environment note had recorded
a reachability result that was really just the tunnel being up.

**The defect that mattered.** The first working pipeline produced fluent nonsense - "spent laugh
Conference it the client process" - which is the failure mode that does not look like a failure. The
tokenizer round-tripped its own input perfectly, the tensor names were right, and the encoder's output
was statistically healthy (shape 1x6x512, min -1.71, max 4.27). The cause:

**`.spm` and `vocab.json` list the same pieces in different orders.** The SentencePiece file has
`</s>` at 2; the ONNX model's embedding table is indexed by Hugging Face's ordering, where `</s>` is
0. Feeding SentencePiece numbering to a Hugging Face model is not an error the model can report - it
simply reads different words. The ids now come from `vocab.json`, and the `.spm` supplies only the
Unigram scores that drive segmentation.

Three smaller traps came out of the same investigation:

- **Special-token ids must be read from the model, not from `config.json`.** That file says
  `eos_token_id: 0`, which is correct in Hugging Face numbering but means `<unk>` in SentencePiece
  numbering. `idOf("</s>")` is used instead.
- **Marian appends the end-of-sequence id to the encoded source.** Without it the encoder never sees
  where the sentence ends. This was found by checking what the reference implementation produced for
  the same input rather than by reading the model card.
- **`OrtSession.Result.get(int)` is not portable.** In this version it yields an `Optional`, so
  outputs are looked up by name.

**Deliberate simplifications.** Greedy decoding rather than the model card's six beams, and the plain
decoder rather than the merged one that takes past key/value tensors. Both trade quality and speed for
code that is obviously correct; a whole-screen translation cannot afford six passes per token anyway.
Swapping either in later touches one class.

**Measured on the reference device, radio irrelevant:** 这是一个测试句子。 -> "It's a test sentence." in
**84 ms**; 今天天气很好。 -> "It's a nice day." in 11 ms; 我喜欢看书。 -> "I like reading." in 77 ms.

**Cost, stated honestly:** the quantised pair is **108 MB per direction** (encoder 50.4, decoder 57.4,
plus tokenizer). The brief estimated 40-80 MB. The q4 exports are *larger*, not smaller - 139 MB and
144 MB - because of how ONNX Runtime packs 4-bit weights, so quantised is the smallest available.

**What is still missing:** no pack is hosted, so installing one is currently a manual push, and the
engine is chosen in the UI rather than selected automatically - which was a deliberate decision, not a
gap: the two engines differ in quality and in whether anything leaves the device, so switching between
them silently would make a bad translation look like a privacy decision the user never made.

#### D35.1 English to Chinese, and a broken export worth knowing about

The en -> zh direction needed a different export. `Xenova/opus-mt-en-zh` produces **fluent nonsense**
for English input - "Example Domain" came back as 示例示例示例域域域 - and it is not a bug in this app:

- the tokeniser round-trips correctly and produces sane ids (`Example Domain` -> 50992 1140 36333 0);
- **the reference transformers.js implementation produces the same garbage** from the same files;
- the tell is in the file sizes. Both repos ship a 50.4 MB encoder, but Xenova's decoder is **57.1 MB
  against onnx-community's 183.9 MB**. Chinese target embeddings need a far larger vocabulary than
  English source embeddings, so a 57 MB decoder cannot hold the output vocabulary.

Switching to `onnx-community/opus-mt-en-zh` fixed it: "Learn more" -> 学习更多 and the example.com
paragraph -> 此域用于文档示例中,无需获得许可。操作时避免使用此功能。

**The lesson is to compare the reference implementation before blaming your own code**, and to treat a
suspiciously small model file as evidence.

#### D35.2 Decoding quality: repetition is the characteristic failure

Greedy decoding on these models loops. "Example Domain" came out as 示例域域 - the same token chosen
twice - because once a token has just been emitted the model keeps preferring it. Two standard
remedies are applied, both cheap:

- a **no-repeat trigram** constraint, and
- a **repetition penalty of 1.3** on tokens already produced, as Hugging Face's `generate` applies by
  default.

Together they removed the visible artifacts. Beam search would do better still, and is deliberately not
used: six decoder passes per token across a whole screen is not affordable on a phone.

#### D35.3 A block that cannot be translated must not fail the screen

Offline translation is per block, so a block with nothing translatable in it - an icon read as a glyph, a
bare number, a full stop - legitimately returns nothing. The first version treated that as a failure and
abandoned the entire screen, which meant the feature usually did nothing. Such a block is now skipped
and the rest of the screen is translated. Real failures, like a missing pack, still stop the run.

### D36. Automatic language detection: one setting instead of a direction

The human asked whether the target language could be worked out automatically. It can, but the useful
half is detecting the **source**: the destination is a preference, while the source is a fact about the
screen.

Asking for a direction was wrong in both engines. The online engine does not need a source at all, so
naming one is busywork. The offline engine is a **fixed direction**, so a hand-picked pack is silently
wrong the moment the screen turns out to be in the other language - and because the model still emits
fluent text, the result is confident nonsense rather than an error.

**The rule.** The user states one thing, the language they want to read. The app detects the screen's
language and translates into it. When the screen is *already* in that language, the other direction is
used rather than doing nothing: pressing translate on Chinese text can only usefully mean "show me this
in English".

**Detection is by script**, reusing the character ranges the OCR layer already counts. It is cheap,
works offline, and is honest about being a heuristic:

| Signal | Decision |
|---|---|
| 2 or more kana | Japanese - kana never appears in Chinese, so it settles the Han ambiguity outright |
| 2 or more hangul | Korean |
| Han at least as common as Latin | Chinese |
| any Latin | English - the only Latin-script language any pack targets |

The two-character floor matters: this device's OCR reads a back-arrow icon as the kana く, and a
threshold of one would have classified an entire Chinese settings screen as Japanese. The real
measurement that caught it was `han=45 kana=1 latin=8`, correctly routed to zh.

**Measured, both directions, offline engine, no pack chosen by hand:**

    English screen, destination zh   ->  inplace_route en->zh (han=2 kana=0 hangul=0 latin=124)
    Chinese screen, destination zh   ->  inplace_route zh->en (han=45 kana=1 hangul=0 latin=8)

The second line is the interesting one: the screen was already in the destination language and the
router reversed the direction on its own.

**What this cannot do, stated plainly.** Two languages that share a script are indistinguishable - text
in Spanish, French or German is reported as English, because script counting is all this does and no
Latin-script pack exists here anyway. A language model could tell them apart; it would also make
detection cost a request, which is the wrong trade for a feature whose point is working without a
network. The switch that turns detection off is there for anyone who wants to pin the direction.

### D37. The two engines offer different freedom, and the interface must not pretend otherwise

An earlier revision removed the language choice entirely and made the destination follow the device.
The human pointed out the flaw: **the online engine is a language model**, so it can translate any pair,
and restricting it to "detected source into the device's language" threw away most of what it can do.

The resolution is that the engines are genuinely different, so the interface shows different things:

| | Online | Offline |
|---|---|---|
| Source | free text, `auto` to detect | the pack's source |
| Destination | any language, written any way | the pack's target |
| Shown as | two fields | the installed pairs, no choice |

**Deciding not to offer a choice the model cannot honour is the point.** An offline pack is one fixed
direction; a picker there is a way to produce fluent output in a language nobody asked for.

**One defect this uncovered.** The offline engine used to fall back to a pack with the same source but a
*different* target when no exact match existed. With English on screen and Japanese requested, it found
the en-zh pack, translated into Chinese, and reported success - having been asked for Japanese. The match
is now exact, and a missing direction is reported with the list of what is installed.

**Measured:** with the destination set to "Japanese" and an English page on screen, the route logs
`en->Japanese`, and the human confirmed the online translation into Japanese is correct.

### D38. Telling Chinese from Japanese: what was tried, and what it cost

A mixed Chinese-and-Japanese screen is the hardest case this app has, and the failures are worth
recording because **each fix broke the other direction**.

**Script counting cannot separate the two.** They share Han characters, and Japanese writes much of its
content with them. Every rule built on that is wrong in one of two ways:

- skip every Han-only block and **kanji-only Japanese goes untranslated** - "東京駅" was read as Chinese
  and left alone, which the human reported as "Japanese cannot be translated into Chinese";
- skip none and **Chinese blocks are handed to a Japanese model**, which answers confidently with
  something nobody asked for - reported as "it translates Chinese into Japanese".

**ML Kit language-id is the answer, and it cost a deadlock to find out how to use it.**

It is on-device, its 315 KB model ships inside the AAR, and it is a real statistical model rather than
a character count. The first attempt hung the app: **its Task callbacks are delivered on the main
thread**, and routing ran on the main thread from the result card, so waiting for an answer meant the
main thread waiting on itself. Two changes were needed, and both are load-bearing:

1. **Routing moved to a worker thread.** The result card and the debug entry point no longer decide
   the direction on the thread that draws.
2. **`LanguageIdentifier` refuses to wait on the main thread** and returns "unknown" instead. This is
   the part that matters: a scheduling mistake now degrades to a slightly worse guess rather than a
   frozen screen, and the same mistake will be made again by someone.

It also asks for **possible languages rather than the confident one**: `identifyLanguage` applies a
confidence threshold and answers "und" for short strings, which is what a screen is full of.

**Measured on a mixed screen** - three Japanese blocks and three Chinese ones, without saying which was
which:

    identified:  東京駅=ja  打开设置=zh  新幹線で大阪へ=ja
                 保存更改=zh  今日はいい天気です。=ja  这是一个测试句子。=zh

    result:      东京车站 | 打开设置 | 乘坐新干线前往大阪
                 保存更改 | 今天是个好天气。 | 这是一个测试句子。

Every Japanese block translated, every Chinese block left exactly as it was, including a
four-character one that the character heuristic had never managed.

The character heuristic is kept as the fallback for when the model is unavailable or the main thread
asks, so the app still works without it - just less well.

### D39. Japanese needed a different OCR model, not a better pipeline

"Japanese cannot be translated into Chinese" turned out to be a **recognition** fault. Every layer above
OCR was doing the right thing - correct routing, correct pack, correct placement, correct geometry,
verified numerically - and all of it was being fed nonsense.

The Chinese recogniser was reading Japanese web pages as strings like:

    Cw\一ンリ衣亦4L日生压CUC以下ソ-人

**The kanji were close enough to guess at and the kana were not.** ML Kit ships a separate Japanese
model for exactly this reason, and it is now run **when the first pass shows kana**: the language is
what recognition is for, so the first pass decides, and a second pass is only paid for when there is
Japanese on screen. The better of the two results wins, judged by how much text each one found.

Measured on the same page: the same blocks that read as garbage now read as 千代田区変更, すべて, and
Yahoo! JAPAN, and the number of blocks recognised rose from 20 to 50.

**What this cost was three wrong guesses before the right one:**

1. "the skip rule is wrong" - a real bug, but not this one;
2. "the patch is misplaced" - a real bug in the *diagnostic*, not the code: patches were logged against
   `blocks[index]` while blocks get dropped, so the logged box never matched the logged patch. Chasing
   it produced a padding change that may not have been needed;
3. "not enough pixels" - the OCR clamp was raised from a 1600 px long edge to 2800, which did not help
   either, and stays raised on its own merits.

**The lesson worth keeping** is about which evidence settles what. The thing that finally located this
was pairing each patch with the box it actually came from and printing **the text**. The patch count,
the route, the timings and the geometry were all correct and all irrelevant.

### D39. R8 broke ONNX Runtime's JNI, which killed the accessibility service

**The symptom was "the accessibility service is broken". The cause was R8.**

    JNI DETECTED ERROR IN APPLICATION: java_class == null
      in call to GetMethodID
      from boolean[] ai.onnxruntime.OrtSession.run(...)
    signal 6 (SIGABRT)

ONNX Runtime's native half looks its Java half up **by name**. R8 had renamed those classes, so the
first offline translation aborted the process - and a SIGABRT takes everything with it, including the
accessibility service, which Android then disabled and recorded as crashed. Every subsequent attempt to
use the app failed at the service, which is where the user was looking, while the fault was in a
translation that had run once.

The fix is three lines:

    -keep class ai.onnxruntime.** { *; }
    -keepclassmembers class ai.onnxruntime.** { *; }
    -dontwarn ai.onnxruntime.**

**Why it took so long to find, and the lesson.** Every test in this project ran against a **debug
build, which is not minified**, so the shrinker's mistakes could never appear in testing. The release
APK was built, checksummed, verified to lack the debug hook - and never actually run.

**It is worth being precise about the failure mode too:** the release APK could not be replaced by a
debug build at all, because they are signed with different keys, and Android refused with
`INSTALL_FAILED_UPDATE_INCOMPATIBLE`. `adb install` reported that as a failure that was easy to read as
the familiar "reports failure but worked anyway" quirk of this device, so several rounds of testing
were run against a build that was never installed.

**What is done about it:** the keep rules are in place and were verified on hardware - a minified build
was produced, an offline translation ran, the process survived, and the accessibility service stayed
enabled. Verified statically as well: both shipped APKs contain the ONNX Runtime classes under their
original names.

### D40. The direction is chosen, not guessed, and the OCR model follows from it

The automatic direction was removed at the human's request, and the app is better for it.

**The direction and the OCR model are the same decision.** Which recogniser to run depends on the
language, and the language was previously *detected* - which meant detection happened after
recognition, and recognition needed the answer first. That circularity produced a two-pass scheme: run
Chinese, look for kana, run Japanese, and keep whichever found more text. **The comparison was
backwards**: reading Japanese with the Chinese model produces *more* blocks, because it fragments what it
cannot read, so the broken result won. On a note-taking screen it returned a back arrow, a "Title"
placeholder, a date and two toolbar icons - and never read the Japanese paragraph at all.

With the direction stated by the user, the language is known before anything runs:

| Stated source | Recogniser |
|---|---|
| Japanese | ML Kit Japanese |
| anything else | ML Kit Chinese (which also reads Latin) |

No second pass, no comparison, and no guessing. **The cost is that a screen in a different language than
the one stated is misread** - the model is a Japanese model reading Chinese, and it returns things like
"広按急浮球速一次房幕。". That is the trade an explicit direction makes, and it is why every direction is
listed on the home screen with one tap to change it.

**Removed along the way:** the "automatic" entry in the selector, the kana trigger, and the block-count
comparison. One direction, one model.

Hard constraint 6. The session workspace `C:\Users\zyc\newdshworkplace` is already pure ASCII,
so the repository was created at `C:\Users\zyc\newdshworkplace\screenlens` rather than in the
older non-ASCII workspace. No build output path contains a non-ASCII character.
