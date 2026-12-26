> **Superseding note (v5.4.0, 2026-12-26):** The "no native library bundled / real local inference not operational" statements below describe the earlier 5.2.0 snapshot. As of v5.4.0, the real llama.cpp engine (`app/src/main/jniLibs/arm64-v8a/libdream_llama.so` + `libc++_shared.so`, built from `app/src/main/cpp/llama_jni.cpp`) is bundled and real on-device ARM64 generation was verified with downloaded Qwen2.5 GGUF models. See [`OFFLINE_AI_BRAIN_REPORT.md`](OFFLINE_AI_BRAIN_REPORT.md). GGUF models are still not bundled in the APK; users import/download them manually in Settings.

# DREAM AI — Ultra-Premium Female Avatar Redesign Quality Report

Date: 2026-12-26
Branch: `feature/dream-ai-master-upgrade`
App version: **5.3.0 (versionCode 10)**
Avatar backup created before changes: `/data/data/com.termux/files/home/pooja-ai-avatar-v1-backup-20261226-020342.tar.gz` (4.3 MB; covers `Avatar2D.kt`, `AvatarWebView.kt`, `AvatarRuntimeBoundary.kt`, legacy `assets/avatar`, and the previously absent `assets/avatar2d`).

## 1. Honest status (read this first)

The active avatar is now an **in-house illustrated layered 2D rig** rendered on-device in Jetpack Compose Canvas. It replaces the previous single-pass synthetic vector Canvas portrait and adds real layered parts, natural blink/double-blink, gaze, visible breathing, independent head/body/hair/dupatta motion, 17 expression targets, true TTS-range visemes plus real-amplitude lip-sync fallback, a single animation loop, lifecycle pausing and graceful asset-failure fallback.

It is **not** a commercially licensed Live2D Cubism model, a professionally illustrated/rigged Live2D/Spine asset, or a photorealistic commercial avatar. **The requested "ultra-premium commercial-grade" visual bar is only partially met**: the character is a clean in-house vector-style illustration (adult Indian female, ~24–28 look, professional light-blue/silver Indian-fusion outfit, sapphire bindi and pendant, layered hair, refined eyes/brows/lips), but face/hair shading and cloth deformation remain stylised illustration quality rather than a hand-painted premium commercial character. The exact missing assets for a genuinely premium commercial result are listed in §8. Live2D is **not** integrated or claimed anywhere in the app.

## 2. Actual engine and rendering architecture

- **Engine:** Native Android Compose Canvas (`DrawScope` + `drawImage` + `withTransform`), no WebView, no WebGL, no network, no native avatar SDK.
- **Single source of truth:** Existing `PoojaAssistantState` (`mode`, `expression`, `ttsActive`, `ttsAmplitude`, `ttsText`, `ttsRangeStart/End`, `ttsAudioMode`, `ttsRate`, `recognitionActive`, `isPaused`, `serviceActive`) → `Avatar2DInput` → `Avatar2DStateController.derive()` → `AvatarFrameAnimator` smoothing/crossfade → `DrawScope.drawLayeredAvatar()`.
- **Render order (35 PNG layers):** ambient halo → `hair_back` → `body_skin` → `outfit` → `dupatta` → `head` group → dynamic cheek blush → eye layer crossfade → `brow_left` / `brow_right` (independent lift + tilt around each brow pivot) → expression mouth crossfade → speaking viseme overlay (shape crossfade + amplitude-driven vertical scale) → `hair_front` → `earrings`.
- **Independent motion:** whole-character breath/body sway; dupatta secondary sway; back and front hair sway with lag; head group rotates around a neck pivot with tilt/bob and expression-driven bias; earrings counter-sway; eyes switch/crossfade between 9 layers (`open`, `open_left`, `open_right`, `open_up`, `open_down`, `half`, `closed`, `smile`, `wide`); brows move/tilt; mouth crossfades between expression mouths and 8 speaking viseme shapes.
- **Animation loop:** one `withFrameNanos` loop per avatar composable (`Animated2DAvatar`); no per-part timers/coroutines. Pauses updates when the host lifecycle is not `RESUMED` (resets delta time on resume).
- **Fallback:** `rememberAvatarLayerSet()` decodes assets off the main thread; if the manifest/PNG is missing, corrupt, or incomplete (including the four gaze eye layers), it logs the error and `Animated2DAvatar` falls back to the previous built-in vector `drawAvatar2D` renderer. Layer draw calls use safe lookups and never crash on a missing key.
- **Smooth transitions:** `AvatarFrameAnimator` exponentially smooths head tilt/bob, body/hair sway, breath, blush, glow, brow lift/tilt and mouth-open; crossfades eye layers in ~75 ms, visemes in ~85 ms and expression mouths in ~200 ms.

