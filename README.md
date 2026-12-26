# DREAM AI — Android Voice & Chat Assistant

DREAM AI is an offline-first Android voice assistant and AI chat app built with Kotlin, Jetpack Compose, Room, a foreground speech service, and an on-device layered 2D illustrated avatar rendered directly in Compose Canvas (the previous Three.js/WebGL 3D avatar remains bundled behind a default-OFF experimental rollback toggle). The visible app brand is DREAM AI; internal package IDs (`com.pooja.ai`), database identifiers and the bundled `pooja_avatar.glb` asset path are kept unchanged for upgrade compatibility.

Current app version: **5.4.0 (real offline AI brain — llama.cpp on-device inference)** — release: <https://github.com/drgshraaz-hash/POOJA-AI-Android/releases/tag/v5.4.0-offline-ai-brain>

- Repository: <https://github.com/drgshraaz-hash/POOJA-AI-Android>
- Releases / APK downloads: <https://github.com/drgshraaz-hash/POOJA-AI-Android/releases>

## Features

### Offline AI Brain — real on-device llama.cpp (v5.4.0)
- **Real native engine, not a mock:** `app/src/main/jniLibs/arm64-v8a/libdream_llama.so` bundles llama.cpp (commit `525dba5653262812d0a607e9ef1d81a9c74a2fee`, Dec 2026) + ggml built for Android arm64-v8a with `-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16` and `-fPIC`, linked with `app/src/main/cpp/llama_jni.cpp` and the Termux/Android `libc++_shared.so`. Sources, CMake project and reproducible build script are under `app/src/main/cpp/` and `scripts/build-llama-android.sh`.
- **Streaming local conversation:** `LlamaCppEngine` performs real token generation off the main thread through JNI, streams UTF-8-safe tokens to the chat UI, supports Stop/cancel through llama.cpp's abort callback, and frees native model/context memory after every request. Hindi/Hinglish ChatML prompts and Devanagari/emoji output are supported.
- **GGUF model manager:** import from Android storage (SAF), manual download from direct URLs with progress/cancel, optional SHA-256 verification, GGUF magic/size validation, real RAM/storage preflight checks, model list with name/size/status, switch active model, and delete. Files stay in app-private storage. Models are **never auto-downloaded** and no multi-gigabyte model is bundled in the APK.
- **Curated manual presets:** Qwen 2.5 1.5B Instruct (Q4_K_M, ~1.04 GB, SHA-256 `6a1a2eb6…9407e`), Qwen 3 1.7B (Q4_K_M, ~1.03 GB, SHA-256 `b139949c…1897`), and Qwen 2.5 0.5B Instruct (Q4_K_M, ~469 MB, SHA-256 `74a4da8c…a9db`). Tapping a preset only fills the URL/SHA fields; the user explicitly starts the download.
- **Inference settings:** temperature (0–1.5) and context length (1024 / 2048 / 4096 tokens) persisted in Settings.
- **Routing modes:** `LOCAL` (DREAM Personal AI only), `CLOUD` (Gemini/DeepSeek/Custom), `AUTO` (local first when ready, then configured cloud fallback only if nothing was streamed yet), and the **Local AI Only** privacy lock that blocks all cloud and web-search requests and refuses attachments.
- **Persistent memory:** existing Room memory store keeps explicit user memories and preferences, passes saved memory context to local replies, supports memory search, and searches previous conversations; reminders can also be saved from assistant chat. Memory backup/restore remains available. The model never claims to remember unsaved facts.
- **Voice integration:** local replies feed the existing Android TTS female Hindi voice, speech recognition and avatar states (listening → thinking → speaking); mic/listen/standby interrupts cancel an in-flight local generation.
- **Verified on a real Android arm64 device:** exact APK-packaged `libdream_llama.so` loaded and ran genuine Qwen2.5 GGUF inference (English, Devanagari Hindi, model switch, and in-flight cancel). See [`docs/OFFLINE_AI_BRAIN_REPORT.md`](docs/OFFLINE_AI_BRAIN_REPORT.md).

