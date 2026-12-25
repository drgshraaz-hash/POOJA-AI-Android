# Changelog

All notable changes to DREAM AI Android are documented here.

## [5.2.0] — 2026-12-25 — DREAM AI Rebrand, Attachment Pipeline Fix & Voice Status

### Changed
- Visible branding upgraded from POOJA AI to **DREAM AI** across the launcher label, Home / Voice / Chat / Settings / Avatar screens, notifications, offline replies, alarm / timer / calendar / PDF labels, avatar HTML notices and docs. Internal package `com.pooja.ai`, DB names, classes and `app/src/main/assets/avatar/pooja_avatar.glb` path are unchanged so existing data and features keep working; GLB SHA-256 stays `f36be83c196bcc35b8f05639e26d746d28b04de958980a2f11dd0e6d96598c5d`.
- New wake phrases ("Hey DREAM" / "सुनो ड्रीम" / "ड्रीम") are recognized alongside legacy POOJA / पूजा wake phrases.
- Voice/avatar/notification status now shows **Hello Durgesh** while idle or preparing, and **Hey Durgesh** only when `SpeechRecognizer.startListening()` has actually succeeded in LISTENING mode (`recognitionActive`) and listening is not paused. Results / errors / timeouts / cancel / pause / standby / shutdown clear the flag.
- Footer replaced with the centered premium studio credit **Tannu & Tanvi Lights Studio** on Voice and 3D Avatar screens; AI identity, safety, privacy and terms disclosures moved/expanded into Settings → Permissions & Privacy and App Info.
- App version bumped to **5.2.0 (versionCode 9)**.

### Added / Fixed
- Chat attachments: multi-select gallery picker, camera capture with `FileProvider` (`chat_camera`), thumbnail previews, replace/remove controls, processing/sending progress, and clear Hinglish errors.
- On-device attachment processor: MIME sniffing/normalization, 8 MB PDF bound + `%PDF-` check, image bounds decode with `inSampleSize`, EXIF rotation correction, max 1600 px JPEG re-encode (quality 86, stripped metadata), 4 MB processed bound and safe filenames.
- `ChatViewModel`: image/PDF-only messages send a real default inspection prompt, synchronous `isSending` duplicate-submit lock, unsupported provider (non-Gemini/Auto) and offline attachment failures refused with attachments preserved, failed uploads restore pending attachments, regenerate/edit reuse in-memory attachments or refuse instead of silently turning an image question into text-only.
- Gemini request payload includes `inlineData` parts for every attachment plus the user text prompt; `AiPayloadBuilder` and attachment rules are covered by JVM unit tests.
- Real PCM-amplitude lip-sync (`WavPcm.kt`, `PoojaVoiceManager.kt`, `lipsync.js`, `main.js`): replies are synthesized to a WAV file via `TextToSpeech.synthesizeToFile`, decoded on-device (PCM 8/16/24/32-bit, float32, extensible format, stereo downmix), measured as normalized RMS windows from the actual samples, and played through `AudioTrack`. The measured amplitude is streamed to the avatar as `amplitude`/`amplitudeSeq`/`audioMode` and deterministically maps to the mouth-opening envelope while the scheduled viseme shape keeps the lip shapes. If synthesis or playback fails, the manager honestly falls back to normal `TextToSpeech.speak()` and reports `tts-text-fallback`; the avatar never fabricates amplitude. Background playback threads are token-guarded so stop/shutdown cannot emit stale callbacks.
- Launcher icon updated to DREAM AI branding (deep night gradient with stylized D and dream sparkles) while keeping the adaptive-icon mipmap contract; CI release artifact renamed to `DREAM-AI.apk`.
- Final branding cleanup: removed the old brand name from the Settings wake-word helper text and CI release notes, corrected README release/APK documentation to `DREAM-AI.apk`, and updated the Settings avatar note to describe PCM-amplitude lip-sync.

## [5.1.0] — 2026-12-24 — Phase 3: Adaptive 3D Avatar & Voice Upgrade

### Added
- **Expressive 3D avatar layer** (`avatar-src/src/procedural.js`, `main.js`, rebuilt `app/src/main/assets/avatar/avatar.js`):
  - Nine expressions built on verified GLB morph targets and joint poses: `neutral`, `happy`, `shy`, `romantic`, `playful`, `laugh`, `serious`, `attentive`, `empathetic`.
  - New native bridge method `window.PoojaAvatar.setExpression(expression)` with debug metadata for active expression and available expressions.
  - Expression-aware head / neck poses, eye / brow / mouth combinations, and face/body transitions while keeping the original GLB asset unchanged.
- **Conversation tone and adaptive persona engine** (`ConversationTone.kt`):
  - Hindi / Hinglish / English keyword tone detection for normal, romantic, playful, serious, professional, empathetic, and celebration contexts.
  - `PersonaMode` setting with `AUTO`, `NORMAL`, `ROMANTIC`, `PLAYFUL`, `PROFESSIONAL`, persisted in app preferences and selectable in Settings.
  - Adaptive prompt guidance injected through `SmartAiRouter` and `AiRepository.buildSystemPrompt(...)` for AI providers.
  - Serious, professional, and emotionally distressing turns suppress romantic / flirting guidance regardless of manual persona; romantic guidance is warm, affectionate, and non-explicit.
  - Real-exchange expression mapping: happy → smile, romantic → gentle / shy, funny → laugh / playful, serious / listening → attentive, emotional distress → empathetic, speaking → TTS-gated speech animation.
