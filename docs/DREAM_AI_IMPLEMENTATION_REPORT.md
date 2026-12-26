> **Superseding note (v5.4.0, 2026-12-26):** The "no native library bundled / real local inference not operational" statements below describe the earlier 5.2.0 snapshot. As of v5.4.0, the real llama.cpp engine (`app/src/main/jniLibs/arm64-v8a/libdream_llama.so` + `libc++_shared.so`, built from `app/src/main/cpp/llama_jni.cpp`) is bundled and real on-device ARM64 generation was verified with downloaded Qwen2.5 GGUF models. See [`OFFLINE_AI_BRAIN_REPORT.md`](OFFLINE_AI_BRAIN_REPORT.md). GGUF models are still not bundled in the APK; users import/download them manually in Settings.

# DREAM AI — Master Upgrade Implementation Report

Date: 2026-12-25
Branch: `feature/dream-ai-master-upgrade` (uncommitted working tree; prior verified uncommitted work preserved)
Backup: `/data/data/com.termux/files/home/pooja-ai-backup-20261225-185111.tar.gz`

## 1. What was implemented

### 1.1 Animated 2D female avatar + centralized state controller
- Active Home and Voice full-screen avatar is now `Animated2DAvatar` (`app/src/main/java/com/pooja/ai/ui/components/Avatar2D.kt`), drawn on-device in Compose Canvas (no WebView/WebGL/network needed).
- One centralized `Avatar2DStateController` derives every visual parameter (mood, expression, blink, eye openness/gaze, head tilt/bob, body sway, hair sway, blush, glow, brows, smile, mouth open) from real `PoojaAssistantState` fields: `mode`, `expression`, `ttsActive`, `ttsAmplitude`, `recognitionActive`, `isPaused`, `serviceActive`.
- Lip-sync is driven by real TTS amplitude only when TTS is actually speaking; silent playback keeps the mouth closed.
- Legacy 3D WebView/GLB assets remain in the APK untouched (GLB SHA-256 unchanged) and an optional experimental rollback toggle exists (`avatar_legacy_3d_experimental`, default OFF). The previous 3D-on-Home path is no longer the default/active avatar.
- Live2D Cubism boundary (`AvatarRuntimeBoundary.kt`) explicitly documents and probes the missing licensed SDK/model and reports unavailable honestly; no fake Live2D status is displayed.

### 1.2 Direct calling, contact matching, permissions, safety
- `ContactMatcher.kt`: pure contact matching with Devanagari transliteration (e.g. `राहुल` → `rahul`), Latin/Hinglish normalization, alias support, exact/partial scoring, number normalization (`+91`, leading `0`), duplicate same-number dedupe, and strict ambiguity for duplicate names or multi-number contacts. Weak substring matches are rejected.
- `PhoneCommandProcessor.kt`: contact lookup now uses real `ContactsContract.CommonDataKinds.Phone` rows through `ContactMatcher`; ambiguous results produce a pending contact choice; memory-sourced numbers are always marked untrusted and require confirmation.
- Contextual `READ_CONTACTS` permission flow via new `ContactsPermissionActivity` + `ContactsPermissionBridge` (registered in `AndroidManifest.xml`), respecting permanently-denied state with Settings guidance.
- `DirectCallPlanner.kt`: Direct Call Mode only auto-calls when enabled AND recipient is unique/unambiguous (explicitly spoken non-emergency numbers or trusted unique contacts); memory-sourced/ambiguous recipients still require confirmation (SMS/WhatsApp unchanged confirmation rules).
- Emergency-number refusal guard (`100/101/102/108/1090/112/122/911/1990/1991`, including +91/0 prefixed forms) in both planning and `executeCall`; emergency numbers are never auto-called.
- `SettingsRepository` persists `direct_call_mode`; Settings has Direct Call Mode and Phone Controls UI.

