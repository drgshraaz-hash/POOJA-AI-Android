# DREAM AI — Master Upgrade Audit

Date: 2026-12-25
Branch: `feature/dream-ai-master-upgrade` (created from the working tree that already contained the verified voice-runtime/diagnostics fixes)
Backup: `/data/data/com.termux/files/home/pooja-ai-backup-20261225-185111.tar.gz` (11 MB, includes uncommitted prior-phase work)

## 1. Scope and constraints checked before editing

- Package / applicationId: `com.pooja.ai` (unchanged).
- SDK: `compileSdk 34`, `targetSdk 34`, `minSdk 26`, Kotlin 1.9 / Compose BOM 2023.10.01.
- Existing providers preserved: `AUTO`, `GEMINI`, `DEEPSEEK`, `CUSTOM` with separate Keystore-encrypted API keys and no silent cloud fallback on an explicit provider.
- Room database: version 4 with `MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`; no destructive migration was added.
- Untracked junk files `de session SESSION_ID` and `tatus --short` were left untouched.
- Existing 3D WebGL avatar (`assets/avatar/index.html`, `avatar.js`, `pooja_avatar.glb`, `app/src/main/assets/avatar/`) was preserved as rollback/diagnostics reference; the GLB was not modified.
- No Android device/emulator was attached; all APK/UI/telephony/mic/TTS/native checks below are limited to build + JVM/Node tests unless stated otherwise.

## 2. Findings (before this upgrade)

### 2.1 Avatar
- Active Home tab (`MainScreen.kt`) and Voice tab (`AvatarVoiceScreen.kt`) both mounted `AvatarWebView` (Three.js WebGL/GLB) as the primary avatar. That is a 3D renderer, not a 2D female avatar.
- No centralized 2D avatar state controller existed. TTS/mode/expression were passed straight into the WebView bridge.
- No Live2D Cubism SDK, Live2D license, or Live2D model assets exist in the repository. Bundling Cubism without a license would be legally invalid, and no model file is available locally.
- 3D WebView assets added ~5.7 MB (`pooja_avatar.glb`) plus Three.js bundle and WebView diagnostics.

### 2.2 Direct calling / contacts / permissions
- `PhoneCommandProcessor.handleCall` always returned `CommandOutcome.Confirm`, even for one unambiguous matching contact. There was no Direct Call Mode setting.
- Contact lookup used a raw `LIKE %query%` on `Phone.DISPLAY_NAME`; this failed for Devanagari vs Latin spellings and did not reliably distinguish duplicate names or multiple numbers.
- `READ_CONTACTS` was only checked and reported; no contextual in-app permission flow existed for contacts (the manifest also did not declare a contacts-permission activity).
- `CALL_PHONE` already had a contextual runtime-permission activity (`CallPermissionActivity`) and honest Dialer fallback.
- Emergency numbers were not explicitly refused before dialing/calling.
- `PhoneCommandProcessor` could resolve a number from long-term memory and treat it like a contact.

### 2.3 Offline / local AI
- `OfflineResponder` only returns fixed Hindi/English capability and greeting text. It explicitly says full AI needs internet and never fabricates AI answers.
- There was no `LOCAL` AI provider, no model-file manager, no RAM/storage pre-check, no model import/download/cancel flow, and no native local-inference boundary.
- `SmartAiRouter` candidates were only `GEMINI → DEEPSEEK → CUSTOM`. `ChatViewModel` and `PoojaAssistantService` bypassed the router and used `OfflineResponder` whenever offline.
- No "Local AI only" privacy lock existed.
- Environment check: no Android NDK/toolchain or maintained llama.cpp Android native library/model is present in the workspace; bundling a large model in the APK is not feasible. A real llama.cpp JNI boundary and model lifecycle can be implemented, but actual local LLM generation requires a packaged/side-loaded `libdream_llama.so` and a compatible GGUF model.

