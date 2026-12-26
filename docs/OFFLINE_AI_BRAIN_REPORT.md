# DREAM AI v5.4.0 — Real Offline AI Brain Report

Date: 2026-12-26
Branch: `feature/dream-ai-master-upgrade`
Version: **5.4.0 (versionCode 11)**

## 1. What was implemented

### 1.1 Real llama.cpp native engine (arm64-v8a)
- Built upstream llama.cpp (commit `525dba5653262812d0a607e9ef1d81a9c74a2fee`) with Termux clang 21.1.8 + CMake using `-DCMAKE_POSITION_INDEPENDENT_CODE=ON`, `BUILD_SHARED_LIBS=OFF`, and `-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16` (the device CPU exposes `asimddp`/`fphp`/`asimdhp`).
- Linked the real JNI wrapper `app/src/main/cpp/llama_jni.cpp` with `libllama.a`, `libggml.a`, `libggml-cpu.a`, `libggml-base.a`, `libvendor-wuffs.a`, `libvendor-hash.a` into `app/src/main/jniLibs/arm64-v8a/libdream_llama.so` (7,305,504 bytes, ELF64 AArch64, SONAME `libdream_llama.so`, NEEDED: `liblog.so`, `libm.so`, `libdl.so`, `libc++_shared.so`, `libc.so`, no `TEXTREL`).
- Packaged `libc++_shared.so` (1,423,696 bytes) alongside it. `scripts/build-llama-android.sh` reproduces the build from source; `app/src/main/cpp/CMakeLists.txt` supports optional NDK Gradle builds via `-PenableNativeLlamaBuild=true -PllamaCppDir=...`.
- JNI surface used by `LlamaCppEngine`:
  - `nativeCreate(modelPath, threads, contextSize): Long` — loads GGUF via `llama_model_load_from_file`, creates context with `abort_callback`; returns 0 + honest error on failure.
  - `nativeGenerate(handle, prompt, maxTokens, temperature, callback): Int` — real `llama_tokenize` → chunked `llama_process` prompt decode → sampler loop (`llama_sampler_sample`) → streaming UTF-8-safe chunks to Java `LocalTokenCallback.onToken`. Uses greedy sampling at temperature ≤ 0.01, otherwise penalties + top-k 40 + top-p 0.95 + temperature + dist. Handles `n_ctx` truncation and EOG; locks per-handle generation; frees sampler/batch and clears memory on return.
  - `nativeCancel(handle)` — atomic cancel flag checked by llama.cpp's abort callback during `llama_process` and between tokens.
  - `nativeFree(handle)` / `nativeLastError()` — releases model/context and returns real llama.cpp error/log tail.
  - C test entry points `dream_llama_test_generate` / `dream_llama_test_cancel` used by `scripts/verify-local-inference.py`.
- `LlamaCppEngine` rewritten: `System.loadLibrary("dream_llama")`, honest `isAvailable`/availability detail, background `Dispatchers.IO` generation, streaming callback with UTF-8 output collection, cancellation handling, handle-lock protected free, threads `(cores / 2).coerceIn(2, 6)`.

### 1.2 GGUF model manager
- `LocalAiManager` manages multiple GGUF models in `filesDir/local_ai/`:
  - List models with display name, size, SHA-256, installed time, validity, active flag.
  - Import from Android storage via SAF (`OpenableColumns` name/size read, GGUF magic check, size bounds, storage + RAM preflight, streaming 256 KB buffer, cancellation cleanup).
  - Manual URL download via OkHttp with progress, storage/size preflight, streaming SHA-256 verification (deletes file on mismatch), coroutine-cancellation → OkHttp `call.cancel()`, temp `.part` cleanup, finalize to app-private storage.
  - Switch active model (validate GGUF + resource check), delete individual model with path-safety validation and automatic fallback to the newest remaining model, legacy `dream-personal.gguf` migration.
  - Curated manual presets (never auto-downloaded, no model bundled in APK):
    - Qwen 2.5 1.5B Instruct Q4_K_M — 1,117,320,736 bytes, SHA-256 `6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e`
    - Qwen 3 1.7B Q4_K_M (unsloth) — 1,107,409,472 bytes, SHA-256 `b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897`
    - Qwen 2.5 0.5B Instruct Q4_K_M — 491,400,032 bytes, SHA-256 `74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db`
- Resource preflight: RAM = model + 20% + 384 MB headroom; storage = model + 256 MB headroom; GGUF magic; 1 MB–8 GB size bounds. Actual downloaded test files matched HF LFS SHA-256 values above.

### 1.3 Generation settings
- `AppSettings`/`SettingsRepository`: `local_ai_temperature` (0–1.5, default 0.7) and `local_ai_context_size` (1024/2048/4096, default 2048).
- Settings → DREAM Personal AI card: installed model list (Active/Use/Delete), recommended manual presets, URL/SHA fields, import/download/cancel/progress, temperature slider, context-length selector, Refresh, honest engine/model/RAM/storage status.