## 3. Model / asset pipeline and cost

- **Generator:** `tools/avatar_v2/generate_avatar.py` (Python 3 + Pillow; no external art assets, no network). Renders 1024×1280 design-space parts at 2× supersampling and downsamples for anti-aliasing, then writes tight bounding-box PNGs plus `app/src/main/assets/avatar2d/manifest.json` (x/y/w/h per layer). QA contact sheet and expression previews are written only to `tools/avatar_v2/previews/` and are **not** bundled in the APK.
- **Runtime assets:** `app/src/main/assets/avatar2d/manifest.json` + 35 transparent PNG layers: `hair_back`, `body_skin`, `outfit`, `dupatta`, `head`, `hair_front`, `earrings`, `brow_left`, `brow_right`, 9 eye layers (`eyes_open`, `eyes_open_left/right/up/down`, `eyes_half`, `eyes_closed`, `eyes_smile`, `eyes_wide`), and 17 mouth layers (`mouth_neutral`, `mouth_smile`, `mouth_happy`, `mouth_laugh`, `mouth_surprised`, `mouth_concerned`, `mouth_sad`, `mouth_caring`, `mouth_romantic`, `mouth_rest`, plus visemes `mouth_aa/ee/oo/mm/fv/ss/nn`).
- **Asset weight:** 36 asset entries in the APK (manifest + 35 PNGs), PNG payload ≈ **906 KB**; decoded ARGB bitmap payload ≈ **10.4 MB** (≈2.6 M pixels total). Bitmaps are decoded once per composable via `produceState` on `Dispatchers.IO` and reused for every frame; no per-frame bitmap creation.
- **Aspect / layout:** 4:5 design canvas scaled with `min(w/1024, h/1280)`, bottom-centre anchored, never stretched or cropped sideways, transparent background. Main screen stage clip removed and enlarged to 300/340 dp; Voice screen keeps full-bleed `fillMaxSize()` with top/bottom control padding. Layer labels/preview images are absent from APK assets.

## 4. Expressions and state integration

`Avatar2DStateController` keeps the existing assistant architecture (no second state system). `PoojaAssistantState` drives:

| Requested state/expression | Derivation |
|---|---|
| IDLE | `mode` OFF/WAKE_WORD/not speaking |
| LISTENING | `mode == LISTENING && recognitionActive && !paused` |
| THINKING | `mode == UNDERSTANDING || THINKING` |
| SPEAKING | `!paused && ttsActive` (real TTS playback flag) |
| HAPPY | `expression == happy` (or legacy avatar expression values) |
| ERROR | `mode == ERROR` (forces serious mood, red-tinted halo) |
| SLEEPING | `isPaused == true` (closed eyes, still breath, paused label) |

Supported avatar moods/expressions (17): existing 9 `AvatarExpressions` keys (`neutral`, `happy`, `shy`, `romantic`, `playful`, `laugh`, `serious`, `attentive`, `empathetic`) plus aliases `friendly`, `listening`, `thinking`, `speaking`, `laughing`, `surprised`, `concerned`, `sad`, `caring`. This covers all 12 requested expressions: Neutral, Happy, Friendly, Listening, Thinking, Speaking, Laughing, Surprised, Concerned, Sad, Caring, Romantic. Each target maps to distinct eye shape, brow lift/tilt, mouth layer, smile, blush, glow and head-tilt bias (e.g. laughing → `eyes_smile` + `mouth_laugh`; surprised → `eyes_wide` + lifted brows + `mouth_surprised`; concerned/sad → inner-corner brow raise + `mouth_concerned/sad`; caring/romantic → warm mouth + blush/glow).

## 5. Eye behavior

- **Blink:** deterministic natural envelope with 4.8 s base cycle; first blink offset varies per cycle (150–1000 ms), closure lasts ~165 ms (62 ms close → 28 ms hold → 75 ms open), and every 4th cycle adds a second blink 250 ms later (occasional double-blink). Blinks transition `open → half → closed → half → open` through animated layer crossfades.
- **Gaze:** LISTENING holds direct eye contact (`eyes_open`); THINKING cycles `open_up → open_right → open_left` over ~1.5 s phases; idle does a brief saccade once per 4.3 s cycle (alternating side); shy/sad gaze down; surprised/smile use `wide`/`smile`; paused closes eyes.

