#include "forge/llama_runtime.hpp"

#include <chrono>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <new>

#if defined(__ANDROID__)
#include <android/log.h>
#define FORGE_LOG_TAG "IridiumLlama"
#endif

#if defined(FORGE_HAS_LLAMA)
#include "llama.h"
#include "ggml-backend.h"
#endif

namespace forge {

#if defined(FORGE_HAS_LLAMA)
namespace {

std::mutex g_log_mutex;
char g_last_llama_error[384] = {};

void clear_last_llama_error() noexcept {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    g_last_llama_error[0] = '\0';
}

void copy_last_llama_error(char* dst, size_t cap) noexcept {
    if (dst == nullptr || cap == 0u) return;
    std::lock_guard<std::mutex> lock(g_log_mutex);
    std::snprintf(dst, cap, "%s", g_last_llama_error);
}

void forge_llama_log_callback(ggml_log_level level, const char* text, void* /*user_data*/) {
    if (text == nullptr || text[0] == '\0') return;
#if defined(__ANDROID__)
    int prio = ANDROID_LOG_DEBUG;
    if (level == GGML_LOG_LEVEL_ERROR) prio = ANDROID_LOG_ERROR;
    else if (level == GGML_LOG_LEVEL_WARN) prio = ANDROID_LOG_WARN;
    else if (level == GGML_LOG_LEVEL_INFO) prio = ANDROID_LOG_INFO;
    __android_log_print(prio, FORGE_LOG_TAG, "%s", text);
#endif
    if (level == GGML_LOG_LEVEL_ERROR) {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        size_t len = std::strlen(text);
        while (len > 0u && (text[len - 1u] == '\n' || text[len - 1u] == '\r')) {
            --len;
        }
        if (len > 0u) {
            size_t copy_len = (len < sizeof(g_last_llama_error) - 1u)
                ? len
                : (sizeof(g_last_llama_error) - 1u);
            std::memcpy(g_last_llama_error, text, copy_len);
            g_last_llama_error[copy_len] = '\0';
        }
    }
}

bool detect_gpu_backend() noexcept {
#if defined(FORGE_HAS_OPENCL) || defined(FORGE_HAS_VULKAN)
    ggml_backend_reg_t vulkan_reg = ggml_backend_reg_by_name("Vulkan");
    ggml_backend_reg_t opencl_reg = ggml_backend_reg_by_name("OpenCL");
    return vulkan_reg != nullptr || opencl_reg != nullptr;
#else
    return false;
#endif
}

} // namespace
#endif

LlamaRuntime::LlamaRuntime() noexcept
    : model_(nullptr), ctx_(nullptr), n_threads_(4), n_ctx_(2048), backend_initialized_(false), status_{} {
#if defined(FORGE_HAS_LLAMA)
    std::snprintf(status_, sizeof(status_), "llama.cpp linked — no GGUF model loaded");
#else
    std::snprintf(status_, sizeof(status_), "llama.cpp disabled at build time (set FORGE_ENABLE_LLAMA=ON)");
#endif
}

LlamaRuntime::~LlamaRuntime() noexcept {
    unload_model();
#if defined(FORGE_HAS_LLAMA)
    if (backend_initialized_) {
        llama_backend_free();
        backend_initialized_ = false;
    }
#endif
}

bool LlamaRuntime::has_gpu_backend() const noexcept {
#if defined(FORGE_HAS_LLAMA)
    return detect_gpu_backend();
#else
    return false;
#endif
}

int LlamaRuntime::load_model(const char* model_path,
                             int n_ctx,
                             int n_threads,
                             int n_gpu_layers) noexcept {
    if (model_path == nullptr || model_path[0] == '\0') {
        std::snprintf(status_, sizeof(status_), "Invalid GGUF model path");
        return -1;
    }

    unload_model();
    n_ctx_ = (n_ctx >= 256) ? n_ctx : 2048;
    n_threads_ = (n_threads >= 1) ? n_threads : 4;

#if defined(FORGE_HAS_LLAMA)
    llama_log_set(forge_llama_log_callback, nullptr);
    clear_last_llama_error();

    if (!backend_initialized_) {
        ggml_backend_load_all();
        llama_backend_init();
        backend_initialized_ = true;
    }

    const bool gpu_available = detect_gpu_backend();
    const int effective_gpu_layers = (gpu_available && n_gpu_layers > 0) ? n_gpu_layers : 0;

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = effective_gpu_layers;

    llama_model* mdl = llama_model_load_from_file(model_path, mparams);
    bool used_no_mmap_fallback = false;
    if (mdl == nullptr) {
        char mmap_err[384] = {};
        copy_last_llama_error(mmap_err, sizeof(mmap_err));

        // Android FUSE / SAF proxy file descriptors may reject MAP_PRIVATE mmap() on multi-GB GGUFs.
        // Retry cleanly with standard buffered I/O (LLAMA_LOAD_MODE_NONE).
        clear_last_llama_error();
        llama_model_params fallback_params = llama_model_default_params();
        fallback_params.n_gpu_layers = effective_gpu_layers;
        fallback_params.load_mode = LLAMA_LOAD_MODE_NONE;
        mdl = llama_model_load_from_file(model_path, fallback_params);
        if (mdl != nullptr) {
            used_no_mmap_fallback = true;
        } else {
            char fallback_err[384] = {};
            copy_last_llama_error(fallback_err, sizeof(fallback_err));
            const char* detail = (fallback_err[0] != '\0')
                ? fallback_err
                : (mmap_err[0] != '\0' ? mmap_err : "unknown llama.cpp loader error");
            std::snprintf(status_, sizeof(status_), "GGUF load failed: %s", detail);
            return -2;
        }
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(n_ctx_);
    cparams.n_threads = n_threads_;
    cparams.n_threads_batch = n_threads_;

    llama_context* ctx = llama_init_from_model(mdl, cparams);
    if (ctx == nullptr) {
        char ctx_err[384] = {};
        copy_last_llama_error(ctx_err, sizeof(ctx_err));
        llama_model_free(mdl);
        if (ctx_err[0] != '\0') {
            std::snprintf(status_, sizeof(status_), "Failed to init llama_context: %s", ctx_err);
        } else {
            std::snprintf(status_, sizeof(status_), "Failed to initialize llama_context");
        }
        return -3;
    }

    model_ = mdl;
    ctx_ = ctx;
    std::snprintf(status_, sizeof(status_),
                  "Loaded GGUF (ctx=%d, threads=%d, gpu_layers=%d, mode=%s)",
                  n_ctx_, n_threads_, effective_gpu_layers,
                  used_no_mmap_fallback ? "read" : "mmap");
    return 0;
#else
    (void)n_gpu_layers;
    std::snprintf(status_, sizeof(status_), "llama.cpp not linked in this binary");
    return -10;
#endif
}

void LlamaRuntime::unload_model() noexcept {
#if defined(FORGE_HAS_LLAMA)
    if (ctx_ != nullptr) {
        llama_free(static_cast<llama_context*>(ctx_));
        ctx_ = nullptr;
    }
    if (model_ != nullptr) {
        llama_model_free(static_cast<llama_model*>(model_));
        model_ = nullptr;
    }
    std::snprintf(status_, sizeof(status_), "llama.cpp linked — model unloaded");
#else
    ctx_ = nullptr;
    model_ = nullptr;
#endif
}

bool LlamaRuntime::is_loaded() const noexcept {
    return model_ != nullptr && ctx_ != nullptr;
}

std::string_view LlamaRuntime::status_text() const noexcept {
    return std::string_view(status_);
}

int LlamaRuntime::generate(const char* prompt_utf8,
                           const char* grammar_gbnf,
                           int max_tokens,
                           char* out_buf,
                           size_t out_cap) noexcept {
    return generate_stream(prompt_utf8, grammar_gbnf, max_tokens, nullptr, nullptr, out_buf, out_cap);
}

int LlamaRuntime::generate_stream(const char* prompt_utf8,
                                  const char* grammar_gbnf,
                                  int max_tokens,
                                  TokenCallback token_cb,
                                  void* user_data,
                                  char* out_buf,
                                  size_t out_cap) noexcept {
    if (prompt_utf8 == nullptr || out_buf == nullptr || out_cap == 0u) {
        return -1;
    }
    out_buf[0] = '\0';

#if defined(FORGE_HAS_LLAMA)
    if (!is_loaded()) {
        std::snprintf(out_buf, out_cap, "No GGUF model loaded.");
        return -2;
    }

    clear_last_llama_error();
    auto* mdl = static_cast<llama_model*>(model_);
    auto* ctx = static_cast<llama_context*>(ctx_);
    const llama_vocab* vocab = llama_model_get_vocab(mdl);

    const int prompt_len = static_cast<int>(std::strlen(prompt_utf8));
    if (prompt_len <= 0) {
        return -1;
    }

    // Dynamic token buffer so long prompts + RAG context never fail with fixed 1024-token cap.
    int cap = prompt_len + 16;
    if (cap < 256) cap = 256;
    llama_token* tokens = new (std::nothrow) llama_token[static_cast<size_t>(cap)];
    if (tokens == nullptr) {
        std::snprintf(out_buf, out_cap, "Out of memory allocating prompt tokens.");
        return -3;
    }

    int n_tokens = llama_tokenize(vocab, prompt_utf8, prompt_len, tokens, cap, true, true);
    if (n_tokens < 0) {
        const int needed = -n_tokens;
        delete[] tokens;
        tokens = new (std::nothrow) llama_token[static_cast<size_t>(needed)];
        if (tokens == nullptr) {
            std::snprintf(out_buf, out_cap, "Out of memory resizing prompt tokens.");
            return -3;
        }
        n_tokens = llama_tokenize(vocab, prompt_utf8, prompt_len, tokens, needed, true, true);
    }
    if (n_tokens <= 0) {
        delete[] tokens;
        std::snprintf(out_buf, out_cap, "Failed to tokenize prompt.");
        return -3;
    }

    // Ensure enough context room for generation by keeping the most recent prompt tokens.
    const int reserve_gen = (max_tokens > 0 && max_tokens < n_ctx_ / 2) ? max_tokens : 256;
    const int max_prompt = n_ctx_ - reserve_gen;
    const int decode_offset = (n_tokens > max_prompt && max_prompt > 16) ? (n_tokens - max_prompt) : 0;
    llama_token* prompt_ptr = tokens + decode_offset;
    const int prompt_count = n_tokens - decode_offset;

    llama_memory_clear(llama_get_memory(ctx), true);

    llama_batch batch = llama_batch_get_one(prompt_ptr, prompt_count);
    const int decode_rc = llama_decode(ctx, batch);
    delete[] tokens;

    if (decode_rc != 0) {
        char dec_err[384] = {};
        copy_last_llama_error(dec_err, sizeof(dec_err));
        std::snprintf(out_buf, out_cap, "llama_decode failed (%d)%s%s",
                      decode_rc,
                      dec_err[0] != '\0' ? ": " : "",
                      dec_err);
        return -4;
    }

    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    const bool use_grammar = (grammar_gbnf != nullptr && grammar_gbnf[0] != '\0');
    if (use_grammar) {
        llama_sampler* gram = llama_sampler_init_grammar(vocab, grammar_gbnf, "root");
        if (gram != nullptr) {
            llama_sampler_chain_add(sampler, gram);
        }
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(use_grammar ? 0.2f : 0.65f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(42u));

    auto complete_utf8_len = [](const unsigned char* data, size_t len) -> size_t {
        size_t i = 0u;
        while (i < len) {
            const unsigned char c = data[i];
            size_t seq = 1u;
            if ((c & 0x80u) == 0u) seq = 1u;
            else if ((c & 0xE0u) == 0xC0u) seq = 2u;
            else if ((c & 0xF0u) == 0xE0u) seq = 3u;
            else if ((c & 0xF8u) == 0xF0u) seq = 4u;
            else {
                // Invalid lead byte; advance safely
                ++i;
                continue;
            }
            if (i + seq > len) {
                break;
            }
            i += seq;
        }
        return i;
    };

    const auto gen_start = std::chrono::steady_clock::now();
    int generated_tokens = 0;
    size_t written = 0u;
    unsigned char utf8_pending[256];
    size_t pending_len = 0u;
    const int limit = (max_tokens > 0 && max_tokens <= 1024) ? max_tokens : 384;

    for (int i = 0; i < limit; ++i) {
        llama_token tok = llama_sampler_sample(sampler, ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) {
            break;
        }
        ++generated_tokens;

        char piece[128];
        int plen = llama_token_to_piece(vocab, tok, piece, sizeof(piece), 0, true);
        if (plen > 0) {
            size_t copy_len = static_cast<size_t>(plen);
            if (written + copy_len >= out_cap - 1u) {
                copy_len = (out_cap - 1u) - written;
            }
            if (copy_len > 0u) {
                std::memcpy(out_buf + written, piece, copy_len);
                written += copy_len;
                out_buf[written] = '\0';

                if (token_cb != nullptr) {
                    const size_t room = sizeof(utf8_pending) - 1u - pending_len;
                    const size_t pcopy = (copy_len < room) ? copy_len : room;
                    if (pcopy > 0u) {
                        std::memcpy(utf8_pending + pending_len, piece, pcopy);
                        pending_len += pcopy;
                    }
                    const size_t ready = complete_utf8_len(utf8_pending, pending_len);
                    if (ready > 0u) {
                        char emit_buf[256];
                        std::memcpy(emit_buf, utf8_pending, ready);
                        for (size_t k = 0u; k < ready; ++k) {
                            if (emit_buf[k] == '\0') emit_buf[k] = ' ';
                        }
                        emit_buf[ready] = '\0';
                        const size_t rem = pending_len - ready;
                        if (rem > 0u) {
                            std::memmove(utf8_pending, utf8_pending + ready, rem);
                        }
                        pending_len = rem;

                        const auto now = std::chrono::steady_clock::now();
                        const double elapsed_s = std::chrono::duration<double>(now - gen_start).count();
                        const float tps = (elapsed_s > 0.001)
                            ? static_cast<float>(generated_tokens / elapsed_s)
                            : 0.0f;
                        token_cb(emit_buf, tps, user_data);
                    }
                }
            }
            if (written >= out_cap - 1u) {
                break;
            }
        }
        llama_batch next = llama_batch_get_one(&tok, 1);
        if (llama_decode(ctx, next) != 0) {
            break;
        }
    }

    const auto gen_end = std::chrono::steady_clock::now();
    const double total_s = std::chrono::duration<double>(gen_end - gen_start).count();
    if (generated_tokens > 0 && total_s > 0.001) {
        const float final_tps = static_cast<float>(generated_tokens / total_s);
        std::snprintf(status_, sizeof(status_),
                      "Ready (%d tok @ %.1f tok/s, ctx=%d, threads=%d)",
                      generated_tokens, final_tps, n_ctx_, n_threads_);
    }

    llama_sampler_free(sampler);
    return static_cast<int>(written);
#else
    (void)grammar_gbnf;
    (void)max_tokens;
    (void)token_cb;
    (void)user_data;
    std::snprintf(out_buf, out_cap, "llama.cpp not linked in this binary.");
    return -10;
#endif
}

} // namespace forge
