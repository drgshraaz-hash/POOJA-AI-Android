# DREAM AI — 3D Avatar Web Layer

Offline Three.js renderer that powers the full-screen 3D female avatar on the
Voice tab of DREAM AI Android. It runs inside a local `WebView` served by
`WebViewAssetLoader` (`https://appassets.androidplatform.net/assets/avatar/`).
No network access is used at runtime.

## Files

| File | Purpose |
| --- | --- |
| `src/main.js` | Three.js scene, GLB loading, lighting, procedural animation application, real-TTS viseme gating, adaptive quality, native bridge, full cleanup/dispose. |
| `src/rig.js` | Pure rig inventory: maps verified GLB bone/morph names to animator roles and reports missing controls/limitations honestly. |
| `src/procedural.js` | Pure (DOM-free) procedural animation controller: breathing, blink, gaze, state moods, listening/thinking/speaking/error motion, speech-gated mouth. |
| `src/quality.js` | Pure adaptive quality presets, DPR budget, FPS-window degradation and low-memory trim logic. |
| `src/lipsync.js` | Pure (DOM-free) Hindi/Hinglish/Latin viseme schedule + `VisemeTrack` + deterministic real PCM amplitude-to-envelope mapping. |
| `test/lipsync.test.mjs` | Bun unit tests for phoneme mapping, schedule timing, re-anchoring and sustain behaviour. |
| `test/procedural.test.mjs` | Bun unit tests for all five states, smooth transitions, breathing, blink, gaze, nods, speech gating and intensity. |
| `test/quality.test.mjs` | Bun unit tests for presets, DPR floors, adaptive degradation limits and memory trims. |
| `test/rig.test.mjs` | Bun unit tests for rig discovery and honest missing-control/limitation reporting. |
| `test/asset.test.mjs` | Real-GLB integration test: SHA-256 check, skeleton/skin/morph inventory, actual vertex deformation, procedural bone poses, state expressions and real-TTS mouth sync on the bundled model. |
| `test/bundle.smoke.mjs` | Executes the built bundle with DOM stubs to verify bridge/error fallback, stale-session handling and idempotent `dispose()`. |
| `../app/src/main/assets/avatar/avatar.js` | Built IIFE bundle (Three.js r160 + GLTFLoader + MeshoptDecoder + RoomEnvironment + app code), ~0.6 MB. |
| `../app/src/main/assets/avatar/index.html` | Minimal transparent page with the canvas. |
| `../app/src/main/assets/avatar/pooja_avatar.glb` | Optimized GLB avatar (~5.7 MB): quantized + meshopt-compressed, 67 joints, 66 ARKit/viseme morph targets. Never modified by Phase 2.1. |

## Build & test