## 6. Lip-sync method

1. **Speech gate:** only `ttsActive && !paused` can move the mouth; silence always returns `mouthOpen → 0`, viseme `rest`, and the closed expression mouth is drawn.
2. **Amplitude:** in synthesized PCM mode (`ttsAudioMode != "tts-text-fallback"`), `ttsAmplitude` is the real normalized RMS envelope measured from `TextToSpeech.synthesizeToFile` WAV samples in `PoojaVoiceManager` (existing pipeline, untouched). Amplitude below 0.035 holds the closed mouth; above it drives mouth opening and viseme fallback.
3. **Visemes:** if real `ttsText` + `onRangeStart` word range is available, `visemeForChar()` maps Devanagari/Latin letters to 7 viseme shapes (`aa`, `ee`, `oo`, `mm`, `fv`, `ss`, `nn`) — e.g. आ/a→aa, इ/ई/i/e→ee, उ/ओ/u/o→oo, फ/f/v→fv, म/प/ब/m/p/b→mm, स/श/च/s/c→ss, न/त/द/l/r→nn. Without usable text range, the real amplitude level selects from deterministic viseme groups; only when TTS has no PCM path (honest `tts-text-fallback`) or the user disables voice sync does a speech-gated syllable carrier drive the mouth. No random/fake mouth movement occurs outside active TTS.
4. **Rendering:** viseme layer crossfade + vertical scale `0.46 + 0.78 × mouthOpen` and slight horizontal openness; closed expression mouth fades under it.

## 7. Files changed and verification

### Avatar-related changes (scope preserved)
- **Added** `app/src/main/java/com/pooja/ai/ui/components/Avatar2DLayered.kt` — asset loader, `AvatarFrameAnimator`, `DrawScope.drawLayeredAvatar`.
- **Modified** `app/src/main/java/com/pooja/ai/ui/components/Avatar2D.kt` — centralized controller rewritten/extended for layered params (blink, gaze, breath, browTilt, eyeShape, visemes, mouth expression, 17 moods, sleeping) plus layer-backed `Animated2DAvatar` with lifecycle pause and fallback; prior vector avatar retained as fallback.
- **Added** `app/src/main/assets/avatar2d/` — `manifest.json` + 35 generated PNG layers.
- **Added** `tools/avatar_v2/generate_avatar.py` — reproducible in-house layer generator (preview output directory ignored by Git, not in APK).
- **Modified** `app/src/main/java/com/pooja/ai/ui/screens/MainScreen.kt` — borderless transparent 2D avatar stage, 300/340 dp; legacy 3D branch untouched.
- **Modified** `app/src/main/java/com/pooja/ai/ui/components/AvatarRuntimeBoundary.kt` — renderer label/docs updated to layered illustration; Live2D boundary logic unchanged/honest.
- **Modified** `app/src/main/java/com/pooja/ai/ui/screens/SettingsScreen.kt` — active-avatar description + version fallback string only.
- **Added** `app/src/test/java/com/pooja/ai/Avatar2DLayeredTest.kt` — 6 tests (expressions/mouth map, blink + double-blink, text-range visemes + silence/quiet, gaze/sleep determinism, expression eyes/brows/blush, manifest/PNG integrity and no previews in APK).
- **Modified** `app/build.gradle.kts` (version 5.3.0 / 10), `README.md`, `CHANGELOG.md`, `.gitignore` (previews ignored), and added this report.
- **Preserved untouched:** `AvatarVoiceScreen.kt` (already consumes `Animated2DAvatar`, works full-bleed with the new renderer), `AvatarWebView.kt`, legacy `assets/avatar/pooja_avatar.glb` (SHA-256 still `f36be83c196bcc35b8f05639e26d746d28b04de958980a2f11dd0e6d96598c5d`, 5,683,016 bytes), `avatar-src/`, Gemini/DeepSeek/Local AI/phone/memory/speech/TTS/navigation code.

### Executed verification in this environment
Environment: Android/Termux aarch64, offline Gradle cache; **no Android device or emulator attached**.

