#!/data/data/com.termux/files/usr/bin/bash
# Builds the real native DREAM AI offline engine (llama.cpp + JNI wrapper)
# for Android arm64-v8a using the Termux clang toolchain (no Android NDK
# binary distribution required).
#
# Outputs:
#   app/src/main/jniLibs/arm64-v8a/libdream_llama.so
#   app/src/main/jniLibs/arm64-v8a/libc++_shared.so
#
# Usage (from repo root):
#   bash scripts/build-llama-android.sh
# Optional environment:
#   LLAMA_CPP_DIR=/path/to/llama.cpp   (default: $TMPDIR/llama.cpp, cloned)
#   LLAMA_GIT_REF=525dba5653262812d0a607e9ef1d81a9c74a2fee
#   SKIP_LLAMA_BUILD=1                 (reuse existing $BUILD_DIR static libs)
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
TMP_ROOT="${TMPDIR:-/data/data/com.termux/files/usr/tmp}/opencode"
LLAMA_CPP_DIR="${LLAMA_CPP_DIR:-$TMP_ROOT/llama.cpp}"
LLAMA_GIT_REF="${LLAMA_GIT_REF:-525dba5653262812d0a607e9ef1d81a9c74a2fee}"
BUILD_DIR="$LLAMA_CPP_DIR/build-android"
OUT_DIR="$REPO_ROOT/app/src/main/jniLibs/arm64-v8a"

CC="${CC:-$PREFIX/bin/clang}"
CXX="${CXX:-$PREFIX/bin/clang++}"
CMAKE="${CMAKE:-$PREFIX/bin/cmake}"

if [ ! -d "$LLAMA_CPP_DIR/src" ]; then
  mkdir -p "$(dirname "$LLAMA_CPP_DIR")"
  git clone --filter=blob:none https://github.com/ggml-org/llama.cpp.git "$LLAMA_CPP_DIR"
  git -C "$LLAMA_CPP_DIR" checkout "$LLAMA_GIT_REF"
fi

if [ "${SKIP_LLAMA_BUILD:-0}" != "1" ]; then
  cmake -S "$LLAMA_CPP_DIR" -B "$BUILD_DIR" -G "Unix Makefiles" \
    -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR=aarch64 \
    -DCMAKE_C_COMPILER="$CC" -DCMAKE_CXX_COMPILER="$CXX" \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
    -DBUILD_SHARED_LIBS=OFF \
    -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_BACKEND_DL=OFF \
    -DGGML_CPU_ALL_VARIANTS=OFF -DGGML_LLAMAFILE=OFF -DGGML_CCACHE=OFF \
    -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_TOOLS=OFF \
    -DLLAMA_BUILD_SERVER=OFF -DLLAMA_BUILD_COMMON=OFF -DLLAMA_BUILD_APP=OFF \
    -DLLAMA_CURL=OFF \
    -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16
  cmake --build "$BUILD_DIR" -j8
fi

mkdir -p "$OUT_DIR"
"$CXX" -shared -fPIC -O3 -std=c++17 \
  -I"$LLAMA_CPP_DIR/include" -I"$LLAMA_CPP_DIR/ggml/include" \
  -I"$LLAMA_CPP_DIR/src" -I"$LLAMA_CPP_DIR/ggml/src" \
  "$REPO_ROOT/app/src/main/cpp/llama_jni.cpp" \
  -Wl,--start-group \
    "$BUILD_DIR/src/libllama.a" \
    "$BUILD_DIR/ggml/src/libggml.a" \
    "$BUILD_DIR/ggml/src/libggml-cpu.a" \
    "$BUILD_DIR/ggml/src/libggml-base.a" \
    "$BUILD_DIR/vendor/wuffs/libvendor-wuffs.a" \
    "$BUILD_DIR/vendor/hash/libvendor-hash.a" \
  -Wl,--end-group \
  -llog -lm -ldl -lc++_shared \
  -Wl,-soname,libdream_llama.so \
  -o "$OUT_DIR/libdream_llama.so"

cp "$PREFIX/lib/libc++_shared.so" "$OUT_DIR/libc++_shared.so"

echo "Built: $OUT_DIR/libdream_llama.so"
echo "Packaged C++ runtime: $OUT_DIR/libc++_shared.so"