Requires [Bun](https://bun.sh). From this directory:

```bash
bun install
bun run test      # builds bundle, runs all unit/real-asset tests + bundle smoke test
bun run build     # only rebuilds ../app/src/main/assets/avatar/avatar.js
```

`test/asset.test.mjs` loads the real `pooja_avatar.glb` through the same
GLTFLoader/MeshoptDecoder and verifies the declared SHA-256, skeleton access,
morph deformation and procedural poses without needing WebGL. CI runs these
tests on Android workflow builds. Real-device WebView/WebGL visual framing and
touch behavior remain device-verification items.

Three.js is pinned to `0.160.0` in `package.json`/`bun.lock` and bundled, so the
Android app needs no JS runtime dependency at build or run time beyond the
committed assets.

## Native bridge contract

`window.PoojaAvatar` (called from Kotlin via `evaluateJavascript`):

- `setState(state)` — `idle | listening | thinking | speaking | error`
- `setExpression(expression)` — one of `neutral | happy | shy | romantic | playful | laugh | serious | attentive | empathetic` (Phase 3 expression layer; drives verified face morphs and head/neck poses)
- `setSpeech({ active, session, seq, text, rate, rangeStart, rangeEnd, amplitude, amplitudeSeq, audioMode })` — real
  TTS playback snapshot. `session` changes on every real playback start; `seq` changes
  on `onRangeStart`/`onMode`/`onDone`/`onError`/`onStop`. When `audioMode` is
  `pcm-amplitude`, `amplitude` is the measured RMS (0..1) of the synthesized PCM
  audio currently playing and drives the mouth-opening envelope; `amplitudeSeq`
  de-duplicates repeated snapshots. `tts-text-fallback` keeps text-timed visemes.
- `setConfig({ intensity, voiceSync, backgroundFx })` — live settings
  (`backgroundFx` is rendered by Compose behind the transparent WebView).
- `setPaused(boolean)` — pause/resume the render loop (lifecycle, tab hidden).
- `reduceQuality(reason)` — Android low-memory / trim degradation (lowers DPR, caps 30 fps).
- `debugInfo()` — JSON diagnostics (state, FPS/DPR budget, rig features/limitations, blink/breath/speech envelope, mouth weight).
- `getRigInfo()` — JSON rig inventory discovered from the loaded GLB.
- `dispose()` — idempotent full teardown: stops the rAF loop, removes listeners/ResizeObserver, disposes geometries/materials/textures/env render target/renderer and releases the WebGL context. Kotlin calls this before `WebView.destroy()`; `pagehide`/`beforeunload` also call it.

`window.PoojaNative` (implemented by Kotlin `@JavascriptInterface`):

- `onAvatarReady(infoJson)`
- `onAvatarError(message)` — WebView then falls back to the built-in 2D orb UI.
- `onPerf(infoJson)` — adaptive quality notifications.

## Procedural animation (rig verified, no authored clips)

The bundled GLB contains **0 animation clips**, 67 skin joints
(`Armature -> Hips -> Spine -> Spine1 -> Spine2 -> Neck -> Head`, shoulders/arms,
jaw, eye bones, four orbicularis bones and a 4-bone ponytail chain) and 66
morph targets on the skinned meshes. Every motion is generated procedurally and
applied only to controls discovered at load time; the GLB is never modified:

- **Breathing** — `Spine`, `Spine1`, `Spine2` rotation plus real `LeftShoulder`/
  `RightShoulder` local-Y lift.
- **Blink** — fast-close/slower-open envelope on `eyeBlinkLeft` + `eyeBlinkRight`
  morphs (with occasional double blinks). Eyelid/orbicularis bones are also
  detected and reported but morphs are the verified primary path.
- **Gaze** — subtle smoothed `eyeLook*` morphs (8 targets) with state-specific
  wander/bias, plus matching subtle head yaw so eye and head direction agree.
- **Head / body** — state moods for `idle`, `listening`, `thinking`, `speaking`,
  `error`; idle sway, attentive listening tilt/nods, thinking knit-brow and
  upward gaze, error concern/frown; ponytail follow-through. All state changes
  ease through an exponential mood filter.
- **Speaking** — head/chest speech-energy motion and nods only while real TTS
  playback is active; mouth visemes are driven solely by real TTS event
  snapshots (never by `AssistantMode` alone).
- **Robustness** — if facial controls are absent from a future asset, `rig.js`
  reports the limitation in `rig.limitations`/`debugInfo()` and leaves those
  controls un-driven (no fake deformation). Missing core skeleton bones fail
  over to the 2D orb with a clear error.

## Lip-sync behaviour (real PCM amplitude + honest fallback)

To drive lip-sync from the actual voice audio rather than only text timing,
`PoojaVoiceManager` synthesizes each reply with `TextToSpeech.synthesizeToFile`
and plays the decoded PCM through `AudioTrack`:

1. **Real audio analysis** — `WavPcm` decodes the synthesized WAV (8/16/24/32-bit
   PCM, float32, extensible format, stereo downmix), computes normalized RMS
   over 40 ms windows from the real samples, and the playback thread emits the
   amplitude aligned with `AudioTrack.getPlaybackHeadPosition()`.
2. **Deterministic envelope mapping** — `amplitudeToEnvelope(rms)` in
   `lipsync.js` uses a fixed gain/noise gate (silence → 0, loud → 1). It is never
   random and never runs without active playback.
3. **Real playback gating** — the avatar only animates while real audio is
   playing; `onDone`/`onError`/`onStop`/interrupt close the mouth immediately.
   If TTS never starts, the mouth never moves, regardless of `AssistantMode`.
4. **Viseme shape from text** — the spoken text is mapped to Oculus/ARKit viseme
   morph targets (`viseme_aa`, `viseme_PP`, `jawOpen`, `mouthFunnel`, …) with
   co-articulation blending; the measured amplitude scales these shapes.
5. **Text fallback** — if `synthesizeToFile` or `AudioTrack` fails on a device,
   the manager falls back to normal `TextToSpeech.speak()` and reports
   `tts-text-fallback`. The avatar then uses the text/word-timing schedule gated
   by real `onStart` / `onRangeStart` / `onDone` callbacks (never fake amplitude).

When the "Voice Lip-Sync" setting is off, the mouth stays closed while speaking
and only body/facial expression animates.

## Avatar asset provenance & license

- Base model: `mpfb.glb` from [met4citizen/TalkingHead](https://github.com/met4citizen/TalkingHead)
  (`avatars/mpfb.glb`), a MakeHuman/MPFB female character released **CC0 1.0**
  (public domain). MakeHuman-generated characters and MPFB assets are CC0.
- POOJA modifications: skin diffuse shifted to a warm Indian skin tone; outfit
  diffuse recolored to an ice-white/royal-blue futuristic top with deep blue
  bottoms; hair dark brown/black; teeth/tongue/eye textures resized; all
  textures downscaled (max 1024 px) and re-encoded; geometry quantized and
  meshopt-compressed via `@gltf-transform/*` + `meshoptimizer`.
- Morph targets: 66 ARKit blendshapes + Oculus visemes are authored in the base
  asset (not generated here).
- Textures: see embedded glTF images; all derived from the CC0 source above.

## Third-party licenses

- **three.js r160** — MIT © 2010–2023 three.js authors.
- **meshoptimizer** (MeshoptDecoder embedded in the bundle) — MIT © Arseny Kapoulkine.
- **MakeHuman / MPFB base avatar** — CC0 1.0.