1. `ANDROID_HOME=/data/data/com.termux/files/home/.android-sdk ./gradlew -Pandroid.aapt2FromMavenOverride=/data/data/com.termux/files/usr/bin/aapt2 testDebugUnitTest --offline`
   - **BUILD SUCCESSFUL — 125 tests, 0 failures, 0 errors, 0 skipped** (including 6 new `Avatar2DLayeredTest` tests; prior 119 preserved).
2. `ANDROID_HOME=/data/data/com.termux/files/home/.android-sdk ./gradlew -Pandroid.aapt2FromMavenOverride=/data/data/com.termux/files/usr/bin/aapt2 assembleDebug --offline`
   - **BUILD SUCCESSFUL**
   - APK: `app/build/outputs/apk/debug/app-debug.apk`
   - Size: **23,468,486 bytes**
   - SHA-256: `5def254b0dd7a8b92c93d356bfdde31dbb443506a081eeaf2bf7cbb70aed511a`
   - `aapt2 dump badging`: `versionCode='10' versionName='5.3.0'`, minSdk 26.
   - APK asset check: 36 `assets/avatar2d` entries (manifest + 35 PNGs), zero preview images, legacy GLB intact.
3. `cd avatar-src && bun run test` — **ALL REAL-ASSET TESTS PASSED / BUNDLE SMOKE TEST PASSED** (legacy 3D asset untouched).
4. Visual QA: generated 1024×1280 preview composites (`tools/avatar_v2/previews/`) inspected for face/eyes/lashes/brows/nose/lips/hair/outfit/expressions; fixed hairline/crown seams, lock geometry, lash direction, nose softening and brow weight. Visual QA was offline via Pillow composites, **not** on-device Compose rendering.

## 8. Remaining limitations / what is still missing for true commercial premium

1. **No commercial pre-rigged character model / Live2D assets.** Exact missing items:
   - Licensed **Live2D Cubism SDK Core** for Android (native `libLive2DCubismCore.so` + Cubism Framework/rendering integration) and confirmation of the required Cubism license tier; and
   - A licensed/professionally produced Live2D model (`.moc3`, `.model3.json`, `.physics3.json`, `.cdi3.json`, texture atlases, exp3/expression files and motion files) or an equivalent hand-painted, professionally rigged Spine/layered-PSD asset with deformation meshes for head turn, shoulders, cloth, hair and expressive phoneme mouth shapes. None is present in the repo or APK; `AvatarRuntimeBoundary.probeLive2D()` continues to report unavailable honestly.
2. **Visual quality ceiling:** current characters are procedurally drawn vector-style layers. Face lighting/skin detail, hair strand realism, fabric folds and true perspective/head-turn deformation are limited compared with a commissioned commercial illustration/rig. It should not be represented as "ultra-premium commercial grade finished"; it is a substantially improved in-house layered 2D illustration.
3. **No on-device runtime verification:** FPS/jank on mid-range hardware, memory in the real Compose renderer, actual layout on small/large screens, lifecycle transitions, accessibility/TalkBack, and real TTS-to-lip-sync timing have not been device-tested. Only compile, JVM unit tests, APK asset inspection and offline preview-composite QA were run.
4. **Lip-sync granularity:** Android TTS `onRangeStart` is typically word/range-level rather than exact phoneme timing; the controller maps the characters in the reported range to one viseme and relies on real PCM amplitude for the mouth envelope. Fine phoneme co-articulation is not available from the platform TTS. Text-fallback/synthetic carrier is used only when PCM synthesis is unavailable or voice sync is disabled, and is honest about that mode.
5. **Layer rig limits:** parts move via independent 2D transforms (rotation/translation/scale) and eye/mouth layer crossfades; there are no mesh deformations, 3D head rotation, cloth physics, or per-finger/body gestures. Head groups rely on 2D pivot approximation.
6. **Resolution:** 1024×1280 design-space bitmaps downscale cleanly for phones but can soften slightly if upscaled to very large tablet/desktop stages.
7. **Unchanged environment limits from prior release:** DREAM Personal AI still has no bundled native `libdream_llama.so`/GGUF model; legacy 3D avatar remains default-OFF experimental rollback; debug-signed APK only (no release keystore in repo/environment).

## 9. Artifact / install

- Repository: <https://github.com/drgshraaz-hash/POOJA-AI-Android>
- Branch: `feature/dream-ai-master-upgrade`
- Release (v5.3.0): see GitHub Releases; APK asset name `DREAM-AI.apk`.
- Install: `adb install -r app-debug.apk` (or download the release asset). Requires Android 8.0+ (minSdk 26).
