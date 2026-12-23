# POOJA AI — 3D Avatar Web Layer

Offline Three.js renderer that powers the full-screen 3D female avatar on the
Voice tab of POOJA AI Android. It runs inside a local `WebView` served by
`WebViewAssetLoader` (`https://appassets.androidplatform.net/assets/avatar/`).
No network access is used at runtime.

## Files

| File | Purpose |
| --- | --- |
| `src/main.js` | Three.js scene, GLB loading, lighting, blink/gaze/head animation, 5 states, adaptive quality, native bridge. |
| `src/lipsync.js` | Pure (DOM-free) Hindi/Hinglish/Latin viseme schedule + `VisemeTrack` used for TTS lip-sync. Unit-tested. |
| `test/lipsync.test.mjs` | Bun unit tests for phoneme mapping, schedule timing, re-anchoring and sustain behaviour. |
| `test/bundle.smoke.mjs` | Executes the built bundle with DOM stubs to verify the bridge/error fallback path. |
| `../app/src/main/assets/avatar/avatar.js` | Built IIFE bundle (Three.js r160 + GLTFLoader + MeshoptDecoder + RoomEnvironment + app code), ~0.6 MB. |
| `../app/src/main/assets/avatar/index.html` | Minimal transparent page with the canvas. |
| `../app/src/main/assets/avatar/pooja_avatar.glb` | Optimized GLB avatar (~5.7 MB): quantized + meshopt-compressed, 66 ARKit/viseme morph targets. |

## Build & test

Requires [Bun](https://bun.sh). From this directory:

```bash
bun install
bun run test      # builds bundle, runs unit tests + bundle smoke test
bun run build     # only rebuilds ../app/src/main/assets/avatar/avatar.js
```

Three.js is pinned to `0.160.0` in `package.json`/`bun.lock` and bundled, so the
Android app needs no JS runtime dependency at build or run time beyond the
committed assets.

## Native bridge contract

`window.PoojaAvatar` (called from Kotlin via `evaluateJavascript`):

- `setState(state)` — `idle | listening | thinking | speaking | error`
- `setSpeech({ active, session, seq, text, rate, rangeStart, rangeEnd })` — real
  TTS playback snapshot. `session` changes on every TTS `onStart`; `seq` changes
  on `onRangeStart`/`onDone`/`onError`/`onStop`.
- `setConfig({ intensity, voiceSync, backgroundFx })` — live settings
  (`backgroundFx` is rendered by Compose behind the transparent WebView).
- `setPaused(boolean)` — pause/resume the render loop (lifecycle, tab hidden).
- `debugInfo()` — JSON diagnostics.

`window.PoojaNative` (implemented by Kotlin `@JavascriptInterface`):

- `onAvatarReady(infoJson)`
- `onAvatarError(message)` — WebView then falls back to the built-in 2D orb UI.
- `onPerf(infoJson)` — adaptive quality notifications.

## Lip-sync behaviour (honest scope)

Android `TextToSpeech.speak()` does not expose PCM/amplitude in its public
callback API. To keep the existing Hindi female TTS engine untouched, lip-sync
is driven by:

1. **Real playback gating** — `UtteranceProgressListener.onStart` starts the
   speaking session; `onDone`/`onError`/`onStop` stop it immediately. If TTS
   never starts, the mouth never moves, regardless of `AssistantMode`.
2. **Real word timing** — `onRangeStart` offsets re-anchor the viseme cursor to
   the word actually being spoken.
3. **Phoneme/viseme schedule** — the spoken text is mapped to Oculus/ARKit
   viseme morph targets (`viseme_aa`, `viseme_PP`, `jawOpen`, `mouthFunnel`, …)
   with co-articulation blending and smooth per-frame lerp.
4. **Sustained tail** — if TTS audio outlasts the estimated text duration, a
   gentle articulation cycle keeps running until `onDone` arrives.

It is not PCM amplitude analysis. When the "Voice Lip-Sync" setting is off, the
mouth stays closed while speaking and only body/facial expression animates.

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
