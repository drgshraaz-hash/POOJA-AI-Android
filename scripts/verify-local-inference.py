#!/data/data/com.termux/files/usr/bin/python3
"""Real on-device verification of the packaged DREAM AI llama.cpp engine.

Loads the exact packaged app/src/main/jniLibs/arm64-v8a/libdream_llama.so and
runs genuine llama.cpp inference on a real GGUF model on Android arm64:
  1. native library loads,
  2. GGUF model loads and real text is generated,
  3. Hindi/Hinglish prompt produces a Devanagari Hindi response,
  4. switching to a second GGUF model works and answers again,
  5. Stop/cancel aborts an in-flight generation.

Usage:
  python3 scripts/verify-local-inference.py \
      --model1 /path/qwen2.5-1.5b-instruct-q4_k_m.gguf \
      --model2 /path/qwen2.5-0.5b-instruct-q4_k_m.gguf
"""
import argparse
import ctypes
import sys
import time
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DEFAULT_LIB = REPO / "app/src/main/jniLibs/arm64-v8a/libdream_llama.so"

GEN = (
    "<|im_start|>system\nYou are DREAM AI, a helpful female Indian AI companion. "
    "Reply naturally and briefly.<|im_end|>\n"
    "<|im_start|>user\n{prompt}<|im_end|>\n"
    "<|im_start|>assistant\n"
)


def setup(lib_path: Path):
    lib = ctypes.CDLL(str(lib_path))
    lib.dream_llama_test_generate.argtypes = [
        ctypes.c_char_p, ctypes.c_char_p, ctypes.c_int, ctypes.c_float,
        ctypes.c_int, ctypes.c_int, ctypes.c_char_p, ctypes.c_int,
        ctypes.c_char_p, ctypes.c_int,
    ]
    lib.dream_llama_test_generate.restype = ctypes.c_int
    lib.dream_llama_test_cancel.argtypes = [
        ctypes.c_char_p, ctypes.c_char_p, ctypes.c_int, ctypes.c_float,
        ctypes.c_int, ctypes.c_int, ctypes.c_int,
    ]
    lib.dream_llama_test_cancel.restype = ctypes.c_int
    return lib


def generate(lib, model: Path, prompt: str, max_tokens=128, temperature=0.2,
             context_size=2048, threads=4):
    out = ctypes.create_string_buffer(128 * 1024)
    err = ctypes.create_string_buffer(16 * 1024)
    full = GEN.format(prompt=prompt)
    started = time.time()
    rc = lib.dream_llama_test_generate(
        str(model).encode("utf-8"), full.encode("utf-8"),
        int(max_tokens), ctypes.c_float(temperature),
        int(context_size), int(threads),
        out, len(out), err, len(err),
    )
    elapsed = time.time() - started
    return rc, out.value.decode("utf-8", "replace"), err.value.decode("utf-8", "replace"), elapsed


def devanagari_count(text: str) -> int:
    return sum(1 for ch in text if "\u0900" <= ch <= "\u097f")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--lib", default=str(DEFAULT_LIB))
    parser.add_argument("--model1", required=True)
    parser.add_argument("--model2", default="")
    parser.add_argument("--context", type=int, default=2048)
    parser.add_argument("--threads", type=int, default=4)
    args = parser.parse_args()

    lib_path = Path(args.lib)
    model1 = Path(args.model1)
    model2 = Path(args.model2) if args.model2 else None
    if not lib_path.exists():
        print(f"FAIL: native library missing: {lib_path}")
        return 2
    if not model1.exists():
        print(f"FAIL: model missing: {model1}")
        return 2

    print(f"[1] Loading native library: {lib_path}")
    lib = setup(lib_path)
    print("    OK: libdream_llama.so loaded on Android arm64")

    print(f"[2] Loading GGUF + generating real text: {model1.name}")
    rc, text, err, elapsed = generate(
        lib, model1, "नमस्ते! आप कौन हैं? एक छोटा वाक्य में बताइए।",
        max_tokens=96, temperature=0.1, context_size=args.context, threads=args.threads)
    if rc != 0 or not text.strip():
        print(f"FAIL: rc={rc} err={err}")
        return 3
    print(f"    rc=0 elapsed={elapsed:.2f}s chars={len(text)}")
    print("    output:", text.replace("\n", " ")[:300])

    print("[3] Hindi response check (Devanagari output)")
    hi_rc, hi_text, hi_err, hi_elapsed = generate(
        lib, model1, "भारत की राजधानी क्या है? केवल एक छोटा हिंदी वाक्य लिखो।",
        max_tokens=64, temperature=0.0, context_size=args.context, threads=args.threads)
    if hi_rc != 0 or not hi_text.strip():
        print(f"FAIL: Hindi generation rc={hi_rc} err={hi_err}")
        return 4
    dev = devanagari_count(hi_text)
    print(f"    rc=0 elapsed={hi_elapsed:.2f}s devanagari_chars={dev}")
    print("    output:", hi_text.replace("\n", " ")[:300])
    if dev < 4:
        print("FAIL: Hindi response does not contain Devanagari text")
        return 4
    print("    OK: real Hindi generation verified")

    if model2 and model2.exists():
        print(f"[4] Model switch: unloading first model, loading {model2.name}")
        rc2, text2, err2, elapsed2 = generate(
            lib, model2, "Say hello in one short English sentence.",
            max_tokens=48, temperature=0.0, context_size=args.context, threads=args.threads)
        if rc2 != 0 or not text2.strip():
            print(f"FAIL: model switch rc={rc2} err={err2}")
            return 5
        print(f"    rc=0 elapsed={elapsed2:.2f}s")
        print("    output:", text2.replace("\n", " ")[:300])
        # Switch back to model1 to prove repeated unload/load works.
        rc3, text3, err3, _ = generate(
            lib, model1, "What is 2+2? Reply with the number only.",
            max_tokens=24, temperature=0.0, context_size=args.context, threads=args.threads)
        if rc3 != 0 or not text3.strip():
            print(f"FAIL: switch back rc={rc3} err={err3}")
            return 5
        print("    switch back output:", text3.replace("\n", " ")[:120])
        print("    OK: model switching verified")
    else:
        print("[4] Model switching skipped (single model provided)")

    print("[5] Stop/cancel check (abort in-flight generation)")
    full = GEN.format(prompt="Write a long paragraph about the sun and the moon in Hindi.")
    cancel_rc = lib.dream_llama_test_cancel(
        str(model1).encode("utf-8"), full.encode("utf-8"),
        256, ctypes.c_float(0.7), int(args.context), int(args.threads), 150)
    if cancel_rc != 0:
        print(f"FAIL: cancellation return={cancel_rc} (0 expected)")
        return 6
    print("    OK: in-flight native generation aborted by cancel()")

    print("ALL ON-DEVICE NATIVE INFERENCE CHECKS PASSED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