### AI chat and voice assistant
- Google Gemini, DeepSeek, and a custom OpenAI-compatible provider, with Auto Mode fallback routing or an explicitly selected provider.
- Streaming replies with Stop / Regenerate, Markdown and code-block rendering, conversation search / rename / delete, message edit / copy, and shared voice + text history.
- Image and PDF input with Gemini (multi-select gallery / camera capture, image preview / replace / remove, safe on-device resize + EXIF orientation + JPEG re-encode, 8 MB PDF limit, upload progress / honest errors, retry-safe restoration on failure), real web-search context, memory, and a local document scanner (Camera / Gallery import, crop, grayscale / B&W filters, multi-page PDF export).
- Hands-free wake words ("Hey DREAM" / "सुनो ड्रीम"; legacy wake aliases remain recognized for upgrade compatibility), continuous conversation, barge-in, and a microphone foreground service. Idle status shows "Hello Durgesh"; "Hey Durgesh" appears only while microphone recognition is actually listening.
- Natural Hindi / Hinglish female TTS using the phone's installed Android `TextToSpeech` engine, with a real installed-voice selector in Settings and Voice Test.

### Active avatar: layered 2D female (v5.3.0)
- On-device Compose Canvas layered illustration (`Animated2DAvatar` + `Avatar2DStateController`) with independent PNG layers for back hair, body, outfit, dupatta, head, eyes (open/gaze/blink/smile/wide), brows, 17 mouth shapes, front hair and earrings. No WebView, WebGL, network or licensed SDK required.
- Centralized assistant-state integration: IDLE, LISTENING, THINKING, SPEAKING, HAPPY and ERROR derive from the existing `PoojaAssistantState`; paused maps to SLEEPING. Expressions include neutral, happy, friendly, listening, thinking, speaking, laughing, surprised, concerned, sad, caring and romantic.
- Natural deterministic blink engine (varied interval, occasional double-blink), mode-driven gaze/thinking eye motion, breathing, head/body/dupatta/hair motion and graceful fallback to the built-in vector avatar if layer assets fail.
- Lip-sync uses the real TTS playback flag + synthesized PCM RMS amplitude; when a word range is reported it selects a Devanagari/Latin viseme, otherwise amplitude-driven viseme fallback is used; silence closes the mouth.
- Honest boundary: this is an in-house generated layered 2D illustration, not a commercially licensed Live2D Cubism rig. See `docs/DREAM_AI_AVATAR_QUALITY_REPORT.md`.

### Legacy 3D avatar (Phase 3, experimental rollback, default OFF)
- Offline bundled female GLB avatar with verified skeleton, facial morph targets, and viseme targets; no network is used by the avatar WebView.
- Expressive 3D face and pose layer with nine expressions: `neutral`, `happy`, `shy`, `romantic`, `playful`, `laugh`, `serious`, `attentive`, `empathetic`.
- Conversation-aware expression mapping (happy → smile, romantic → gentle / shy, funny → laugh, serious or listening → attentive, etc.).
- Real audio-amplitude lip-sync: replies are synthesized with `TextToSpeech.synthesizeToFile` into a WAV file, decoded on-device (`WavPcm`), measured as RMS windows from the real PCM samples, and played through `AudioTrack`; the measured amplitude drives the avatar's mouth-opening envelope in sync with audible playback. If file synthesis or AudioTrack playback is unavailable, the assistant honestly falls back to normal `TextToSpeech.speak()` with text-timed visemes (reported as `tts-text-fallback`).
- Real playback-gated lip-sync: mouth visemes move only while real synthesized audio is actually playing, re-anchor on `onRangeStart` word callbacks when available, and stop immediately on finish / error / interrupt. If TTS cannot start, the UI reports an error and never animates the mouth or claims speech played.

### Adaptive persona and tone
- Manual Conversation Persona modes: `AUTO`, `NORMAL`, `ROMANTIC`, `PLAYFUL`, `PROFESSIONAL`.
- The tone analyzer detects normal, romantic, playful, serious, professional, empathetic, and celebration contexts in Hindi / Hinglish / English text.
- Serious, professional, and emotionally distressing turns suppress romantic / flirting guidance even when the manual persona is Romantic or Playful.
- Romantic style is warm, affectionate, and non-explicit; it never generates explicit adult content.

