# Device notes

Raw `adb` output for every device tested. Append; do not rewrite history.

---

## Device 1 - "Orange 6" - audited 2026-09-17

### Identity: this is a vivo / iQOO device, NOT an OPPO / OnePlus device

The brief describes the reference device as "an OPPO / OnePlus ColorOS phone" that the user calls
"Orange 6", and risk R1 says the name is ambiguous: *ColorOS 6* would be Android 9 / API 28,
while *OriginOS 6* would be Android 16 / API 36.

**Measured answer: it is OriginOS 6 on Android 16 / API 36.** The "Orange" in the user's name
is short for **OriginOS**, not ColorOS. Every ColorOS-specific instruction in the brief is
therefore inapplicable and has been rewritten for OriginOS (see README).

### Raw output

    $ adb devices -l
    List of devices attached
    10AD5M2KB7000Y3        device product:PD2302 model:V2302A device:PD2302 transport_id:1

    $ adb shell getprop ro.build.version.sdk
    36
    $ adb shell getprop ro.build.version.release
    16
    $ adb shell getprop ro.build.version.security_patch
    2026-07-01
    $ adb shell getprop ro.product.cpu.abi
    arm64-v8a
    $ adb shell getprop ro.product.cpu.abilist
    arm64-v8a,armeabi-v7a,armeabi
    $ adb shell getprop ro.build.display.id
    PD2302C_A_16.3.11.0.W10
    $ adb shell getprop ro.product.brand
    vivo
    $ adb shell getprop ro.product.manufacturer
    vivo
    $ adb shell getprop ro.product.model
    V2302A
    $ adb shell getprop ro.build.fingerprint
    vivo/PD2302/PD2302:16/BP2A.250605.031.A3/compiler260723103301:user/release-keys

    $ adb shell getprop ro.vivo.os.build.display.id
    OriginOS 6
    $ adb shell getprop ro.vivo.os.version
    16.0
    $ adb shell getprop ro.vivo.internet.name
    iQOO Neo8 Pro
    $ adb shell getprop ro.vivo.product.series
    IQOO
    $ adb shell getprop ro.vivo.product.platform
    MTK6985
    $ adb shell getprop ro.vivo.oem.name
    PD2302C_CN-ZH_FULL_SC_NULL
    $ adb shell getprop persist.vivo.product.lastversion
    PD2302C_A_14.1.9.18.W10.V000L1
    $ adb shell getprop sys.vivo.project.ramsize
    16
    $ adb shell getprop persist.vivo.disable.cngms
    yes

    $ adb shell wm size
    Physical size: 1260x2800
    $ adb shell wm density
    Physical density: 560

Note `ro.vivo.os.name` reports `Funtouch` while `ro.vivo.os.build.display.id` reports
`OriginOS 6`; vivo ships the same base under both names depending on market.

### Summary

| Field | Value |
|---|---|
| Marketing name | iQOO Neo8 Pro (model V2302A / PD2302) |
| Brand | vivo |
| ROM | OriginOS 6 (Funtouch 16.0) |
| Android | 16 |
| **API level** | **36** |
| Security patch | 2026-07-01 |
| SoC | MediaTek MTK6985 (Dimensity) |
| RAM | 16 GB |
| ABI | arm64-v8a (plus armeabi-v7a, armeabi) |
| Screen | 1260 x 2800 px @ 560 dpi |
| Serial | 10AD5M2KB7000Y3 |

### Consequence: capture path is decided

API 36 is >= 34, so **both** API branches in brief section 3 apply:

1. **Primary capture path: `AccessibilityService.takeScreenshot()`** - available since API 30,
   needs `android:canTakeScreenshot="true"` in the accessibility-service XML, and shows no
   per-use consent dialog. System rate limited to roughly one call per 0.3 s
   (`ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT`), which suits long-press capture and caps
   real-time mode at low FPS.
2. **MediaProjection rules are the strict API >= 34 variant**: a mediaProjection-type foreground
   service must declare `FOREGROUND_SERVICE_MEDIA_PROJECTION`, and **a fresh user consent is
   required for every capture session**. Because of that, MediaProjection is implemented as the
   user-selectable fallback only, not as the default.