### 1.3 DREAM Personal AI (offline/local provider)
- New `AiProvider.LOCAL` (“DREAM Personal AI”, no API key) with selector state; existing Gemini, DeepSeek, Custom, Auto preserved. `apiProviders` excludes LOCAL; `selectableProviders` includes it.
- `LocalAiPolicy.kt`: GGUF magic check (`GGUF`), 1 MB–8 GB bounds, URL/optional SHA-256 validation, resource policy (RAM = model + ~1/3 overhead + 512 MB headroom; storage = model + 256 MB headroom), progress/formatting helpers.
- `LocalAiEngine.kt`: real llama.cpp JNI boundary (`LlamaCppEngine`, `libdream_llama.so` with `nativeCreate/nativeGenerate/nativeCancel/nativeFree/nativeLastError`), ChatML `LocalPromptBuilder`. **No native library or model is bundled in this APK**, so `isAvailable()` honestly returns false and generation returns an explicit blocking reason — never fabricated AI text.
- `LocalAiManager.kt`: model status, SAF GGUF import, cancellable HTTP(S) download with progress and optional SHA-256, resource checks, delete model, cancellation, generation hand-off. Files stay in private app storage.
- `SmartAiRouter.kt`: explicit LOCAL routes only to on-device engine; Local AI Only lock blocks all cloud/Web Search and attachments; Auto can prefer local when ready, then falls back to configured cloud providers; explicit cloud providers never silently switch.
- `ChatViewModel` and `PoojaAssistantService` pass `LocalAiManager` into the router and route offline/local requests to it instead of always using template `OfflineResponder`, preserving existing errors when local is unavailable.
- Settings UI: dedicated DREAM Personal AI card with honest status, Refresh, Auto-prefer-local toggle, Local AI Only privacy lock, GGUF import, URL/SHA download, progress, Cancel, Delete. No fake “connected” state.

### 1.4 Voice runtime (preserved prior verified work)
- Tokenized recognition restarts/recovery, on-device speech preference, audio focus, barge-in detection, TTS error recovery, foreground microphone service status from the prior phase remain intact.
- Offline speech path now respects LOCAL/local-only/prefer-local routing before falling back to `OfflineResponder`.

### 1.5 Memory backup/restore + short/long-term
- `MemoryBackupCodec.kt`: versioned (version 1) JSON backup format `dream-ai-memories`, size cap 2 MB, item cap 5000, format/version validation, malformed-entry skipping, duplicate detection and merge.
- `MemoryViewModel.kt`: SAF export to user-chosen JSON, restore Merge (dedupe against existing) or Replace All; feedback shown in UI.
- `YaadeinScreen`: Export Backup, Restore (Merge), Restore (Replace All), Clear All with confirmation dialog; existing add/edit/delete/search and Room v4 schema/migrations untouched.

### 1.6 Contextual Privacy & Permissions Center
- New `PrivacyPermissionsScreen.kt` reachable from Settings: live runtime permission status (mic, contacts, phone, SMS, camera, location, notifications, Write Settings, battery optimization), contextual Allow/Manage actions, Local AI Only toggle, plain-language data-flow/privacy disclosure, and app/system settings shortcuts.
- Settings retains inline permissions section and adds “Open Privacy & Permissions Center”.

### 1.7 Branding/theme
- DREAM AI branding and premium light/dark theme colors preserved; new screens use existing `PremiumBackground`/`GlassCard` theme tokens consistent with the light premium theme.

## 2. Tests added / updated
- `ContactMatcherTest.kt` — Devanagari transliteration, Hindi/Latin matching, Hinglish aliases, duplicate names/numbers ambiguity, same-number dedupe, weak substring rejection, emergency numbers, number normalization.
- `DirectCallPlannerTest.kt` — extended for Direct Call Mode decision, emergency refusal message, contacts permission guidance.
- `LocalAiPolicyTest.kt` — LOCAL provider flags/selectability, GGUF magic/file validation, resource headroom checks, URL/SHA validation, progress/formatting, ChatML prompt builder, honest unavailable llama engine, local provider voice directive (`local AI`, `ड्रीम पर्सनल एआई`, `DREAM Personal AI`).
- `MemoryBackupCodecTest.kt` — encode/decode round-trip, invalid format/version/empty, malformed entry skipping, duplicate merge, oversized payload rejection.
- `Avatar2DStateTest.kt` — mood sanitization, lipsync follows real amplitude only while speaking (closed when silent), listening/thinking mode derivation, error/paused states, bounded/finite animation values, Live2D boundary honest unavailability.

