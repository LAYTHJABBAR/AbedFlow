# Abed Flow 🎤

A floating voice-to-text bubble for Android, inspired by Wispr Flow.
Tap the bubble in any app, talk naturally, tap again — AI removes filler
words, fixes punctuation, and gives you clean text ready to send.
Works in Arabic and English.

- Package: `com.layth.abedflow`
- Version: 1.4 (versionCode 5), minSdk 26, targetSdk 34
- Pure Java, no Gradle, no AndroidX, no external dependencies
- APK: `~/workspace/your_files/AbedFlow.apk` (~42 KB)

## How it works

1. **Floating bubble** — a draggable mic bubble floats above other apps
   (`SYSTEM_ALERT_WINDOW`, foreground service with microphone type).
   Tap = start dictation, tap again = finish. Long-press = open settings.
   Purple = idle, red = listening, orange = AI is cleaning.
2. **Speech recognition** — Android's built-in `SpeechRecognizer`,
   bound explicitly to Google's recognition service when present
   (on Samsung phones the system default is often Samsung/Bixby voice
   input, which disconnects third-party dictation). Live partial
   transcript shows in a small card while you talk. Language
   selectable in Step 3: Arabic — Iraqi dialect (ar-IQ, default for new
   installs) / Arabic (ar-SA) / English (en-US) / Auto (phone language).
   If ar-IQ is unavailable on the phone, dictation falls back to ar-SA
   for that session with a note on the status card. Dictation is
   **continuous**: Android ends a recognition segment after a few
   seconds of silence, so the app appends each segment and immediately
   restarts listening — pauses don't stop you; only tapping the bubble
   again finishes (10-minute cap). The status card shows elapsed time
   and the accumulated text live. Silence timeouts restart silently;
   transient errors (service disconnected / busy / network) auto-retry
   on a fresh recognizer; hard errors (permission / language) stop and
   salvage everything heard so far.
3. **AI cleanup** — the raw transcript is sent to an OpenAI-compatible
   chat API (DeepSeek by default: `https://api.deepseek.com`,
   model `deepseek-chat`). The prompt removes filler words and false
   starts, fixes punctuation/capitalization, keeps your meaning, tone,
   and language (Arabic stays Arabic, never translated), preserves Iraqi
   dialect words as spoken (شلونك، هسه، ماكو…) instead of converting to
   fusha, and outputs only the cleaned text.
4. **Output / auto-insert** — cleaned text is copied to the clipboard
   automatically (backup). With **Auto-insert** on (default) and the
   accessibility insert service enabled, the text is typed straight
   into the focused field of the app in front, Wispr Flow style, with a
   brief "Inserted ✓" toast — no card tap needed. If no field is
   focused, insert fails, auto-insert is off, or the service isn't
   enabled, a floating preview card appears instead, with **Insert**
   (if the service is enabled), **Copy**, **Share**, and **Close**.
