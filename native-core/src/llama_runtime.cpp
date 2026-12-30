#include "forge/llama_runtime.hpp"

#include <cstdio>
#include <cstring>

#if defined(FORGE_HAS_LLAMA)
#include "llama.h"
#endif

namespace forge {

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
    if (!backend_initialized_) {
        llama_backend_init();
        backend_initialized_ = true;
    }

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = (n_gpu_layers >= 0) ? n_gpu_layers : 0;

    llama_model* mdl = llama_model_load_from_file(model_path, mparams);
    if (mdl == nullptr) {
        std::snprintf(status_, sizeof(status_), "Failed to mmap GGUF model");
        return -2;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(n_ctx_);
    cparams.n_threads = n_threads_;
    cparams.n_threads_batch = n_threads_;

    llama_context* ctx = llama_init_from_model(mdl, cparams);
    if (ctx == nullptr) {
        llama_model_free(mdl);
        std::snprintf(status_, sizeof(status_), "Failed to initialize llama_context");
        return -3;
    }

    model_ = mdl;
    ctx_ = ctx;
    std::snprintf(status_, sizeof(status_), "Loaded GGUF (ctx=%d, threads=%d, gpu_layers=%d)",
                  n_ctx_, n_threads_, mparams.n_gpu_layers);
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
    if (prompt_utf8 == nullptr || out_buf == nullptr || out_cap == 0u) {
        return -1;
    }
    out_buf[0] = '\0';

#if defined(FORGE_HAS_LLAMA)
    if (!is_loaded()) {
        std::snprintf(out_buf, out_cap, "No GGUF model loaded.");
        return -2;
    }

    auto* mdl = static_cast<llama_model*>(model_);
    auto* ctx = static_cast<llama_context*>(ctx_);
    const llama_vocab* vocab = llama_model_get_vocab(mdl);

    const int prompt_len = static_cast<int>(std::strlen(prompt_utf8));
    llama_token tokens[1024];
    int n_tokens = llama_tokenize(vocab, prompt_utf8, prompt_len, tokens, 1024, true, true);
    if (n_tokens <= 0 || n_tokens > 1024 || n_tokens >= n_ctx_) {
        return -3;
    }

    llama_memory_clear(llama_get_memory(ctx), true);

    llama_batch batch = llama_batch_get_one(tokens, n_tokens);
    if (llama_decode(ctx, batch) != 0) {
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
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(use_grammar ? 0.2f : 0.6f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(42u));

    size_t written = 0u;
    const int limit = (max_tokens > 0 && max_tokens <= 1024) ? max_tokens : 256;
    for (int i = 0; i < limit; ++i) {
        llama_token tok = llama_sampler_sample(sampler, ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) {
            break;
        }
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
            }
        }
        llama_batch next = llama_batch_get_one(&tok, 1);
        if (llama_decode(ctx, next) != 0) {
            break;
        }
    }

    llama_sampler_free(sampler);
    return static_cast<int>(written);
#else
    (void)grammar_gbnf;
    (void)max_tokens;
    std::snprintf(out_buf, out_cap, "llama.cpp not linked in this build.");
    return -10;
#endif
}

} // namespace forge
