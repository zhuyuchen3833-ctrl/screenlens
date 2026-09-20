# What ScreenLens can actually do

Everything below was exercised on the reference device (vivo iQOO Neo8 Pro, OriginOS 6, Android 16,
API 36). Where a number is quoted it was measured, not estimated. Items that are built but unverified,
or simply absent, are listed at the end rather than being implied.

## The core loop

Point the phone at any app, trigger ScreenLens, and the foreign text on screen is read, translated, and
either shown in a card or painted over the original text in place.

## 1. Two trigger modes, chosen by the user

| Mode | Behaviour |
|---|---|
| **Self-directed** (default) | Nothing happens until asked. A floating bubble is long-pressed to read the screen once. Lowest battery cost, and the only mode where a request is sent because the user decided to send it. |
| **Real-time** | A throttled loop watches the screen, notices when text changes, and recognises only the changed region. First enable shows a warning covering battery, heat, request volume, and the fact that this is not live subtitling. |

The floating bubble is draggable, snaps to the nearest edge, and does not take touches outside itself.
**80 out of 80 long-presses** fired across Chrome, WeChat, Quark and Xiaohongshu.

## 2. Reading the screen

- Capture through `AccessibilityService.takeScreenshot()` (API 30+), no per-use consent dialog.
- Full 1260 x 2800 frame, downscaled to a **1600 px long edge** before anything else touches it.
- Measured: **80-254 ms** per capture.
- A fully black frame is detected and explained as a secure window rather than shown as empty.

## 3. Recognising text

- ML Kit Text Recognition v2, bundled Chinese model, which also reads Latin. No network, no model
  download.
- Per block it returns the text, an axis-aligned box, a confidence where the engine provides one, and
  a detected script (Han / Latin / Japanese / Korean / mixed / unknown).
- Measured: Chinese settings screen **17 blocks in 301 ms**; an English paragraph returned
  **verbatim** in 147 ms.

## 4. Translating

- Any OpenAI-compatible endpoint: the user supplies base URL, key and model. Presets for DeepSeek,
  Moonshot, SiliconFlow and DashScope are convenience only.
- **Streaming** - text appears as it arrives.
- A **persistent LRU cache** keyed by normalised text, source language, target language and engine, so
  identical text is never translated twice.
- Measured: **1306 ms** and **one** upstream request, 109 characters sent, for a whole Chinese screen.
- Errors are specific: a rejected key, a wrong path, a rate limit and a timeout each say what they are.

## 5. Working out the language

- **The source language is detected, not configured.** Script counting over the recognised blocks
  decides between Chinese, Japanese, Korean and English; the counts are shown so the decision can be
  checked rather than trusted.
- **One preference, not a direction.** The user says which language they want to read. If the screen is
  already in it, the other direction is used instead of doing nothing.
- **The offline pack is chosen by direction rather than by hand.** A hand-picked pack is silently wrong
  when the screen changes language, and the model still produces fluent text, so the failure looks like
  a bad translation rather than a wrong setting.
- **The two engines offer different freedom, and the interface says so.** Online is a language model,
  so both ends are free text: the source may be pinned or left as `auto`, and the destination can be
  any language written any way. Offline is one fixed direction per pack, so there the interface reports
  which pairs exist ("English ⇄ 中文") instead of offering a choice it cannot honour.
- Detection can be switched off for anyone who wants to pin the direction.
- **Limitation:** languages sharing a script cannot be told apart. Spanish, French and German are all
  reported as English, because script counting is all this does.

### Bringing your own model pack

A pack obtained elsewhere can be imported from a folder: the encoder, decoder, both SentencePiece
models and `vocab.json` are matched on the words in their filenames, so nothing has to be renamed and
a downloaded export's `onnx/` subfolder is walked automatically. The requirements are shown in the app
before the button, because a folder that does not meet them does not fail - it loads and then translates
badly, which reads as a poor model rather than a bad import.

**The one thing that must be right is the folder name**, which has to be `source-target` such as
`en-zh`. It is the only fact about a pack that cannot be read out of the files: the tokeniser knows the
vocabulary, not the language it belongs to.

**Check the decoder size.** A pack whose target is Chinese needs roughly 180 MB for the decoder alone. A
much smaller one is a truncated export that loads without complaint and then produces fluent nonsense
instead of an error - which is exactly what `Xenova/opus-mt-en-zh` does.

## 6. Replacing the text in place

With **"Replace the text on screen"** enabled, the translation is painted where the original text was,
rather than shown in a card.

- One non-touchable overlay window draws every patch in a single pass.
- Each patch is filled with the **colour sampled from the text it covers**, so it blends into the
  interface instead of looking like a highlighter.