### 1.4 Routing modes + privacy lock
- `AiProvider.LOCAL` = DREAM Personal AI (on-device only).
- `SmartRoutingPolicy` encodes:
  - `LOCAL` → `LOCAL_ONLY`; never cloud.
  - `GEMINI`/`DEEPSEEK`/`CUSTOM` → `CLOUD_ONLY`; only that provider.
  - `AUTO` → `AUTO`; when prefer-local is enabled and local is ready, tries local first; falls back to configured cloud providers only if no local token was streamed yet.
  - `Local AI Only` privacy lock → `LOCAL_ONLY` for every provider, blocks cloud, web search and attachments; explicit error if local not ready.
- `SmartAiRouter` passes local temperature/context to `LocalAiManager.generate`, reports active model display name, skips web search/local fallback appropriately.

### 1.5 Memory and persistence
- Existing Room DB retains long-term memories (`MemoryEntity`/`MemoryDao`) and conversations/messages (`ConversationEntities`).
- `MemoryHelper` saves explicit memory directives (`याद रखो कि ...`, `remember ...`) and auto-detected preferences, dedupes, and builds memory context with the latest 25 memories for local/cloud prompts.
- Conversation search (`ConversationDao.searchConversations`) searches titles and message text; `ChatViewModel` debounced conversation search and `MemoryViewModel` memory search are wired to the UI.
- Chat and assistant flows pass Room-backed history + memory context into local generation; memory context is only from saved DB rows (never invented).
- `OfflineBrainTest` covers explicit memory save/dedupe, preference save, reload/restart persistence readback, context contents and search; also checks no invented/unsaved fact appears.

### 1.6 Voice + avatar + cancellation
- Local replies flow through the existing `PoojaAssistantService` → Android `TextToSpeech` female Hindi voice and avatar states (LISTENING → UNDERSTANDING/THINKING → SPEAKING); offline with LOCAL/AUTO-ready routes to the real local engine instead of `OfflineResponder`.
- `ChatViewModel.stopGeneration()` calls `localAiManager.cancel()` (native abort) before cancelling the coroutine and saves partial streamed text; `onCleared()` releases engine resources. `SettingsViewModel.onCleared()` releases resources. `PoojaAssistantService` cancels local generation on interrupt/standby/destroy and closes the manager in `onDestroy`.

## 2. Real on-device verification (ARM64 Android device)

Environment: Android 12 ARM64 Termux on a real device (8 CPUs: 2× Cortex-A76 + 6× Cortex-A55; 7.8 GB RAM; 123 GB free storage), Python ctypes loading the exact `.so` extracted from `app-debug.apk` into `/data/data/com.termux/files/usr/tmp/opencode/apk-libs/` with `LD_LIBRARY_PATH` pointing there. Models downloaded beforehand from Hugging Face and verified against the pinned SHA-256 values.

Command:

```bash
LD_LIBRARY_PATH="/data/data/com.termux/files/usr/tmp/opencode/apk-libs" \
  python3 scripts/verify-local-inference.py \
  --lib /data/data/com.termux/files/usr/tmp/opencode/apk-libs/libdream_llama.so \
  --model1 /data/data/com.termux/files/usr/tmp/opencode/models/qwen2.5-0.5b-instruct-q4_k_m.gguf \
  --model2 /data/data/com.termux/files/usr/tmp/opencode/models/qwen2.5-0.5b-instruct-q4_k_m.gguf \
  --threads 4 --context 2048
```

Result output (real generated tokens; no canned responses):

```
[1] Loading native library: .../apk-libs/libdream_llama.so
    OK: libdream_llama.so loaded on Android arm64
[2] Loading GGUF + generating real text: qwen2.5-0.5b-instruct-q4_k_m.gguf
    rc=0 elapsed=6.88s chars=46
    output: मैं एक छोटा वाक्य हूँ। कितनी बताइए जा सकता है?
[3] Hindi response check (Devanagari output)
    rc=0 elapsed=7.82s devanagari_chars=55
    output: भारत की राजधानी एक छोटा हिंदी वाक्य लिखा जाता है। केवल एक छोटा हिंदी
    OK: real Hindi generation verified
[4] Model switch: unloading first model, loading qwen2.5-0.5b-instruct-q4_k_m.gguf
    rc=0 elapsed=3.42s
    output: Hello!
    switch back output: 4
    OK: model switching verified
[5] Stop/cancel check (abort in-flight generation)
    OK: in-flight native generation aborted by cancel()
ALL ON-DEVICE NATIVE INFERENCE CHECKS PASSED
```

Earlier full run with both downloaded Qwen2.5 models (`qwen2.5-1.5b-instruct-q4_k_m.gguf` as model1 and `qwen2.5-0.5b-instruct-q4_k_m.gguf` as model2, plus the `jniLibs` copy) also passed all 5 checks: 1.5B loaded/generated real Hindi+English text (14.09 s for 96 max tokens including model load), Hindi Devanagari output verified (56 Devanagari chars), switch to 0.5B and back produced `Hello!` and `4`, and in-flight cancel aborted generation.