5. **Direct insert** — an AccessibilityService ("Abed Flow text
   insert") appends the text into the focused editable field of the
   front app (existing text is kept, a space separator is added when
   needed). It searches the active window and all interactive windows,
   skipping Abed Flow's own overlays, prefers the input-focused
   editable, and inserts via paste with verification, falling back to
   `ACTION_SET_TEXT`. It only acts right after a dictation finishes
   (auto-insert) or when you tap Insert; it never reads or sends
   screen content.

Fallbacks: no API key → raw transcript. API error/timeout → raw
transcript plus a note on the preview card. Nothing is lost.

## First-run steps

1. Install `AbedFlow.apk` (allow "install unknown apps" if asked).
2. Open **Abed Flow**.
3. Step 1: tap **Allow floating bubble** → turn on "Display over other
   apps" for Abed Flow → go back. Tap **Allow microphone** → Allow.
4. Tap **Enable direct insert** → Accessibility → Installed apps →
   **Abed Flow text insert** → turn on. This is what makes dictation
   type itself into other apps automatically (Auto-insert switch is
   on by default; turn it off in Step 1 if you prefer the preview card
   every time). Samsung: if the switch is greyed out, go to
   Settings → Apps → Abed Flow → ⋮ (top corner) → **Allow restricted
   settings**, then enable it. (Sideloaded apps need this once.)
5. Step 2: paste your DeepSeek API key → **Save settings**.
   (Skip this and it still works with raw transcripts.)
6. Step 3: pick dictation language — speaking Iraqi dialect? Choose
   **Arabic — Iraqi dialect**. For best results add Arabic in Google
   voice typing settings (Settings → General management → Keyboard list
   and default → Google Voice Typing) and download the Arabic language
   pack if offered.
7. Step 4: tap **Start bubble**. Switch to WhatsApp/Gmail/any app,
   tap a text field, tap the bubble, talk, tap again — the cleaned
   text appears in the field by itself.

Note: Samsung phones may need "Abed Flow" excluded from battery
optimization (Settings → Apps → Abed Flow → Battery → Unrestricted)
so the bubble service isn't killed in the background.

Troubleshooting dictation: v1.1 already prefers Google's recognition
service automatically. If dictation still fails, make Google the
default voice input: Settings → General management → Keyboard list
and default (or Voice input) → set **Google Voice Typing / Speech
Services by Google** as the default, and make sure the Google app is
updated. Also check the phone has internet (or the offline language
pack downloaded in Google voice typing settings).

## Getting a DeepSeek API key + cost

1. Go to https://platform.deepseek.com and sign up / log in.
2. Open **API Keys** → **Create new API key** → copy it (starts `sk-`).
3. Paste it in Abed Flow Step 2 and save. The key is stored only in
   the app's private storage on your phone.

Cost note: DeepSeek is **cheap but not truly free forever**. New
accounts have historically received some free credit; after that it's
pay-as-you-go. Cleanup calls are tiny (a few hundred tokens), so a
small top-up (e.g. $2–5) typically covers thousands of dictations —
check current pricing at https://api-docs.deepseek.com/quick_start/pricing

Want a different/free provider? Step 2 has **API base URL** and
**Model** fields — point them at any OpenAI-compatible endpoint
(e.g. Groq, OpenRouter free models, a local server) and paste that
provider's key instead. The app appends `/chat/completions` to the
base URL automatically.

## Privacy

- Your **voice** is handled by Android's speech recognition service
  (on most phones that's Google; it may process audio on-device or in
  Google's cloud depending on your phone's settings and whether the
  offline language pack is downloaded). Abed Flow itself never records
  or stores audio files.
- Only the **transcript text** is sent to your AI provider (DeepSeek by
  default), and **only if you entered an API key**. No key = nothing
  leaves the phone except whatever the speech service does.
- The API key and settings are stored locally only; the app has no
  analytics, no ads, no tracking.
- The accessibility insert service does not read your screen; it only
  looks for the focused text field and writes into it right after a
  dictation (auto-insert) or when you tap Insert.

## Permissions

`RECORD_AUDIO`, `SYSTEM_ALERT_WINDOW`, `INTERNET`,
`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`,
`POST_NOTIFICATIONS`. Nothing else.

## Build

```bash
cd ~/workspace/abed-flow-app && ./build.sh
```

Manual toolchain (same as Abed Scores / AbedPrayer):
aapt2 → javac → d8 → zipalign → apksigner, using
`~/workspace/android-build/` (JDK 17 + SDK 34). Signed with the same
debug keystore convention (`debug.keystore`, alias `androiddebugkey`).
Output: `AbedFlow.apk` in this folder; copy to `~/workspace/your_files/`.

## Source layout

- `src/com/layth/abedflow/MainActivity.java` — setup wizard + settings
- `src/com/layth/abedflow/BubbleService.java` — bubble, recognition, preview card
- `src/com/layth/abedflow/CleanupClient.java` — OpenAI-compatible cleanup call
- `src/com/layth/abedflow/InsertService.java` — accessibility direct insert
- `src/com/layth/abedflow/Prefs.java` — local settings

## Changelog

- **1.4 (versionCode 5)** — Iraqi dialect support: Step 3 now offers
  **Arabic — Iraqi dialect (ar-IQ)** (default when no language was ever
  chosen; existing saved choices are kept), Arabic (ar-SA), English
  (en-US), Auto. Recognition intent sets `EXTRA_LANGUAGE` +
  `EXTRA_LANGUAGE_PREFERENCE` with fallback allowed; if ar-IQ is
  unsupported/unavailable on the phone, the session falls back to ar-SA
  with a status-card note. Cleanup prompt now explicitly preserves Iraqi
  dialect (شلونك، هسه، أريد، ماكو، هواية) — no fusha conversion, no
  translation, mixed Arabic/English stays mixed.

- **1.3 (versionCode 4)** — Automatic insert (Wispr Flow behavior):
  new **Auto-insert text** setting in Step 1, default ON. After
  dictation + cleanup, text is typed straight into the focused field
  of the front app with an "Inserted ✓" toast; clipboard backup kept.
  Falls back to the preview card (with a note) when no field is
  focused or insert is refused; card shows a one-time hint when the
  accessibility service isn't enabled. Insert targeting hardened:
  searches active + all interactive windows skipping Abed Flow's own
  overlays (config now has `flagRetrieveInteractiveWindows` +
  `flagIncludeNotImportantViews`), prefers input-focused editable,
  falls back to a lone editable field, appends with space separator,
  paste-with-verification then `ACTION_SET_TEXT` fallback, cursor to
  end. Same package + keystore, installs over 1.2 keeping settings.

- **1.2 (versionCode 3)** — Continuous dictation: keeps listening
  until you tap the bubble to stop, instead of ending after a few
  seconds of silence. Each recognition segment is appended to an
  accumulated transcript and the next segment auto-restarts (~300 ms
  gap); silence timeout / no-match errors restart silently. Status
  card shows elapsed time + live accumulated text. AI cleanup runs
  once, on the full transcript, when you tap stop. Guards: 10-minute
  cap, and stops with salvage after 5 consecutive immediate failures
  (restart-loop protection). Longer silence tolerance extras (3 s).
  Same package + keystore, installs over 1.1 keeping settings.
- **1.1 (versionCode 2)** — Fix "Dictation error (11)"
  (ERROR_SERVER_DISCONNECTED) seen on Galaxy Z Fold7: bind explicitly
  to Google's recognition service instead of the Samsung/Bixby system
  default; reuse one recognizer instance instead of destroy/recreate
  per tap; auto-retry once (fresh recognizer, next candidate service)
  on disconnected/busy/network errors; salvage partial transcript on
  error or if the service never answers after tap-to-finish (4 s
  watchdog); friendly error messages instead of raw codes. Same
  package + keystore, installs over 1.0 keeping settings.
- **1.0 (versionCode 1)** — First release.

## Known limits

- Speech recognition quality/language packs depend on the phone's
  Google voice typing. Arabic offline may need the Arabic pack
  downloaded in Google voice typing settings; otherwise it needs
  internet. Continuous dictation restarts recognition segments
  automatically, so a word spoken exactly during the ~300 ms restart
  gap could occasionally be missed.
- No streaming cleanup — text appears after you finish talking.
- Insert tries paste first, then `ACTION_SET_TEXT` (append); a few
  apps with custom text fields may accept neither — the preview card
  + clipboard paste always works as fallback.

## v2 ideas

- Whisper (local or API) for better Arabic/dialect accuracy.
- Custom dictionary (names, terms) passed into the cleanup prompt.
- Per-app tone (formal for Gmail, casual for WhatsApp) via the
  accessibility service knowing the foreground app.
- Command mode: "reply that I'll be late" → drafted reply.
- Bubble auto-hide in chosen apps; start-on-boot toggle.
- History of recent dictations.
