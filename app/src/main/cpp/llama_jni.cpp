// DREAM AI — real llama.cpp JNI bridge for Android ARM64.
//
// Exposes the native methods used by com.pooja.ai.data.localai.LlamaCppEngine
// and a small C test entry point used to verify genuine on-device inference
// of the packaged libdream_llama.so.
//
// No mocking, no hard-coded answers: every token comes from llama.cpp.

#include <jni.h>
#include <android/log.h>

#include "llama.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <functional>
#include <mutex>
#include <random>
#include <string>
#include <thread>
#include <vector>

#define LOG_TAG "DreamLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::once_flag g_backend_once;
std::mutex g_log_mutex;
std::string g_last_log;
thread_local std::string g_last_error;

void set_error(const std::string& message) {
    g_last_error = message;
}

std::string get_last_error() {
    if (!g_last_error.empty()) return g_last_error;
    std::lock_guard<std::mutex> lock(g_log_mutex);
    if (!g_last_log.empty()) return g_last_log;
    return "unknown llama.cpp error";
}

void clear_error() {
    g_last_error.clear();
}

void dream_log_callback(enum ggml_log_level level, const char* text, void* /*user_data*/) {
    if (text == nullptr) return;
    {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        // Keep the tail of the most recent llama.cpp log lines for error reporting.
        if (g_last_log.size() > 4096) g_last_log.clear();
        g_last_log += text;
    }
    if (level == GGML_LOG_LEVEL_ERROR) {
        LOGE("%s", text);
    }
}

void ensure_backend() {
    std::call_once(g_backend_once, [] {
        llama_log_set(dream_log_callback, nullptr);
        llama_backend_init();
    });
}

struct DreamLlamaHandle {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    int n_ctx = 0;
    int n_threads = 0;
    std::atomic<bool> cancel{false};
    std::mutex gen_mutex;
};

bool abort_callback(void* data) {
    auto* handle = static_cast<DreamLlamaHandle*>(data);
    return handle == nullptr || handle->cancel.load(std::memory_order_relaxed);
}

// Convert valid UTF-8 to UTF-16 for robust JNI NewString (handles Hindi + emoji).
std::vector<jchar> utf8_to_utf16(const std::string& input) {
    std::vector<jchar> out;
    out.reserve(input.size());
    size_t i = 0;
    const size_t n = input.size();
    while (i < n) {
        const unsigned char c = static_cast<unsigned char>(input[i]);
        uint32_t cp = 0xFFFD;
        size_t len = 1;
        if (c < 0x80) {
            cp = c;
        } else if ((c >> 5) == 0x6 && i + 1 < n) {
            cp = (static_cast<uint32_t>(c & 0x1F) << 6) |
                 static_cast<uint32_t>(input[i + 1] & 0x3F);
            len = 2;
        } else if ((c >> 4) == 0xE && i + 2 < n) {
            cp = (static_cast<uint32_t>(c & 0x0F) << 12) |
                 (static_cast<uint32_t>(input[i + 1] & 0x3F) << 6) |
                 static_cast<uint32_t>(input[i + 2] & 0x3F);
            len = 3;
        } else if ((c >> 3) == 0x1E && i + 3 < n) {
            cp = (static_cast<uint32_t>(c & 0x07) << 18) |
                 (static_cast<uint32_t>(input[i + 1] & 0x3F) << 12) |
                 (static_cast<uint32_t>(input[i + 2] & 0x3F) << 6) |
                 static_cast<uint32_t>(input[i + 3] & 0x3F);
            len = 4;
        }
        i += len;
        if (cp <= 0xFFFF) {
            out.push_back(static_cast<jchar>(cp));
        } else if (cp <= 0x10FFFF) {
            cp -= 0x10000;
            out.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        } else {
            out.push_back(static_cast<jchar>(0xFFFD));
        }
    }
    return out;
}