## 3. Exact build & test results (executed in this environment)
Environment: Android/Termux aarch64, offline Gradle cache; no Android device/emulator attached (`adb devices` empty).

Commands run from `/data/data/com.termux/files/home/pooja-ai`:

1. `ANDROID_HOME=/data/data/com.termux/files/home/.android-sdk ./gradlew -Pandroid.aapt2FromMavenOverride=/data/data/com.termux/files/usr/bin/aapt2 testDebugUnitTest --offline`
   - **BUILD SUCCESSFUL**
   - **119 tests, 0 failures, 0 errors, 0 skipped** (verified from `app/build/test-results/testDebugUnitTest/TEST-*.xml`; baseline was 84 tests).
2. `ANDROID_HOME=/data/data/com.termux/files/home/.android-sdk ./gradlew -Pandroid.aapt2FromMavenOverride=/data/data/com.termux/files/usr/bin/aapt2 assembleDebug --offline`
   - **BUILD SUCCESSFUL**
   - APK: `app/build/outputs/apk/debug/app-debug.apk`
   - Size: **23,273,269 bytes**
   - SHA-256: `87471e99b63904110930b9db7155c85c6c2f50797eda91f56cd47b6df4c77d81`
3. `cd avatar-src && bun run test`
   - **ALL REAL-ASSET TESTS PASSED** and **BUNDLE SMOKE TEST PASSED**.
   - `app/src/main/assets/avatar/pooja_avatar.glb` SHA-256 unchanged: `f36be83c196bcc35b8f05639e26d746d28b04de958980a2f11dd0e6d96598c5d` (5,683,016 bytes).

## 4. Honest limitations / not device-verified
- **No Android device/emulator was attached.** Therefore UI rendering of the new 2D avatar and screens, touch/SAF picker flows, microphone recognition, TTS audio/lip-sync smoothness, notifications, runtime permission dialogs, contacts provider queries, actual phone calls/SMS, audio focus/barge-in, and Room migrations were **not runtime-tested on a device**. Only compile + JVM unit tests + asset/bundle tests were executed.
- **DREAM Personal AI real inference is not operational yet:** `libdream_llama.so` (llama.cpp Android JNI wrapper) and a compatible GGUF model are not bundled in this APK. Model import/download/validation/resource/cancel lifecycle and router/provider UI exist, and the app reports the exact blocking reason (`engine bundled नहीं` / model missing / low RAM/storage). A real answer requires packaging a built native library and importing a compatible GGUF model. No fake local answers are generated.
- **Live2D Cubism is not bundled:** no licensed Cubism SDK Core or Live2D model assets are available. The runtime/asset boundary honestly reports unavailable; active avatar is the in-house animated 2D Compose Canvas female avatar.
- **Legacy 3D avatar remains** behind a default-OFF experimental rollback toggle; it is not the active renderer. Prior WebView/WebGL behavior was not device-tested in this phase.
- **Release APK is a debug build** (debug-signed, `versionName 5.2.0`, `versionCode 9`), matching prior releases. There is no release keystore in this environment.

## 5. APK / install steps
- APK path in workspace: `/data/data/com.termux/files/home/pooja-ai/app/build/outputs/apk/debug/app-debug.apk`
- GitHub release: see `DREAM AI Android 14 APK` release tagged for this build (asset `app-debug.apk`).
- Install via ADB:
  ```bash
  adb install -r app/build/outputs/apk/debug/app-debug.apk
  ```
- Or copy `app-debug.apk` to the phone, open it, and allow “Install unknown apps” for the file manager/browser if prompted.
- First steps on device: open Settings → save Gemini/DeepSeek API key if using cloud providers, or install/import a compatible GGUF model (requires engine build), enable Direct Call Mode if desired, then open Voice/Home and grant mic/contacts/phone permissions contextually when asked.