`minSdk` is 26, so the MediaProjection path still has to exist for older devices, but on this
hardware it is never exercised by default.

### Screen size consequence

1260 x 2800 at 560 dpi. The long edge is 2800 px, so the brief's 1600 px downscale cap (section
4.1) removes about 43% of each dimension before OCR - a worthwhile saving, and it keeps the
device well under the "never OCR a full-resolution 1440p bitmap" rule.

---

## Correction to the brief: this device HAS Google Play Services

The brief's hard constraint 2 states as its factual premise:

> The reference device has no Google Play Services and no Google Play Store.

**That premise is false on the actual hardware.** Measured 2026-09-17:

    $ adb shell dumpsys package com.google.android.gms | grep versionName
        versionName=26.33.32 (260400-974685114)
        User 0: ... installed=true hidden=false ... enabled=0 ...   (enabled=0 = DEFAULT = on)

    $ adb shell dumpsys package com.android.vending | grep versionName
        versionName=40.1.20-23 [0] [PR] 614033715

    $ adb shell ps -A | grep -E 'gms|vending'
    u0_a163   3123  ... S com.google.android.gms
    u0_a163  19533  ... S com.google.android.gms.unstable
    u0_a161  23100  ... S com.android.vending
    u0_a161  23198  ... S com.android.vending:background

Google Play Services 26.33.32 and Play Store 40.1.20 are installed **and running**. A further
~20 Google packages are present (`com.google.android.gsf`, Maps, YouTube, Docs, AR Core,
googlequicksearchbox, Bard/Gemini, etc.) out of 560 total packages.

What does **not** work yet is network reachability:

    $ adb shell ping -c 2 -W 3 www.google.com
    2 packets transmitted, 0 received, 100% packet loss, time 1028ms