### 2.4 Voice
- Prior verified phase already added tokenized recognition restarts, on-device speech preference, audio focus, barge-in detection, TTS error recovery, and foreground microphone service status. Those fixes were preserved.
- Offline speech path still routed all offline questions to `OfflineResponder`, even if a local engine were installed.

### 2.5 Memory
- `MemoryViewModel` + `YaadeinScreen` support add/edit/delete/search/clear of long-term memories; short-term conversation history lives in Room via `ConversationRepository`.
- No backup/export or restore/import existed.
- No clear-all confirmation dialog in the Yaadein UI.

### 2.6 Privacy / permissions / theme
- Settings had an inline permissions section, but no dedicated privacy/permissions center screen.
- Manifest declared many permissions (camera, location, contacts, phone, SMS, write-settings, etc.) and lacked `ContactsPermissionActivity`.
- Light theme colors existed and theme persistence worked; no major visual regression observed in code (not device-verified).
- Branding is already `DREAM AI` (launcher label, UI headers).

### 2.7 Tests / build baseline
- 84 Gradle JVM unit tests existed and passed before this upgrade; avatar Bun tests passed.
- No tests existed for contact matching/transliteration, Direct Call Mode/emergency refusal, 2D avatar state, local-model policy, or memory backup/restore.

## 3. Root causes / risk summary

| Area | Root cause | Risk |
|---|---|---|
| 2D avatar | Active UI hard-wired to 3D WebView | Requirement mismatch; heavy WebView/GLB dependency |
| Direct call | Unconditional `Confirm` + naive SQL `LIKE` lookup | Extra friction, wrong/ambiguous contact selection, no Hindi matching |
| Contacts permission | No contextual flow | Dead-end messages when calling by name |
| Emergency safety | No explicit refusal guard | Dangerous auto-call path if Direct Call Mode added |
| Local AI | Only template `OfflineResponder`; no provider/model lifecycle | No real offline personal AI; misleading if claimed otherwise |
| Privacy lock | No setting to forbid cloud providers | User cannot force on-device-only behavior |
| Memory backup | No serialization/import path | Data loss on reinstall/device change |
| Privacy screen | Inline settings only | Hard to review/request contextual permissions |
| Device testing | No attached Android device | Cannot verify UI/audio/telephony/native inference at runtime |

## 4. Planned implementation (honest boundaries)

1. **Centralized 2D animated female avatar** in Compose Canvas with one `Avatar2DStateController` reading real `PoojaAssistantState` mode/TTS amplitude/expression; retire active 3D WebView usage (keep legacy files/assets and optional experimental toggle). Add a Live2D Cubism boundary that reports missing SDK/model assets honestly and never claims Live2D is active.
2. **Direct Call Mode** persisted in `SettingsRepository`; context-aware contact matching (`ContactMatcher`, Devanagari transliteration + Latin/Hinglish, duplicate/multi-number ambiguity); contextual `ContactsPermissionActivity`; emergency-number refusal; auto-call only for unambiguous trusted contacts or explicitly spoken numbers when the user enabled Direct Call Mode; memory-sourced numbers still require confirmation.
3. **DREAM Personal AI (LOCAL)** provider: real llama.cpp JNI boundary (`LlamaCppEngine` + GGUF prompt builder), model import/download/cancel, GGUF validation, RAM/storage checks, provider selector/UI, Auto preference and Local-AI-only privacy lock. Because no native library/model can be bundled here, LOCAL generation reports an exact blocking reason instead of faking an answer.
4. **Memory backup/restore**: versioned JSON export/import with validation/dedupe and safe merge; Yaadein UI SAF export/import + clear confirmation.
5. **Privacy & Permissions Center** screen with live permission status, contextual request actions, data-flow disclosure, and local-only toggle; register `ContactsPermissionActivity`.
6. **Voice/service integration**: route local model through both chat and foreground voice service, preserving prior recovery/barge-in/audio-focus fixes.
7. **Tests/docs/build**: add JVM tests for contact matching, direct-call/emergency policy, 2D avatar state, local-model policy, memory backup; run Gradle tests, assembleDebug, Bun avatar tests; publish report with exact results and limitations.
