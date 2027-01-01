#ifndef IRIDIUM_FORGE_LLAMA_RUNTIME_HPP
#define IRIDIUM_FORGE_LLAMA_RUNTIME_HPP

#include <stddef.h>
#include <stdint.h>
#include <string_view>

namespace forge {

class LlamaRuntime final {
public:
    LlamaRuntime() noexcept;
    ~LlamaRuntime() noexcept;

    LlamaRuntime(const LlamaRuntime&) = delete;
    LlamaRuntime& operator=(const LlamaRuntime&) = delete;

    void set_cache_dir(const char* cache_dir) noexcept;
    void set_kernel_prompt(const char* kernel_prompt_utf8) noexcept;
    int load_model(const char* model_path, int n_ctx, int n_threads, int n_gpu_layers) noexcept;
    int load_draft_model(const char* draft_path) noexcept;
    void unload_draft_model() noexcept;
    void unload_model() noexcept;
    bool is_loaded() const noexcept;
    bool is_draft_loaded() const noexcept;
    bool has_gpu_backend() const noexcept;
    std::string_view status_text() const noexcept;

    using TokenCallback = void (*)(const char* piece_utf8, float tokens_per_sec, void* user_data);

    int generate(const char* prompt_utf8,
                 const char* grammar_gbnf,
                 int max_tokens,
                 char* out_buf,
                 size_t out_cap) noexcept;

    int generate_stream(const char* prompt_utf8,
                        const char* grammar_gbnf,
                        int max_tokens,
                        bool use_speculation,
                        TokenCallback token_cb,
                        void* user_data,
                        char* out_buf,
                        size_t out_cap) noexcept;

private:
    int prewarm_kernel_prefix() noexcept;

    void* model_;
    void* ctx_;
    void* draft_model_;
    void* draft_ctx_;
    int n_threads_;
    int n_ctx_;
    bool backend_initialized_;
    bool kv_rm_supported_;
    bool draft_kv_rm_supported_;
    uint64_t model_path_hash_;
    uint64_t draft_path_hash_;
    uint64_t pinned_kernel_hash_;
    int kernel_token_count_;
    char kernel_prompt_[1024];
    char cache_dir_[256];
    char status_[512];
};

} // namespace forge

#endif