// Returns the byte length of the longest prefix of `s` that ends on a complete
// UTF-8 code point. A tokenizer can split a multi-byte character across tokens.
size_t utf8_complete_prefix(const std::string& s) {
    size_t i = 0;
    size_t last_complete = 0;
    const size_t n = s.size();
    while (i < n) {
        const unsigned char c = static_cast<unsigned char>(s[i]);
        size_t len = 0;
        if (c < 0x80) {
            len = 1;
        } else if ((c >> 5) == 0x6) {
            len = 2;
        } else if ((c >> 4) == 0xE) {
            len = 3;
        } else if ((c >> 3) == 0x1E) {
            len = 4;
        }
        if (len == 0) {
            // Stray continuation/invalid byte: treat it as a single unit so we
            // never get stuck, the UTF-16 conversion will map it to U+FFFD.
            i += 1;
            last_complete = i;
            continue;
        }
        if (i + len > n) break; // incomplete character at the tail
        bool ok = true;
        for (size_t k = 1; k < len; ++k) {
            if ((static_cast<unsigned char>(s[i + k]) >> 6) != 0x2) {
                ok = false;
                break;
            }
        }
        if (!ok) {
            i += 1;
            last_complete = i;
            continue;
        }
        i += len;
        last_complete = i;
    }
    return last_complete;
}

std::string token_to_piece(const llama_vocab* vocab, llama_token token) {
    char buf[256];
    int n = llama_token_to_piece(vocab, token, buf, static_cast<int32_t>(sizeof(buf)), 0, true);
    if (n >= 0) return std::string(buf, static_cast<size_t>(n));
    const int needed = -n;
    if (needed <= 0 || needed > (1 << 20)) return "";
    std::vector<char> dynamic_buf(static_cast<size_t>(needed));
    n = llama_token_to_piece(vocab, token, dynamic_buf.data(), needed, 0, true);
    if (n < 0) return "";
    return std::string(dynamic_buf.data(), static_cast<size_t>(n));
}

struct GenerateResult {
    int code = 0; // 0 = success, 1 = cancelled, negative = error
    std::string text;
    std::string error;
};

/**
 * Runs real llama.cpp generation for `prompt` with streaming pieces.
 * The callback receives complete UTF-8 chunks as they are generated.
 */