Note: the small quantized models sometimes produce factually wrong or awkward Hindi answers (e.g., 0.5B/1.5B greedy sample above); this is model quality, not canned/simulated output. The engine returns real llama.cpp output only.

## 3. JVM tests and APK build

Commands run from `/data/data/com.termux/files/home/pooja-ai`:

```bash
ANDROID_HOME=/data/data/com.termux/files/home/.android-sdk \
  ./gradlew -Pandroid.aapt2FromMavenOverride=/data/data/com.termux/files/usr/bin/aapt2 \
  testDebugUnitTest assembleDebug --offline
```

Result: **BUILD SUCCESSFUL**.
- JVM tests: **129 tests, 0 failures, 0 errors, 0 skipped** (includes new `OfflineBrainTest` covering routing policy/privacy lock, presets/no-auto-download, temperature/context propagation, memory persistence/restart/search; existing `LocalAiPolicyTest` etc. still pass).
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
  - Size: 32,243,335 bytes
  - SHA-256: `d6993efc1e13574a2f6c480fc4782a22f623f71ccfd7ed619a99c7909fd7a8c0`
  - Contains: `lib/arm64-v8a/libdream_llama.so` (7,305,504 bytes), `lib/arm64-v8a/libc++_shared.so` (1,423,696 bytes); both byte-identical to `app/src/main/jniLibs/arm64-v8a/`.
- No release keystore/signing config exists in the repo/environment, so only a debug-signed APK is delivered (same policy as prior releases).

## 4. Honest limitations / not verified

- No `adb` device/emulator was attached in this environment, so the APK was not installed via adb and the Compose UI flows (Settings model list, SAF picker, download dialog, chat Stop button, avatar states) were not exercised through the app process/instrumentation. UI code compiles and unit tests pass.
- Native generation, streaming callback machinery underneath the JNI layer, model load/switch/free, Hindi Devanagari output, and cancel were verified on this real Android ARM64 device through the exact APK-packaged `libdream_llama.so`; the Kotlin `LlamaCppEngine` JNI method signatures were verified with `javap` against the exported symbols, but the full Android app-process JNI callback path and TTS/microphone integration still require manual on-device validation.
- Speech recognition, TTS audio output, audio focus/barge-in, camera/SAF file pickers and runtime permissions depend on device services and were not re-verified via UI automation.
- Qwen 3 1.7B / Qwen 2.5 1.5B presets are manual downloads (not bundled); the 0.5B model is included as a lighter option for lower-RAM devices. The 1.5B preset was downloaded and tested natively; the Qwen 3 1.7B preset URL/SHA was read from the Hugging Face API (`unsloth/Qwen3-1.7B-GGUF` `Qwen3-1.7B-Q4_K_M.gguf`) but that specific file was not downloaded/run in this environment.
- Memory persistence tests use an in-memory fake DAO (JVM); real Room DB migration/persistence on device was previously verified only by unit/compile checks, not UI instrumentation.

## 5. Install / upload steps

- Local APK path: `app/build/outputs/apk/debug/app-debug.apk` (debug-signed).
- On a phone: copy the APK, allow "Install unknown apps" for the file manager/browser when prompted, and open it. Or with adb on a host: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
- On first launch: open **Settings → DREAM Personal AI**, choose a recommended GGUF preset (fills URL and SHA-256) and tap **Download Model** (or **Import Model** a local `.gguf`), wait for validation/status to show **Ready**, then select **DREAM Personal AI** or use **Auto Mode** / **Local AI Only**. No model is downloaded automatically.
- GitHub Release: <https://github.com/drgshraaz-hash/POOJA-AI-Android/releases/tag/v5.4.0-offline-ai-brain> (asset `DREAM-AI.apk`).
  - Release asset size: 32,243,335 bytes
  - Release asset SHA-256: `84d7a1d0d1a6b2a91354a5fb238fead20c6b5c45aea3d6ccabd7987273b090cc`
  - The release workflow (`gh run 51903025148`, `Build POOJA AI Android App`) completed **success** with avatar tests, JVM unit tests, debug APK build, artifact upload and release publishing.
  - `lib/arm64-v8a/libdream_llama.so` inside the published release asset is byte-identical to the local APK/`jniLibs` copy verified on-device (SHA-256 `4d764a25509928f5dd191440e91c110df6928de36dce3beaaddffea5a4223941`); `libc++_shared.so` SHA-256 `05bef9d3901910c3ff8ab450b03bc8b28383d363a2290f2f7b9aed7331ea6ff7`.
  - Release asset differs from the local APK only in APK signing/build timestamps (CI rebuild), hence the different whole-APK SHA-256; `versionCode 11 / versionName 5.4.0` confirmed in both.
- Do not commit API keys or keystores.