### Real device actions
- Direct calls after contact resolution and confirmation. If `CALL_PHONE` is not granted, a translucent activity explains why the permission is needed in context, requests it at runtime, runs `ACTION_CALL` only after grant, and otherwise falls back to opening the dialer (`ACTION_DIAL`). Messages never claim a call was placed when no call intent succeeded.
- Torch on/off with real hardware state checks, music playback, YouTube / YouTube Music, SMS / WhatsApp compose flows with confirmation, alarms / timers, installed-app launch, and supported system settings.

## Project structure

| Path | Contents |
| --- | --- |
| `app/src/main/java/com/pooja/ai/` | Kotlin app: assistant service, command processors, AI routing, settings, Compose UI, Room storage, security helpers. |
| `app/src/main/assets/avatar/` | Bundled offline 3D avatar: `pooja_avatar.glb`, built `avatar.js`, `index.html`, asset license. |
| `avatar-src/` | Source and Bun tests for the offline Three.js avatar renderer, rig utilities, procedural animation, TTS-gated lip-sync, and quality scaling. |
| `app/src/test/java/com/pooja/ai/` | JVM unit tests for avatar features, conversation tone, direct-call policy, and core app logic. |
| `.github/workflows/android.yml` | CI workflow: avatar tests, JVM tests, debug APK build, artifact upload, and release publishing on `v*` tags. |

See [`avatar-src/README.md`](avatar-src/README.md) for the avatar renderer internals, native bridge contract, and asset provenance.

## Requirements