- **Installed TTS voice selector**:
  - Settings lists real voices exposed by Android `TextToSpeech` with an Auto option; selected voice name is persisted and applied to the assistant, Voice Test, and service TTS configuration.
  - Default selection prefers Hindi / Indian female engine voices; gender/locale selection remains heuristic because Android TTS metadata is engine-dependent.
- **Direct-call runtime permission flow** (`CallPermissionActivity.kt`, `DirectCallPlanner.kt`):
  - When `CALL_PHONE` is not granted, after user confirmation a translucent activity explains why direct calling needs the permission, requests it at runtime, and runs `ACTION_CALL` only if granted; otherwise it opens `ACTION_DIAL`.
  - In-flight requests are tokenized through `DirectCallBridge`; timeout, launch failure, denial, and cancellation paths return honest messages and never claim a call was placed if no call intent succeeded.
  - `PhoneCommandProcessor.executeCall` now uses this flow and preserves dialer fallback failures as explicit errors.
- **Root documentation**: `README.md` with complete setup, build, test, CI/release, configuration, permissions, and limitations; this changelog.
- **Tests**:
  - `ConversationToneTest.kt` for tone detection, persona resolution, serious / professional suppression, expression mapping, and guidance.
  - `DirectCallPlannerTest.kt` for permission routing, rationale, and honest result messages.
  - New avatar expression assertions in `avatar-src/test/procedural.test.mjs`, `runtime.test.mjs`, and `bundle.smoke.mjs`; `AvatarFeatureTest.kt` updated for the expression runtime state.

### Changed
- `AssistantState.kt` tracks an observable avatar expression (reset to neutral when assistant turns off) and maps listening / thinking to attentive, errors to empathetic, and real reply tone to expressions.
- `PoojaAssistantService.kt` passes the selected voice name into voice configuration, updates avatar expressions from real exchange context, surfaces TTS failures as assistant `ERROR`, and does not continue to listening as if speech succeeded when TTS fails.
- `PoojaVoiceManager.kt` exposes `availableVoices()` from the real engine, honors explicit voice selection with default Indian-female preference, and reports an error callback for uninitialized or failed speech instead of silently returning.
- `AvatarModels.kt`, `AvatarVoiceScreen.kt`, and `AvatarWebView.kt` propagate the expression to the 3D avatar and call `setExpression` only on changes.
- `SettingsScreen.kt` / `SettingsViewModel.kt` add Conversation Persona and installed TTS voice controls and clear an explicit voice when gender changes.
- App version bumped to **5.1.0 (versionCode 8)**.
- CI workflow release notes updated for v5.1.0.

### Fixed
- Lip-sync lifecycle remains strictly tied to real Android `TextToSpeech` callbacks: mouth motion starts only on real `onStart`, follows real `onRangeStart` timing, and stops immediately on `onDone` / `onError` / `onStop` or interrupt.
- Uninitialized or failed TTS now triggers an explicit error path instead of a false "spoken" state.
- Hindi keyword matching uses Unicode letter/matra token boundaries, preventing false matches such as `"हार"` inside `"तुम्हारी"` and `"किस"` inside `"किसी"`; professional keywords are checked before general serious keywords so formal report / business requests resolve as professional.

### Verification and honest limits
- Automated verification: Bun avatar suite (unit, runtime, real-GLB asset checks, bundle smoke) and 46 JVM unit tests across 15 suites pass; debug APK assembles successfully; GLB SHA-256 remains `f36be83c196bcc35b8f05639e26d746d28b04de958980a2f11dd0e6d96598c5d`.
- On-device checks (real WebGL rendering, actual TTS voices, permission dialogs, call / torch / YouTube launches) require a physical device or emulator and are not guaranteed by JVM/Bun tests.
- Lip-sync is real-TTS-event-gated viseme scheduling, not PCM amplitude analysis; Android's public TTS callback API does not expose PCM.
- No release signing configuration is included in the repository; released APK assets are debug-signed and installable.

## [5.0.0] — 2026-12-23
- Multi-model Auto Mode and explicit Gemini / DeepSeek routing, streaming chat with Stop / Regenerate, multi-conversation history, Markdown and code blocks, image / PDF input with Gemini, web search context, and shared voice + text history.

## Phase 2 / 2.1 / 2.2 — 2026-12-23
- Added offline 3D avatar assets and Three.js renderer bundle, wired the avatar into the Voice screen and settings, added TTS-gated lip-sync and procedural rig animation, adaptive quality scaling, and real-GLB/runtime tests.

## [4.0.0] — 2026-12-22
- Light / Dark themes only, stronger four personalities for Gemini + DeepSeek, real document scanner, and device commands.

## [3.0.0] — 2026-12-22
- Hands-free POOJA assistant with wake words, foreground microphone service, continuous conversation, barge-in, and real device commands.

## Earlier releases
- v2.2.0, v2.1.0, v2.0.0, and v1.0.0 delivered model updates, premium Compose UI, and the initial POOJA AI Android release.