GenerateResult run_generate(
    DreamLlamaHandle* handle,
    const std::string& prompt,
    int max_tokens,
    float temperature,
    const std::function<void(const std::string&)>& on_piece
) {
    GenerateResult result;
    if (handle == nullptr || handle->ctx == nullptr || handle->model == nullptr) {
        result.code = -1;
        result.error = "Local model context उपलब्ध नहीं है।";
        return result;
    }
    std::lock_guard<std::mutex> gen_lock(handle->gen_mutex);

    if (handle->cancel.load(std::memory_order_relaxed)) {
        result.code = 1;
        return result;
    }

    llama_context* ctx = handle->ctx;
    const llama_model* model = handle->model;
    const llama_vocab* vocab = llama_model_get_vocab(model);

    if (vocab == nullptr) {
        result.code = -2;
        result.error = "Model vocabulary उपलब्ध नहीं है।";
        return result;
    }
    if (llama_model_has_encoder(model)) {
        result.code = -2;
        result.error = "यह model encoder-only है; DREAM Personal AI के लिए decoder LLM GGUF चाहिए।";
        return result;
    }

    llama_memory_clear(llama_get_memory(ctx), true);

    // Tokenize the full ChatML prompt.
    const int32_t prompt_len = static_cast<int32_t>(prompt.size());
    int32_t n_prompt = -llama_tokenize(
        vocab, prompt.c_str(), prompt_len, nullptr, 0, true, true);
    if (n_prompt <= 0) {
        // Some tokenizers may not return a negative estimate; retry with an
        // explicit upper-bound buffer.
        std::vector<llama_token> estimate(std::max<size_t>(prompt.size() + 32, 64));
        n_prompt = llama_tokenize(
            vocab, prompt.c_str(), prompt_len, estimate.data(),
            static_cast<int32_t>(estimate.size()), true, true);
        if (n_prompt < 0) {
            result.code = -2;
            result.error = "Prompt tokenize नहीं हो सका।";
            return result;
        }
        n_prompt = std::max<int32_t>(0, n_prompt);
    }
    if (n_prompt <= 0) {
        result.code = -2;
        result.error = "Prompt खाली है।";
        return result;
    }

    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt));
    int32_t tokenized = llama_tokenize(
        vocab, prompt.c_str(), prompt_len, tokens.data(),
        static_cast<int32_t>(tokens.size()), true, true);
    if (tokenized < 0) {
        result.code = -2;
        result.error = "Prompt tokenize नहीं हो सका।";
        return result;
    }
    tokens.resize(static_cast<size_t>(tokenized));

    int max_new = std::clamp(max_tokens, 1, 2048);
    const int n_ctx = handle->n_ctx;
    if (static_cast<int>(tokens.size()) + max_new > n_ctx) {
        const int max_prompt = std::max(16, n_ctx - max_new);
        if (static_cast<int>(tokens.size()) > max_prompt) {
            // Keep the beginning (system persona) and the most recent turns.
            const int keep_head = std::min(64, max_prompt / 4);
            const int keep_tail = max_prompt - keep_head;
            std::vector<llama_token> trimmed;
            trimmed.reserve(static_cast<size_t>(max_prompt));
            trimmed.insert(trimmed.end(), tokens.begin(), tokens.begin() + keep_head);
            trimmed.insert(trimmed.end(), tokens.end() - keep_tail, tokens.end());
            tokens.swap(trimmed);
        }
        const int room = n_ctx - static_cast<int>(tokens.size());
        max_new = std::max(1, std::min(max_new, room));
    }
    if (static_cast<int>(tokens.size()) + max_new > n_ctx) {
        // Context too small for even the prompt + one token: trim harder.
        const int keep = std::max(8, n_ctx - max_new - 4);
        if (static_cast<int>(tokens.size()) > keep) {
            tokens.erase(tokens.begin() + keep, tokens.end());
        }
        max_new = std::max(1, n_ctx - static_cast<int>(tokens.size()));
    }

    llama_batch_ext* batch = llama_batch_ext_init(ctx);
    if (batch == nullptr) {
        result.code = -2;
        result.error = "llama.cpp batch allocate नहीं हो सका।";
        return result;
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    sparams.no_perf = true;
    llama_sampler* sampler = llama_sampler_chain_init(sparams);
    if (sampler == nullptr) {
        llama_batch_ext_free(batch);
        result.code = -2;
        result.error = "llama.cpp sampler allocate नहीं हो सका।";
        return result;
    }
    if (temperature <= 0.01f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    } else {
        const int n_vocab = llama_vocab_n_tokens(vocab);
        llama_sampler_chain_add(
            sampler, llama_sampler_init_penalties(n_vocab, 64, 1.08f, 0.0f, 0.0f));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
        llama_sampler_chain_add(
            sampler, llama_sampler_init_temp(std::clamp(temperature, 0.01f, 2.0f)));
        const uint32_t seed = static_cast<uint32_t>(
            std::chrono::high_resolution_clock::now().time_since_epoch().count() ^
            reinterpret_cast<uintptr_t>(handle));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(seed));
    }

    const uint32_t batch_chunk = std::max<uint32_t>(
        1, std::min<uint32_t>(512, static_cast<uint32_t>(n_ctx)));

    auto process_chunk = [&](size_t start, size_t count, int pos_base, bool output_logits) -> int32_t {
        llama_batch_ext_clear(batch);
        for (size_t i = 0; i < count; ++i) {
            const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[start + i]);
            if (idx < 0) return -1;
            llama_pos pos = static_cast<llama_pos>(pos_base + static_cast<int>(i));
            if (!llama_batch_ext_set_pos(batch, idx, &pos)) return -1;
            if (output_logits && i + 1 == count) {
                if (!llama_batch_ext_set_output_logits(batch, idx, true)) return -1;
            }
        }
        return llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
    };

    int32_t rc = 0;
    size_t offset = 0;
    const size_t total_prompt = tokens.size();
    while (offset < total_prompt) {
        if (handle->cancel.load(std::memory_order_relaxed)) {
            result.code = 1;
            break;
        }
        const uint32_t chunk = static_cast<uint32_t>(
            std::min<size_t>(batch_chunk, total_prompt - offset));
        const bool is_last_chunk = offset + chunk >= total_prompt;
        rc = process_chunk(offset, chunk, static_cast<int>(offset), is_last_chunk);
        if (rc != 0) {
            result.code = handle->cancel.load(std::memory_order_relaxed) ? 1 : -3;
            if (result.code != 1) {
                result.error = "Prompt process विफल (llama_process=$rc)";
            }
            break;
        }
        offset += chunk;
    }

    if (result.code == 0) {
        std::string pending_utf8;
        int n_generated = 0;
        llama_pos next_pos = static_cast<llama_pos>(total_prompt);
        std::vector<llama_token> gen_batch_tokens;
        gen_batch_tokens.reserve(1);

        while (n_generated < max_new) {
            if (handle->cancel.load(std::memory_order_relaxed)) {
                result.code = 1;
                break;
            }
            const llama_token new_token = llama_sampler_sample(sampler, ctx, -1);
            if (new_token == LLAMA_TOKEN_NULL) {
                result.code = -4;
                result.error = "Sampling विफल रही।";
                break;
            }
            if (llama_vocab_is_eog(vocab, new_token)) {
                break;
            }
            pending_utf8 += token_to_piece(vocab, new_token);
            const size_t complete = utf8_complete_prefix(pending_utf8);
            if (complete > 0) {
                const std::string chunk_text = pending_utf8.substr(0, complete);
                pending_utf8.erase(0, complete);
                result.text += chunk_text;
                if (on_piece) on_piece(chunk_text);
            }
            ++n_generated;
            if (n_generated >= max_new) break;

            if (handle->cancel.load(std::memory_order_relaxed)) {
                result.code = 1;
                break;
            }
            llama_batch_ext_clear(batch);
            const int32_t idx = llama_batch_ext_add_token(batch, 0, new_token);
            if (idx < 0) {
                result.code = -4;
                result.error = "Generation batch add विफल।";
                break;
            }
            const llama_pos pos = next_pos++;
            if (!llama_batch_ext_set_pos(batch, idx, &pos) ||
                !llama_batch_ext_set_output_logits(batch, idx, true)) {
                result.code = -4;
                result.error = "Generation batch set विफल।";
                break;
            }
            rc = llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
            if (rc != 0) {
                result.code = handle->cancel.load(std::memory_order_relaxed) ? 1 : -3;
                if (result.code != 1) {
                    result.error = "Generation process विफल (llama_process=$rc)";
                }
                break;
            }
        }
        if (result.code == 0 && !pending_utf8.empty()) {
            const size_t complete = utf8_complete_prefix(pending_utf8);
            if (complete > 0) {
                const std::string chunk_text = pending_utf8.substr(0, complete);
                result.text += chunk_text;
                if (on_piece) on_piece(chunk_text);
            }
        }
    }

    llama_sampler_free(sampler);
    llama_batch_ext_free(batch);
    llama_memory_clear(llama_get_memory(ctx), true);
    // Reset cancellation only after generation is completely finished.
    handle->cancel.store(false, std::memory_order_relaxed);
    return result;
}