- Text colour is chosen black or white from that background's luminance.
- Font size is **binary-searched** for the largest size that fits, starting from the original block's
  per-line glyph height. CJK text breaks between characters; Latin breaks between words.
- Patches are grown 10% past the recognised box so no sliver of the original survives at the edges.
- Measured: **21 patches, 1.7 s**; on the real long-press path over a third-party screen,
  **14 patches in 974 ms**.
- The overlay **removes itself as soon as the foreground app changes**, because a stale translation
  looks authoritative while describing something that is no longer on screen. There is also a manual
  clear button, and turning the switch off clears it.

## 6. Answering questions

A separate, off-by-default pass that asks the model to answer a question rather than translate it.

- Behind a **privacy notice** that names the exact endpoint and is shown before the feature can be
  enabled; it can never be switched on silently.
- A conservative detector decides whether something looks like a question and **reports its reasoning**
  (question mark, interrogative word, multiple-choice layout). A manual "answer now" exists for what
  the heuristic misses.
- A request gate enforces **unique text only** and **at most 6 requests per minute**.
- The answer is rendered **separately from any translation**, labelled AI-generated with the model and
  latency, next to the source text it came from, with "Explain more" and "Why" follow-ups.
- Measured: the gate refused while disabled (**0 requests sent**); the detector scored a real
  multiple-choice question at **1.0** and a plain statement at **0.0**; one live request returned
  **"A. Paris"** in 835 ms.

## 7. Offline model packs (machinery)

- A versioned JSON catalogue with a configurable base URL and per-file SHA-256.
- **Resumable** downloads over HTTP `Range`, and **checksum verification before anything counts as
  installed**.
- Measured: a real 53 MB artifact **resumed from 37,383,985 bytes** and completed with a matching hash;
  a deliberately wrong declared hash was **rejected and the corrupt file deleted**.

## 8. History

- Every result kept locally with search, star and delete.
- Each entry is badged **sent online** or **on device**, so it is visible at a glance which results left
  the phone.

## 9. Diagnostics

Live permission state, the device audit from M0, and - in real-time mode - measured rather than claimed
numbers: loop rate, the rate that actually produced a recognition, per-pass cost, and what changed.

## 10. The interface

- **A dark control surface.** The app draws on top of other apps, so a bright panel next to arbitrary
  content reads as an intrusion; the palette is near-black with a single cool accent that always means
  "this is live", never decoration.
- **A home screen with three jobs**: is it ready (four status lights), what happens when I press it
  (mode, engine, bubble, in-place switch), and where is everything else.
- **Six secondary screens** reached from the home screen: reading and translation, model packs,
  question answering, history, permissions, and device diagnostics. Each carries exactly one concern,
  so the answer to "is it working" no longer sits at the same level as a download retry policy.
- **The engine is chosen where it is used.** Online or offline is picked on the home screen beside the
  bubble button, because that choice changes what the bubble does, whether anything leaves the device,
  and whether it works at all without a network.
- Values that are measurements - latencies, frame rates, counts - are set in a monospace face, so a
  changing number does not jitter and is obviously a measurement.

## 11. Practical details

- **Simplified Chinese and English** interfaces; the code and source strings are English, with
  translations as resources.
- Signed release APK, **44 MB** with R8 shrinking, and the debug-only test hook verified absent from it.
- No key or keystore is committed; release signing reads a gitignored properties file.
- Screenshots are never written to storage unless debug frame saving is switched on.

## What it cannot do

- **Offline packs are not hosted.** The engine, tokenizer and ONNX inference work in both directions
  and are measured, but no catalog is published, so installing a pack means pushing files onto the
  device by hand.
- **The non-Google OCR floor is a stub**, so OCR currently requires Google services in practice.
- **It cannot reflow.** It draws over the original layout instead of displacing content the way a
  browser does, so a translation longer than its box has to shrink to fit.
- **The top 126 px cannot be drawn on** - an overlay window is inset by the status bar.
- **FLAG_SECURE screens return black**; no non-root app can capture them.
- **Icons are sometimes read as text** (a back arrow as the kana く, a hamburger menu as 三).
- **Real-time mode recognises but does not translate** - translating every changed region would send
  unbounded requests, and gating it is still to do.
- **Some original text remains faintly visible through a patch.** Reviewed and accepted.
- **Not store-ready**: accessibility plus overlay plus screen capture is a combination stores review
  harshly, so v1 targets sideloading.
- **Only one physical device** was ever tested, so nothing in the brief's cross-device matrix was
  exercised.
