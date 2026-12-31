# Fluffy Pilot v1.3 — Crash Fix + Real Gemini Ultra-Cute Voice

**Developer:** PHONK FX (Mayank Vishwakarma)  
**Compatibility:** Android 8.0+ (API 26–37) · Universal (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`)

## Critical Fixes in v1.3

### 1. Fixed 1-Second App Crash on Every Button Click
- **Root cause fixed:** When a Gemini API key was active and Gemini TTS fell back to on-device voice (offline / HTTP error / timeout), `TextToSpeech` was created on a background thread without a `Looper`, throwing an uncaught `RuntimeException` and crashing the app ~1 second after tapping almost any button (`Selfie`, `Torch`, `Mute`, `Wi-Fi`, `Battery`, `Test cute voice`, etc.).
- **Main-thread voice & fallback engine:** All `TextToSpeech` initialization, playback, stopping, and shutdown now run strictly on the main UI thread inside full exception guards.
- **Hardened UI & background workers:** Guarded `ControlActivity`, `ModelSettings`, `PipSettings`, `ChatHome`, `SystemActions`, `LiquidGlass`, `Compat`, and `SelfieCaptureActivity` against null system services, `RejectedExecutionException`, dead-activity callbacks, and API 26–28 `Settings.Panel` compatibility.
- **Local Crash Diagnostics:** Added **Settings › Stability & diagnostics › Last crash report** (100% local, zero telemetry) so any future device-specific crash is captured cleanly and can be copied with one tap.

### 2. Fixed Real Gemini Ultra-Cute Voice (`Leda` / `Aoede` / `Zephyr` / `Kore`)
- **Removed 1.5s audio cutoff:** Full spoken sentences now play completely instead of stopping after 1.5 seconds.
- **Dynamic sample-rate & WAV handling:** Uses `USAGE_MEDIA`, parses `rate=...` dynamically from Gemini's `mimeType`, handles both `inlineData` and `inline_data`, and skips WAV headers cleanly.
- **Multi-model TTS fallback:** Automatically tries `gemini-2.5-flash-preview-tts`, `gemini-2.5-flash-tts`, and `gemini-2.5-pro-preview-tts` and remembers whichever model succeeds first.
- **Key whitespace cleanup & longer timeouts:** Trims accidental spaces/quotes/newlines from pasted API keys and raises network timeouts (`12s` connect / `30s` read).
- **Live Voice Status & Real Error Reporting:** **Settings › Ultra-cute voice** now shows whether a Gemini key is active, playing real Gemini `Leda`, or the exact HTTP/API error returned by Google.

## Included Features
- **GitHub Auto-Updater** (with ZIP magic-byte & SHA-256 verification)
- **One-Tap Quick Actions Bar** (Selfie, Torch, Mute, Wi-Fi, Battery, Setup Video, Update)
- **Built-in 9-Step Setup Video** with real Gemini Leda narration
- **Zero API keys stored** in the APK or repository

## Integrity
- Signed with V1 + V2 + V3 APK signatures and `zipalign -p -f 4`
- Verified with `apksigner verify --min-sdk-version 26` and `aapt2 dump badging`
- Checksums published in `SHA256SUMS.txt`