DreamLlamaHandle* create_handle(
    const std::string& model_path,
    int n_threads,
    int n_ctx,
    std::string& error
) {
    ensure_backend();
    clear_error();

    if (model_path.empty()) {
        error = "Model path खाली है।";
        return nullptr;
    }
    const int context_size = std::clamp(n_ctx, 512, 8192);
    const int threads = std::clamp(n_threads, 1, 12);

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;

    llama_model* model = llama_model_load_from_file(model_path.c_str(), model_params);
    if (model == nullptr) {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        error = "GGUF model load नहीं हो सका";
        if (!g_last_log.empty()) error += ": " + g_last_log;
        return nullptr;
    }

    auto* handle = new DreamLlamaHandle();
    handle->model = model;
    handle->n_ctx = context_size;
    handle->n_threads = threads;

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(context_size);
    ctx_params.n_batch = std::min<uint32_t>(512, static_cast<uint32_t>(context_size));
    ctx_params.n_ubatch = std::min<uint32_t>(512, static_cast<uint32_t>(context_size));
    ctx_params.n_threads = threads;
    ctx_params.n_threads_batch = threads;
    ctx_params.n_seq_max = 1;
    ctx_params.abort_callback = abort_callback;
    ctx_params.abort_callback_data = handle;
    ctx_params.no_perf = true;

    handle->ctx = llama_init_from_model(model, ctx_params);
    if (handle->ctx == nullptr) {
        {
            std::lock_guard<std::mutex> lock(g_log_mutex);
            error = "llama context create नहीं हो सका";
            if (!g_last_log.empty()) error += ": " + g_last_log;
        }
        llama_model_free(model);
        delete handle;
        return nullptr;
    }
    return handle;
}