- JDK 17 (Temurin 17 is used in CI)
- Android SDK with Platform 34 and build-tools installed
- Android Gradle Plugin 8.1.2 / Gradle 8.5 (provided through the Gradle wrapper)
- [Bun](https://bun.sh) 1.5.0 only if you want to rebuild or test `avatar-src/`; the built `avatar.js` is committed, so the Android build does not need Bun or Node.js

## Build from source

```bash
git clone https://github.com/drgshraaz-hash/POOJA-AI-Android.git
cd POOJA-AI-Android
```

Point Gradle at your Android SDK. Either set `ANDROID_HOME` / `ANDROID_SDK_ROOT`, or create an untracked `local.properties` file:

```properties
sdk.dir=/absolute/path/to/Android/Sdk
```

`local.properties` is ignored by `.gitignore` and must never be committed.

### Run JVM unit tests

```bash
./gradlew testDebugUnitTest
```

HTML/XML reports are written under `app/build/reports/tests/` and `app/build/test-results/`.

### Build the native local AI engine (optional — prebuilt in repo)

Prebuilt `app/src/main/jniLibs/arm64-v8a/libdream_llama.so` and `libc++_shared.so` are committed so a normal Gradle build needs no NDK. To rebuild from llama.cpp source on ARM64 Termux (clang, CMake):

```bash
LLAMA_CPP_DIR=/path/to/llama.cpp bash scripts/build-llama-android.sh
```

The script clones llama.cpp at the pinned commit if missing, builds static PIC libraries, links the JNI wrapper with `-llog -lm -ldl -lc++_shared`, and copies the resulting `.so` plus `libc++_shared.so` into `app/src/main/jniLibs/arm64-v8a/`. With an Android NDK installed you can instead run `./gradlew assembleDebug -PenableNativeLlamaBuild=true -PllamaCppDir=/path/to/llama.cpp` (requires NDK/CMake; the checked-in jniLibs remain the default).

### Verify real on-device inference (ARM64)

```bash
LD_LIBRARY_PATH="$PWD/app/src/main/jniLibs/arm64-v8a:/data/data/com.termux/files/usr/lib" \
  python3 scripts/verify-local-inference.py \
  --model1 /path/to/qwen2.5-1.5b-instruct-q4_k_m.gguf \
  --model2 /path/to/qwen2.5-0.5b-instruct-q4_k_m.gguf
```

This loads the exact packaged `.so`, runs real llama.cpp generation with a GGUF model, checks Devanagari Hindi output, switches models, and verifies in-flight cancellation.

### Build the debug APK

```bash
./gradlew assembleDebug
```

The installable debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Install it on a connected device with `adb install -r app/build/outputs/apk/debug/app-debug.apk` (requires a working `adb` on a host or device that can execute it).

### Rebuild and test the avatar bundle

```bash
cd avatar-src
bun install --frozen-lockfile
bun run test
```

`bun run test` rebuilds `../app/src/main/assets/avatar/avatar.js` and runs unit tests, runtime bridge tests, real-GLB asset tests (SHA-256, skinning, morph deformation, expressions), and a built-bundle smoke test. If you change avatar sources, run this before assembling the APK so the committed bundle stays current.

### Release APK

The repository does not contain a release keystore or signing configuration, so local `assembleRelease` is unsigned and not attached to releases. The published releases and CI workflow distribute the debug-signed APK named `DREAM-AI.apk`.

To create a signed release build locally, configure your own keystore outside version control (for example with `signingConfigs` reading a private `keystore.properties` ignored by Git, plus `*.jks` / `*.keystore` ignored) and run `./gradlew assembleRelease`. Never commit keys, passwords, or `keystore.properties`.

### CI and releases

The workflow at `.github/workflows/android.yml` runs on pushes to `main` / `master`, on `v*` tags, on pull requests, and manually. Pushing a tag such as `v5.2.0-dream-ai` runs the avatar tests, JVM unit tests, debug APK build, uploads the APK as a workflow artifact, and publishes a GitHub Release with `DREAM-AI.apk` attached.

### Termux / ARM device note

Gradle downloads an x86_64 AAPT2 binary that may not execute on ARM Android/Termux. If your local build fails when running AAPT2, supply a native AAPT2 override available on that machine:

```bash
./gradlew testDebugUnitTest assembleDebug \
  -Pandroid.aapt2FromMavenOverride=/path/to/native/aapt2
```

This override is only a local workaround; standard desktop/CI builds use the normal Gradle dependency.

## App configuration and secrets

- API keys are entered in the app's Settings screen (Gemini, DeepSeek, or Custom provider).
- Stored API keys are encrypted at rest with an AES-GCM key held in Android Keystore (`SecureKeyStore`); they are never stored in repository source or build files.
- The repository contains no API keys, passwords, keystores, `local.properties`, or private credentials. `.gitignore` excludes build outputs, `local.properties`, IDE files, and `avatar-src/node_modules`.
- The 3D avatar and its Three.js bundle are local assets; the avatar WebView loads them through `WebViewAssetLoader` and needs no network access.

## Permissions

The app requests only permissions needed for its features, at runtime where required: microphone and foreground-service microphone for voice, internet / network state for AI and web search, notifications, location for weather, camera for the scanner and torch, contacts for call / SMS lookup, phone and SMS permissions for device actions, and audio/media access for local music. Direct calls use the in-context `CALL_PHONE` rationale + runtime request and fall back to the dialer if permission is denied.

## Known limitations

- No GGUF model is bundled in the APK (keeps the APK small and lets users choose a model for their RAM); DREAM Personal AI requires importing/downloading a compatible GGUF in Settings before it is ready. Native inference was verified on a real Android 12 arm64 device using the exact APK-packaged library and downloaded Qwen2.5 GGUF models; adb/instrumentation UI automation was not available in this environment, so Compose UI flows, SAF picker, TTS audio, microphone/speech recognizer and runtime permission dialogs still need manual device validation.
- On-device behavior (real WebView/WebGL rendering, installed TTS voice quality, runtime permission dialogs, actual call intents, torch and app launches) must be verified on a physical Android device or emulator; automated tests cannot cover hardware, installed engines, or Android system dialogs.
- Lip-sync uses real synthesized PCM amplitude when `synthesizeToFile` + `AudioTrack` are available on the device; engines that cannot synthesize to file fall back to text-timed visemes driven by real TTS start/range/done events. Both paths only animate during real playback events.
- Android TTS voice metadata varies by engine and does not reliably expose gender, so default Indian-female selection uses locale/name heuristics while the Settings voice selector lists real installed voices.
- Starting the `CALL_PHONE` permission activity from a background service can be limited by Android 10+ background-activity-launch restrictions; the flow times out and falls back to opening the dialer without claiming the call was placed.
- Some system actions (e.g., toggling certain settings or direct caller flows) depend on OEM restrictions and installed default apps.
- No release signing key is included, so GitHub Releases provide a debug-signed APK.

## Avatar asset license

The base GLB is derived from `mpfb.glb` by met4citizen/TalkingHead (MakeHuman/MPFB, CC0 1.0). See `app/src/main/assets/avatar/LICENSES.txt` and `avatar-src/README.md` for details.