So: the runtime is present, the path to Google's servers is not (expected on a mainland China
network without a tunnel). This directly answers brief section 13 question 9 ("Can Google Play
Services be installed on the reference device at all?") - **they are already installed.**

This is recorded as a factual correction, not as a decision. The ML Kit question it reopens is
tracked in `DECISIONS.md`.

Note also `persist.vivo.disable.cngms=yes`, and that `pm list packages -d` reports a
`Shell does not have permission to access user 666` error - this ROM runs additional user
profiles (666, 999) that shell cannot enumerate.

---

## OriginOS trap: app-level logcat is silently dropped

Discovered while trying to verify M2, and it invalidated a whole verification method.

    $ adb logcat -d | measure            -> 0 lines
    $ adb logcat -d -b all | measure     -> 6237 lines
    $ adb shell log -p i -t Probe "hi"   -> found in logcat afterwards
    # but Log.i("ScreenLens", ...) from the app itself: never appears

So `adb logcat` is not broken, and logcat is not empty - but **log lines written by this app do
not arrive**. The shell's own log lines do. This ROM ships `persist.sys.vivolog.state=off` and
filters third-party app logging out of the main buffer.

Consequence for this project: **do not build any acceptance test around `Log.i` on this device.**
The app therefore records every trigger event to `files/trigger_events.log` in app-private
storage, which is read back with `adb shell run-as com.screenlens cat files/trigger_events.log`.
That is exact, countable, and immune to the ROM's log filtering. Logging is kept as well so the
same code paths remain debuggable on devices that do not suppress it.

A second, independent signal that the trigger fired: the toast window appears in logcat as
`viewroot_draw_event: [VRI[Toast,type=2005],reportDrawFinished ...]`, which is emitted by the
system rather than by the app and therefore does survive.

## Overlay window geometry is inset by the status bar

Measured on the running bubble:

    mAttrs={(0,933)(196x196) gr=TOP START ... ty=APPLICATION_OVERLAY
    fl=NOT_FOCUSABLE NOT_TOUCH_MODAL HARDWARE_ACCELERATED
    Frames: parent=[0,126][1260,2800] frame=[0,1059][196,1255]

The layout coordinates are (0, 933) but the real on-screen frame is y 1059..1255, because the
window is inset by the 126 px status bar (`rootViewInsets`). An automated test that presses at
the layout coordinates hits empty space and silently proves nothing - which is exactly what
happened here before the frame was read back.

`tools/m2_longpress_acceptance.ps1` therefore re-reads `type=2038` from `dumpsys window windows`
for every app and derives the press point from the reported frame, since an immersive app changes
the parent frame and moves the bubble.

## Confirmed on this device

- `Window{... type=2038}` with `appop=SYSTEM_ALERT_WINDOW` - the overlay is real and permitted.
- `isForeground=true foregroundId=1 types=0x40000000` - `0x40000000` is
  `FOREGROUND_SERVICE_TYPE_SPECIAL_USE`, accepted by this ROM.
- `adb shell am start-foreground-service` is rejected with
  `Error: Requires permission not exported from uid ...` because the service is (correctly)
  `android:exported="false"`. Tests must drive the real UI instead; that is a feature, not a bug.

## Accessibility on this ROM: registration, and what force-stop does

Two traps, both measured on 2026-09-18.

**1. The accessibility settings UI does not list third-party services.** After the service was
correctly declared (`exported="true"`, verified with `aapt2 dump xmltree`) and bound by the
system, OriginOS's accessibility list never showed it at any scroll position, while ~20 other
apps' services were listed. The platform does know about it - the app reports this itself:

    $ adb shell run-as com.screenlens cat files/accessibility_inventory.txt
    package=com.screenlens
    total_installed_services=20
    OURS com.screenlens/com.screenlens.service.ScreenLensAccessibilityService capabilities=128
    our_service_count=1

So on this ROM, do not trust the vendor settings UI as the test for "is my service registered".
Enablement that works:

    adb shell settings put secure enabled_accessibility_services \
        com.screenlens/com.screenlens.service.ScreenLensAccessibilityService
    adb shell settings put secure accessibility_enabled 1

enabled=0 in adb output means DEFAULT (on), not disabled - `enabled=0` is not "off".

**2. `adb shell am force-stop <pkg>` clears accessibility enablement.** After a force-stop both
secure settings read back `null` and `0`, the service instance is gone, and every capture fails
with "source unavailable" for a reason unrelated to the code under test. Re-assert the two
settings after any force-stop.

**3. A frozen app keeps rendering a stale frame that no longer accepts input.** OriginOS logged
`am_app_frozen: [0,10651,com.screenlens,from fast_freezer]`. Afterwards the Compose UI was still
on screen and `uiautomator` could still read it, `input tap` was still delivered to the window
(`input_interaction` in logcat), the button was reported `clickable="true" enabled="true"` - and
nothing happened, with no service-start event. `am force-stop` + relaunch fixed it instantly.
When a tap on a Compose button produces no reaction on this ROM, suspect a frozen process before
suspecting the click handling. This is the brief's R-something ROM-kill warning showing up in
practice.

## The phone's VPN uses a fake-IP range, and some connections fail

Observed in logcat while testing M6:

    10:26:47 W System.err: java.net.ConnectException: Failed to connect to kernelapi.vivo.com.cn/198.18.0.39:443
    10:44:30 W System.err: java.net.ConnectException: Failed to connect to loc.map.baidu.com/198.18.0.92:443
    10:54:00 W System.err: failed to connect to /198.18.0.104 (port 443) ... ECONNREFUSED

`198.18.0.0/15` is the benchmarking range that proxy tools reuse as a fake-IP pool. So the tunnel
is active and traffic is being routed into it, but some destinations fail. This did **not** affect
the DeepSeek request, which completed in 1306 ms - which is consistent with DeepSeek being directly
reachable from mainland China anyway.

Worth knowing because a failed request during testing could be a tunnel artifact rather than an app
bug; check whether the destination is one that needs the tunnel at all.

## OPEN BLOCKER: Compose buttons in this app do not respond to injected taps

Observed 2026-09-18 while trying to verify M7. Recorded because it blocked verification and the
evidence is worth keeping.

Symptom: `adb shell input tap` on any Compose `Button` in ScreenLens does nothing at all - no
state change, no crash, no log.

What was measured:

| Check | Result |
|---|---|
| Swipe in our app (e.g. 630,2000 -> 630,900) | **works** - the page scrolls |
| Tap on a row in the Settings app | **works** - navigates |
| Tap on any button in our app | **fails** |
| Tap on a top-area button and a bottom-area button in our app | both fail (not a region problem) |
| App process id before/after a tap | unchanged - it does not crash |
| Soft keyboard shown? | `mInputShown=false` - not covering anything |
| `AlertDialog` open in our app? | no dialog window exists |
| Overlay permission / accessibility service | granted and bound (`[OK]`) |
| OriginOS frozen the process? | yes, intermittently, but swipes prove it was responsive |
| Remove the M7 `AnswerSection` (the only UI change) and rebuild | **still fails** - not an M7 regression |
| Clean `uninstall` + `install` | **still fails** - not a corrupted install |
| `input tap`, `input touchscreen tap`, `input swipe x y x y 80`, `input motionevent DOWN/UP` | all fail |
| Reboot the phone | **still fails** |

The same injection methods worked earlier in the same session: the M2 bubble long-press, the M5
Download button, and the M6 preset / key field / Save / Translate buttons were all driven this way
successfully. So the capability existed and then stopped.

Not explained. The most useful next step is probably to test a **release build** (to rule out
debug-build instrumentation) and, if that also fails, to drive the app through a debug-only
intent entry point instead of the UI, since the UI path is not testable in this state.

## Overlay window geometry: measured, not assumed (in-place rendering, S0)

The in-place renderer draws through a `TYPE_APPLICATION_OVERLAY` window. The question that had to be
answered before writing any of it: **does that window's coordinate origin match the screen's?**

Measured 2026-09-18 by drawing markers at known view coordinates and reading back where the window
actually landed:

    display       : 1260 x 2800
    overlay view  : 1260 x 2674      <- NOT the display height
    overlay origin: (0, 126)         <- NOT the origin

A marker placed at view y=1000 appeared at screen y=1128, against a predicted 126 + 1000 = 1126.
(The 2 px difference is the scan's step size, not a real discrepancy.)

**So the window is inset by the 126 px status bar even with
`FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS` set**, and the mapping is a pure translation:

    screenY = viewY + originY(126)
    screenX = viewX + originX(0)

Two consequences worth keeping:

1. **No scaling is involved.** The view is 1:1 with the display; it is merely shifted down and
   therefore shorter. Converting a capture coordinate to a view coordinate is a translation, not a
   scale.
2. **The top 126 px cannot be drawn on at all.** Text recognised in the status bar region cannot be
   replaced. In practice OCR of the status bar is mostly clock and battery noise, so this is
   acceptable - but it is a real limitation, not an oversight.

## An accessibility service only receives the events its config declares (2026-09-18)

Patches from an in-place translation used to survive a scroll indefinitely. The cause was not the
clearing logic: **the service was subscribed to `typeWindowStateChanged` only**, so it was never told
about scrolling at all.

    android:accessibilityEventTypes="typeWindowStateChanged|typeViewScrolled"

Two things about this are worth remembering:

1. **The config is read when the service is bound, not when the app starts.** Editing the XML, pushing
   a new APK and re-setting `enabled_accessibility_services` to the same value changes nothing - the
   service stays bound with its old event types. It has to be forced to rebind, and the reliable way is
   `am force-stop` (which clears the enablement) followed by re-enabling. `dumpsys accessibility`
   prints the bound event types, which is how the discrepancy was found:

       Bound services:{Service[label=ScreenLens ..., eventTypes=TYPE_WINDOW_STATE_CHANGED, ...]}

2. **A whole build was wasted because of how the harness runs code.** The edit to the XML and the
   rewrite of the controller were submitted in one program; the controller rewrite had a syntax error,
   so the program was rejected *before executing anything* - including the XML edit. The controller was
   then written correctly on its own and the XML was never re-applied. Nothing about the build
   indicated this; the fault only showed up as a feature that silently did nothing.

## Device 2 - _none yet_

A second physical device has not been provided. The brief's test matrix (section 10) wants
several rendering paths exercised; a single device covers only this ROM.