void free_handle(DreamLlamaHandle* handle) {
    if (handle == nullptr) return;
    handle->cancel.store(true, std::memory_order_relaxed);
    {
        std::lock_guard<std::mutex> gen_lock(handle->gen_mutex);
        if (handle->ctx != nullptr) {
            llama_free(handle->ctx);
            handle->ctx = nullptr;
        }
        if (handle->model != nullptr) {
            llama_model_free(handle->model);
            handle->model = nullptr;
        }
    }
    delete handle;
}

jstring new_jstring_utf8(JNIEnv* env, const std::string& utf8) {
    const std::vector<jchar> u16 = utf8_to_utf16(utf8);
    if (u16.empty()) return env->NewString(nullptr, 0);
    return env->NewString(u16.data(), static_cast<jsize>(u16.size()));
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* /*vm*/, void* /*reserved*/) {
    ensure_backend();
    return JNI_VERSION_1_6;
}

JNIEXPORT jlong JNICALL
Java_com_pooja_ai_data_localai_LlamaCppEngine_nativeCreate(
    JNIEnv* env, jclass /*clazz*/, jstring model_path, jint threads, jint context_size
) {
    if (model_path == nullptr) {
        set_error("Model path null है।");
        return 0;
    }
    const char* chars = env->GetStringUTFChars(model_path, nullptr);
    if (chars == nullptr) {
        set_error("Model path पढ़ा नहीं जा सका।");
        return 0;
    }
    std::string path(chars);
    env->ReleaseStringUTFChars(model_path, chars);

    std::string error;
    DreamLlamaHandle* handle = create_handle(path, threads, context_size, error);
    if (handle == nullptr) {
        set_error(error.empty() ? "Model load failed" : error);
        return 0;
    }
    return reinterpret_cast<jlong>(handle);
}

JNIEXPORT jint JNICALL
Java_com_pooja_ai_data_localai_LlamaCppEngine_nativeGenerate(
    JNIEnv* env, jclass /*clazz*/, jlong handle_ptr, jstring prompt,
    jint max_tokens, jfloat temperature, jobject callback
) {
    auto* handle = reinterpret_cast<DreamLlamaHandle*>(handle_ptr);
    if (handle == nullptr) {
        set_error("Local model context उपलब्ध नहीं है।");
        return -1;
    }
    if (prompt == nullptr) {
        set_error("Prompt null है।");
        return -1;
    }
    const char* chars = env->GetStringUTFChars(prompt, nullptr);
    if (chars == nullptr) {
        set_error("Prompt पढ़ा नहीं जा सका।");
        return -1;
    }
    std::string prompt_utf8(chars);
    env->ReleaseStringUTFChars(prompt, chars);

    jmethodID on_token = nullptr;
    if (callback != nullptr) {
        jclass cb_class = env->GetObjectClass(callback);
        if (cb_class != nullptr) {
            on_token = env->GetMethodID(cb_class, "onToken", "(Ljava/lang/String;)V");
            env->DeleteLocalRef(cb_class);
        }
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            on_token = nullptr;
        }
    }

    bool callback_failed = false;
    std::string callback_error;
    const GenerateResult result = run_generate(
        handle, prompt_utf8, max_tokens, temperature,
        [&](const std::string& piece) {
            if (on_token == nullptr || callback_failed) return;
            jstring jpiece = new_jstring_utf8(env, piece);
            if (jpiece == nullptr) {
                if (env->ExceptionCheck()) env->ExceptionClear();
                callback_failed = true;
                callback_error = "Token callback string allocate नहीं हो सका।";
                return;
            }
            env->CallVoidMethod(callback, on_token, jpiece);
            env->DeleteLocalRef(jpiece);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                callback_failed = true;
                callback_error = "Token callback exception आया।";
            }
        });

    if (result.code != 0) {
        if (result.code == 1) {
            set_error("Local AI generation रद्द कर दी गई।");
        } else if (!callback_failed) {
            set_error(result.error.empty() ? get_last_error() : result.error);
        }
        if (callback_failed) set_error(callback_error);
        return result.code == 1 ? 1 : -3;
    }
    if (callback_failed) {
        set_error(callback_error);
        return -5;
    }
    if (result.text.empty()) {
        set_error("Local model ने कोई text generate नहीं किया।");
        return -6;
    }
    clear_error();
    return 0;
}

JNIEXPORT void JNICALL
Java_com_pooja_ai_data_localai_LlamaCppEngine_nativeCancel(
    JNIEnv* /*env*/, jclass /*clazz*/, jlong handle_ptr
) {
    auto* handle = reinterpret_cast<DreamLlamaHandle*>(handle_ptr);
    if (handle != nullptr) {
        handle->cancel.store(true, std::memory_order_relaxed);
    }
}

JNIEXPORT void JNICALL
Java_com_pooja_ai_data_localai_LlamaCppEngine_nativeFree(
    JNIEnv* /*env*/, jclass /*clazz*/, jlong handle_ptr
) {
    auto* handle = reinterpret_cast<DreamLlamaHandle*>(handle_ptr);
    free_handle(handle);
}

JNIEXPORT jstring JNICALL
Java_com_pooja_ai_data_localai_LlamaCppEngine_nativeLastError(
    JNIEnv* env, jclass /*clazz*/
) {
    return new_jstring_utf8(env, get_last_error());
}

// ---------------------------------------------------------------------------
// C test entry point: verifies the exact packaged library performs real
// on-device llama.cpp inference. Used by scripts/verify-local-inference.sh.
// Returns 0 on success, 1 if cancelled, negative on error.
// ---------------------------------------------------------------------------
// Verifies native cancellation aborts an in-flight generation on a worker
// thread (used for Stop Generation verification on a real device).
JNIEXPORT jint JNICALL
dream_llama_test_cancel(
    const char* model_path,
    const char* prompt,
    jint max_tokens,
    jfloat temperature,
    jint context_size,
    jint threads,
    jint delay_ms
) {
    std::string error;
    DreamLlamaHandle* handle = create_handle(
        model_path != nullptr ? std::string(model_path) : std::string(),
        threads, context_size, error);
    if (handle == nullptr) return -10;

    const int wait_ms = std::clamp(static_cast<int>(delay_ms), 1, 10000);
    std::thread canceller([handle, wait_ms] {
        std::this_thread::sleep_for(std::chrono::milliseconds(wait_ms));
        handle->cancel.store(true, std::memory_order_relaxed);
    });
    const GenerateResult result = run_generate(
        handle,
        prompt != nullptr ? std::string(prompt) : std::string(),
        max_tokens, temperature, nullptr);
    canceller.join();
    free_handle(handle);
    return result.code == 1 ? 0 : (result.code == 0 ? 2 : -11);
}

JNIEXPORT jint JNICALL
dream_llama_test_generate(
    const char* model_path,
    const char* prompt,
    jint max_tokens,
    jfloat temperature,
    jint context_size,
    jint threads,
    char* out_buf,
    jint out_buf_len,
    char* err_buf,
    jint err_buf_len
) {
    if (out_buf != nullptr && out_buf_len > 0) out_buf[0] = '\0';
    if (err_buf != nullptr && err_buf_len > 0) err_buf[0] = '\0';

    std::string error;
    DreamLlamaHandle* handle = create_handle(
        model_path != nullptr ? std::string(model_path) : std::string(),
        threads, context_size, error);
    if (handle == nullptr) {
        if (err_buf != nullptr && err_buf_len > 0) {
            std::snprintf(err_buf, static_cast<size_t>(err_buf_len), "%s", error.c_str());
        }
        return -10;
    }

    const GenerateResult result = run_generate(
        handle,
        prompt != nullptr ? std::string(prompt) : std::string(),
        max_tokens, temperature, nullptr);

    free_handle(handle);

    if (result.code != 0) {
        const std::string message = result.error.empty() ? get_last_error() : result.error;
        if (err_buf != nullptr && err_buf_len > 0) {
            std::snprintf(err_buf, static_cast<size_t>(err_buf_len), "%s", message.c_str());
        }
        return result.code == 1 ? 1 : -11;
    }
    if (out_buf != nullptr && out_buf_len > 0) {
        std::snprintf(out_buf, static_cast<size_t>(out_buf_len), "%s", result.text.c_str());
    }
    return 0;
}

} // extern "C"
