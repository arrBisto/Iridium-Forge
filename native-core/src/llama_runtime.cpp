#include "forge/llama_runtime.hpp"

#include <chrono>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <new>

#if defined(__ANDROID__) || defined(__linux__)
#include <fcntl.h>
#include <sched.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#endif

#if defined(__ANDROID__)
#include <android/log.h>
#define FORGE_LOG_TAG "IridiumLlama"
#endif

#if defined(FORGE_HAS_LLAMA)
#include "llama.h"
#include "ggml-backend.h"
#endif

namespace forge {

namespace {

constexpr const char kDefaultSlot1Kernel[] =
    "<|im_start|>system\n"
    "You are the Iridium Forge Co-Pilot specializing in direct-to-silicon ARM64 NEON IRIDIUM (.ir -> 16B .irx -> .irb).\n"
    "Sigils: % scalar (f/d/i/u/b), # 128-bit NEON (f/d/i/h/b), @ :noalias pointer.\n"
    "Keep explanations concise, include fenced ```ir code blocks when writing kernels, and never emit raw secrets."
    "<|im_end|>\n";

uint64_t fnv1a_64(const char* data, size_t len) noexcept {
    uint64_t h = 14695981039346656037ULL;
    if (data == nullptr) return h;
    for (size_t i = 0u; i < len; ++i) {
        h ^= static_cast<unsigned char>(data[i]);
        h *= 1099511628211ULL;
    }
    return h;
}

void ensure_dir_exists(const char* path) noexcept {
#if defined(__ANDROID__) || defined(__linux__)
    if (path == nullptr || path[0] == '\0') return;
    mkdir(path, 0755);
#else
    (void)path;
#endif
}

void pin_big_little_perf_cores() noexcept {
#if defined(__ANDROID__) || defined(__linux__)
    const long cpus = sysconf(_SC_NPROCESSORS_ONLN);
    if (cpus >= 8L) {
        cpu_set_t mask;
        CPU_ZERO(&mask);
        // Snapdragon 888+ / standard big.LITTLE layout: CPUs 4,5,6 (Cortex-A78) + CPU 7 (Cortex-X1)
        CPU_SET(4, &mask);
        CPU_SET(5, &mask);
        CPU_SET(6, &mask);
        CPU_SET(7, &mask);
#if defined(__ANDROID__)
        sched_setaffinity(gettid(), sizeof(cpu_set_t), &mask);
#else
        sched_setaffinity(0, sizeof(cpu_set_t), &mask);
#endif
    }
#endif
}

void prefault_model_pages(const char* model_path) noexcept {
#if defined(__ANDROID__) || defined(__linux__)
    if (model_path == nullptr || std::strncmp(model_path, "/proc/", 6) == 0) {
        return;
    }
    int fd = open(model_path, O_RDONLY);
    if (fd < 0) return;
    struct stat st{};
    if (fstat(fd, &st) == 0 && st.st_size > 0) {
        const size_t file_len = static_cast<size_t>(st.st_size);
        posix_fadvise(fd, 0, st.st_size, POSIX_FADV_WILLNEED);
        // Pre-fault up to 512 MiB of model pages via MADV_WILLNEED so token 1 avoids major page faults
        // without risking LMK pressure on 8-12 GB handhelds.
        const size_t max_map = 512u * 1024u * 1024u;
        const size_t map_len = (file_len < max_map) ? file_len : max_map;
        void* addr = mmap(nullptr, map_len, PROT_READ, MAP_PRIVATE, fd, 0);
        if (addr != MAP_FAILED) {
            madvise(addr, map_len, MADV_WILLNEED);
            munmap(addr, map_len);
        }
    }
    close(fd);
#else
    (void)model_path;
#endif
}

size_t find_pinned_kernel_prefix_end(const char* prompt_utf8, size_t prompt_len) noexcept {
    if (prompt_utf8 == nullptr || prompt_len == 0u) return 0u;
    static constexpr const char kImStartSys[] = "<|im_start|>system\n";
    static constexpr const char kImEnd[] = "<|im_end|>\n";
    if (prompt_len > sizeof(kImStartSys) - 1u &&
        std::strncmp(prompt_utf8, kImStartSys, sizeof(kImStartSys) - 1u) == 0) {
        const char* end = std::strstr(prompt_utf8 + (sizeof(kImStartSys) - 1u), kImEnd);
        if (end != nullptr) {
            return static_cast<size_t>((end - prompt_utf8) + (sizeof(kImEnd) - 1u));
        }
    }
    return 0u;
}

} // namespace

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

int tokenize_dynamic(const llama_vocab* vocab,
                     const char* text,
                     int text_len,
                     bool add_special,
                     llama_token** out_tokens) noexcept {
    if (vocab == nullptr || text == nullptr || text_len <= 0 || out_tokens == nullptr) {
        return -1;
    }
    int cap = text_len + 16;
    if (cap < 256) cap = 256;
    auto* tokens = new (std::nothrow) llama_token[static_cast<size_t>(cap)];
    if (tokens == nullptr) return -2;

    int n = llama_tokenize(vocab, text, text_len, tokens, cap, add_special, true);
    if (n < 0) {
        const int needed = -n;
        delete[] tokens;
        tokens = new (std::nothrow) llama_token[static_cast<size_t>(needed)];
        if (tokens == nullptr) return -2;
        n = llama_tokenize(vocab, text, text_len, tokens, needed, add_special, true);
    }
    if (n <= 0) {
        delete[] tokens;
        return -3;
    }
    *out_tokens = tokens;
    return n;
}

// Lightweight n-gram prompt lookup speculation used as fallback in Forge code mode
// when no matching 0.5B draft model is loaded.
int ngram_prompt_lookup(const llama_token* history,
                        int hist_len,
                        llama_token* out_draft,
                        int max_draft) noexcept {
    if (history == nullptr || out_draft == nullptr || max_draft <= 0 || hist_len < 8) {
        return 0;
    }
    constexpr int kN = 3;
    const llama_token t0 = history[hist_len - 3];
    const llama_token t1 = history[hist_len - 2];
    const llama_token t2 = history[hist_len - 1];
    const int search_start = (hist_len > 512) ? (hist_len - 512) : 0;
    const int search_end = hist_len - kN - 1;
    for (int i = search_end; i >= search_start; --i) {
        if (history[i] == t0 && history[i + 1] == t1 && history[i + 2] == t2) {
            int count = 0;
            for (int k = 0; k < max_draft && (i + kN + k) < hist_len - 1; ++k) {
                out_draft[count++] = history[i + kN + k];
            }
            return count;
        }
    }
    return 0;
}

} // namespace
#endif

LlamaRuntime::LlamaRuntime() noexcept
    : model_(nullptr),
      ctx_(nullptr),
      draft_model_(nullptr),
      draft_ctx_(nullptr),
      n_threads_(4),
      n_ctx_(2048),
      backend_initialized_(false),
      kv_rm_supported_(true),
      draft_kv_rm_supported_(true),
      model_path_hash_(0u),
      draft_path_hash_(0u),
      pinned_kernel_hash_(0u),
      kernel_token_count_(0),
      kernel_prompt_{},
      cache_dir_{},
      status_{} {
    std::snprintf(kernel_prompt_, sizeof(kernel_prompt_), "%s", kDefaultSlot1Kernel);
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

void LlamaRuntime::set_cache_dir(const char* cache_dir) noexcept {
    if (cache_dir != nullptr && cache_dir[0] != '\0') {
        std::snprintf(cache_dir_, sizeof(cache_dir_), "%s", cache_dir);
        ensure_dir_exists(cache_dir_);
    }
}

void LlamaRuntime::set_kernel_prompt(const char* kernel_prompt_utf8) noexcept {
    if (kernel_prompt_utf8 != nullptr && kernel_prompt_utf8[0] != '\0') {
        std::snprintf(kernel_prompt_, sizeof(kernel_prompt_), "%s", kernel_prompt_utf8);
        pinned_kernel_hash_ = 0u;
        kernel_token_count_ = 0;
        if (is_loaded()) {
            prewarm_kernel_prefix();
        }
    }
}

bool LlamaRuntime::has_gpu_backend() const noexcept {
#if defined(FORGE_HAS_LLAMA)
    return detect_gpu_backend();
#else
    return false;
#endif
}

int LlamaRuntime::prewarm_kernel_prefix() noexcept {
#if defined(FORGE_HAS_LLAMA)
    if (!is_loaded()) return -1;
    const size_t kernel_len = std::strlen(kernel_prompt_);
    if (kernel_len == 0u) return 0;

    auto* mdl = static_cast<llama_model*>(model_);
    auto* ctx = static_cast<llama_context*>(ctx_);
    const llama_vocab* vocab = llama_model_get_vocab(mdl);
    llama_memory_t mem = llama_get_memory(ctx);

    llama_token* prefix_tokens = nullptr;
    const int n_prefix = tokenize_dynamic(
        vocab, kernel_prompt_, static_cast<int>(kernel_len), true, &prefix_tokens);
    if (n_prefix <= 0 || n_prefix >= n_ctx_ / 2) {
        delete[] prefix_tokens;
        pinned_kernel_hash_ = 0u;
        kernel_token_count_ = 0;
        return -2;
    }

    const uint64_t prefix_hash =
        fnv1a_64(kernel_prompt_, kernel_len) ^ (model_path_hash_ * 0x9E3779B97F4A7C15ULL);

    char kv_path[384] = {};
    const bool have_cache_file = (cache_dir_[0] != '\0');
    if (have_cache_file) {
        ensure_dir_exists(cache_dir_);
        std::snprintf(kv_path, sizeof(kv_path), "%s/kv_kernel_%016llx.bin",
                      cache_dir_, static_cast<unsigned long long>(prefix_hash));
    }

    llama_memory_clear(mem, true);
    bool pinned_ok = false;

    if (have_cache_file) {
        size_t loaded_count = 0u;
        llama_token* loaded_buf = new (std::nothrow) llama_token[static_cast<size_t>(n_prefix + 8)];
        if (loaded_buf != nullptr) {
            const size_t n_read = llama_state_seq_load_file(
                ctx, kv_path, 0, loaded_buf, static_cast<size_t>(n_prefix + 8), &loaded_count);
            if (n_read > 0u && loaded_count == static_cast<size_t>(n_prefix) &&
                std::memcmp(loaded_buf, prefix_tokens, static_cast<size_t>(n_prefix) * sizeof(llama_token)) == 0) {
                pinned_ok = true;
            }
            delete[] loaded_buf;
        }
    }

    if (!pinned_ok) {
        llama_memory_clear(mem, true);
        llama_batch pbatch = llama_batch_get_one(prefix_tokens, n_prefix);
        if (llama_decode(ctx, pbatch) == 0) {
            if (have_cache_file) {
                llama_state_seq_save_file(ctx, kv_path, 0, prefix_tokens, static_cast<size_t>(n_prefix));
            }
            pinned_ok = true;
        }
    }

    delete[] prefix_tokens;

    if (pinned_ok) {
        pinned_kernel_hash_ = prefix_hash;
        kernel_token_count_ = n_prefix;
        return n_prefix;
    }
    pinned_kernel_hash_ = 0u;
    kernel_token_count_ = 0;
    return -3;
#else
    return -10;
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
    // Pin strictly to 4 Snapdragon big.LITTLE performance cores (3x A78 + 1x X1)
    n_threads_ = (n_threads >= 1 && n_threads <= 4) ? n_threads : 4;
    model_path_hash_ = fnv1a_64(model_path, std::strlen(model_path));

#if defined(FORGE_HAS_LLAMA)
    pin_big_little_perf_cores();
    llama_log_set(forge_llama_log_callback, nullptr);
    clear_last_llama_error();

    if (!backend_initialized_) {
        ggml_backend_load_all();
        llama_backend_init();
        backend_initialized_ = true;
    }

    prefault_model_pages(model_path);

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
    cparams.n_batch = 512u;
    cparams.n_ubatch = 512u;
    cparams.n_threads = n_threads_;
    cparams.n_threads_batch = n_threads_;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    cparams.type_k = GGML_TYPE_Q8_0;
    cparams.type_v = GGML_TYPE_Q8_0;

    bool using_q8_kv = true;
    llama_context* ctx = llama_init_from_model(mdl, cparams);
    if (ctx == nullptr) {
        // Fallback if a specific architecture refuses Q8_0 KV or forced Flash Attention
        clear_last_llama_error();
        llama_context_params safe_params = llama_context_default_params();
        safe_params.n_ctx = static_cast<uint32_t>(n_ctx_);
        safe_params.n_batch = 512u;
        safe_params.n_ubatch = 512u;
        safe_params.n_threads = n_threads_;
        safe_params.n_threads_batch = n_threads_;
        safe_params.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
        ctx = llama_init_from_model(mdl, safe_params);
        using_q8_kv = false;
    }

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

    llama_set_n_threads(ctx, n_threads_, n_threads_);
    model_ = mdl;
    ctx_ = ctx;
    kv_rm_supported_ = true;
    pinned_kernel_hash_ = 0u;
    kernel_token_count_ = 0;

    // Evaluate and pin SLOT_1_KERNEL once at model load time (and cache to filesDir/cache/kv_kernel_<hash>.bin)
    const int pinned_n = prewarm_kernel_prefix();

    std::snprintf(status_, sizeof(status_),
                  "Loaded GGUF (ctx=%d, thr=%d, kv=%s, fa=%s, pin=%d, %s)",
                  n_ctx_,
                  n_threads_,
                  using_q8_kv ? "Q8_0" : "F16",
                  using_q8_kv ? "on" : "auto",
                  pinned_n > 0 ? pinned_n : 0,
                  used_no_mmap_fallback ? "read" : "mmap");
    return 0;
#else
    (void)n_gpu_layers;
    std::snprintf(status_, sizeof(status_), "llama.cpp not linked in this binary");
    return -10;
#endif
}

int LlamaRuntime::load_draft_model(const char* draft_path) noexcept {
    unload_draft_model();
    if (draft_path == nullptr || draft_path[0] == '\0') {
        return 0;
    }
#if defined(FORGE_HAS_LLAMA)
    if (!is_loaded()) return -1;
    pin_big_little_perf_cores();
    prefault_model_pages(draft_path);

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    llama_model* dmdl = llama_model_load_from_file(draft_path, mparams);
    if (dmdl == nullptr) {
        llama_model_params fb = llama_model_default_params();
        fb.n_gpu_layers = 0;
        fb.load_mode = LLAMA_LOAD_MODE_NONE;
        dmdl = llama_model_load_from_file(draft_path, fb);
    }
    if (dmdl == nullptr) {
        return -2;
    }

    auto* target_mdl = static_cast<llama_model*>(model_);
    const llama_vocab* target_vocab = llama_model_get_vocab(target_mdl);
    const llama_vocab* draft_vocab = llama_model_get_vocab(dmdl);
    if (llama_vocab_n_tokens(target_vocab) != llama_vocab_n_tokens(draft_vocab)) {
        llama_model_free(dmdl);
        return -3;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(n_ctx_);
    cparams.n_batch = 512u;
    cparams.n_ubatch = 512u;
    cparams.n_threads = n_threads_;
    cparams.n_threads_batch = n_threads_;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    cparams.type_k = GGML_TYPE_Q8_0;
    cparams.type_v = GGML_TYPE_Q8_0;

    llama_context* dctx = llama_init_from_model(dmdl, cparams);
    if (dctx == nullptr) {
        llama_context_params safe = llama_context_default_params();
        safe.n_ctx = static_cast<uint32_t>(n_ctx_);
        safe.n_batch = 512u;
        safe.n_ubatch = 512u;
        safe.n_threads = n_threads_;
        safe.n_threads_batch = n_threads_;
        safe.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
        dctx = llama_init_from_model(dmdl, safe);
    }
    if (dctx == nullptr) {
        llama_model_free(dmdl);
        return -4;
    }

    llama_set_n_threads(dctx, n_threads_, n_threads_);
    draft_model_ = dmdl;
    draft_ctx_ = dctx;
    draft_kv_rm_supported_ = true;
    draft_path_hash_ = fnv1a_64(draft_path, std::strlen(draft_path));
    return 0;
#else
    return -10;
#endif
}

void LlamaRuntime::unload_draft_model() noexcept {
#if defined(FORGE_HAS_LLAMA)
    if (draft_ctx_ != nullptr) {
        llama_free(static_cast<llama_context*>(draft_ctx_));
        draft_ctx_ = nullptr;
    }
    if (draft_model_ != nullptr) {
        llama_model_free(static_cast<llama_model*>(draft_model_));
        draft_model_ = nullptr;
    }
    draft_kv_rm_supported_ = true;
    draft_path_hash_ = 0u;
#else
    draft_ctx_ = nullptr;
    draft_model_ = nullptr;
#endif
}

void LlamaRuntime::unload_model() noexcept {
    unload_draft_model();
#if defined(FORGE_HAS_LLAMA)
    if (ctx_ != nullptr) {
        llama_free(static_cast<llama_context*>(ctx_));
        ctx_ = nullptr;
    }
    if (model_ != nullptr) {
        llama_model_free(static_cast<llama_model*>(model_));
        model_ = nullptr;
    }
    pinned_kernel_hash_ = 0u;
    kernel_token_count_ = 0;
    kv_rm_supported_ = true;
    std::snprintf(status_, sizeof(status_), "llama.cpp linked — model unloaded");
#else
    ctx_ = nullptr;
    model_ = nullptr;
#endif
}

bool LlamaRuntime::is_loaded() const noexcept {
    return model_ != nullptr && ctx_ != nullptr;
}

bool LlamaRuntime::is_draft_loaded() const noexcept {
    return draft_model_ != nullptr && draft_ctx_ != nullptr;
}

std::string_view LlamaRuntime::status_text() const noexcept {
    return std::string_view(status_);
}

int LlamaRuntime::generate(const char* prompt_utf8,
                           const char* grammar_gbnf,
                           int max_tokens,
                           char* out_buf,
                           size_t out_cap) noexcept {
    const bool use_spec = (grammar_gbnf != nullptr && grammar_gbnf[0] != '\0');
    return generate_stream(prompt_utf8, grammar_gbnf, max_tokens, use_spec, nullptr, nullptr, out_buf, out_cap);
}

int LlamaRuntime::generate_stream(const char* prompt_utf8,
                                  const char* grammar_gbnf,
                                  int max_tokens,
                                  bool use_speculation,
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

    pin_big_little_perf_cores();
    clear_last_llama_error();
    auto* mdl = static_cast<llama_model*>(model_);
    auto* ctx = static_cast<llama_context*>(ctx_);
    llama_set_n_threads(ctx, n_threads_, n_threads_);
    const llama_vocab* vocab = llama_model_get_vocab(mdl);
    llama_memory_t mem = llama_get_memory(ctx);

    const size_t prompt_len = std::strlen(prompt_utf8);
    if (prompt_len == 0u) {
        return -1;
    }

    const int reserve_gen = (max_tokens > 0 && max_tokens < n_ctx_ / 2) ? max_tokens : 256;
    const int max_prompt = n_ctx_ - reserve_gen;

    // Detect pinned SLOT_1_KERNEL system block prefix and NEVER clear positions 0..kernel_token_count_-1
    const size_t prefix_len = find_pinned_kernel_prefix_end(prompt_utf8, prompt_len);
    const bool has_prefix = (prefix_len > 0u && prefix_len < prompt_len && kv_rm_supported_);
    const uint64_t prefix_hash = has_prefix
        ? (fnv1a_64(prompt_utf8, prefix_len) ^ (model_path_hash_ * 0x9E3779B97F4A7C15ULL))
        : 0u;

    bool reused_pinned_kv = false;
    llama_token* decode_tokens = nullptr;
    int decode_count = 0;

    if (has_prefix && pinned_kernel_hash_ == prefix_hash && kernel_token_count_ > 0) {
        if (llama_memory_seq_rm(mem, 0, kernel_token_count_, -1)) {
            const char* tail = prompt_utf8 + prefix_len;
            const int tail_len = static_cast<int>(prompt_len - prefix_len);
            decode_count = tokenize_dynamic(vocab, tail, tail_len, false, &decode_tokens);
            if (decode_count > 0 && (kernel_token_count_ + decode_count) < max_prompt) {
                reused_pinned_kv = true;
            } else {
                delete[] decode_tokens;
                decode_tokens = nullptr;
                decode_count = 0;
            }
        } else {
            kv_rm_supported_ = false;
        }
    }

    if (!reused_pinned_kv && has_prefix) {
        // Re-pin this exact system block once so future turns reuse 0..kernel_token_count_-1
        std::snprintf(kernel_prompt_, sizeof(kernel_prompt_), "%.*s",
                      static_cast<int>(prefix_len < sizeof(kernel_prompt_) - 1u ? prefix_len : sizeof(kernel_prompt_) - 1u),
                      prompt_utf8);
        if (prewarm_kernel_prefix() > 0 && pinned_kernel_hash_ == prefix_hash && kernel_token_count_ > 0) {
            const char* tail = prompt_utf8 + prefix_len;
            const int tail_len = static_cast<int>(prompt_len - prefix_len);
            decode_count = tokenize_dynamic(vocab, tail, tail_len, false, &decode_tokens);
            if (decode_count > 0 && (kernel_token_count_ + decode_count) < max_prompt) {
                reused_pinned_kv = true;
            } else {
                delete[] decode_tokens;
                decode_tokens = nullptr;
                decode_count = 0;
            }
        }
    }

    if (!reused_pinned_kv) {
        llama_memory_clear(mem, true);
        pinned_kernel_hash_ = 0u;
        kernel_token_count_ = 0;
        decode_count = tokenize_dynamic(vocab, prompt_utf8, static_cast<int>(prompt_len), true, &decode_tokens);
        if (decode_count <= 0) {
            std::snprintf(out_buf, out_cap, "Failed to tokenize prompt.");
            return -3;
        }
    }

    // Clamp overly long conversation tails while preserving pinned kernel prefix
    const int avail_prompt = reused_pinned_kv ? (max_prompt - kernel_token_count_) : max_prompt;
    const int decode_offset = (decode_count > avail_prompt && avail_prompt > 16)
        ? (decode_count - avail_prompt)
        : 0;
    llama_token* prompt_ptr = decode_tokens + decode_offset;
    const int prompt_count = decode_count - decode_offset;

    const bool use_grammar = (grammar_gbnf != nullptr && grammar_gbnf[0] != '\0');
    const bool enable_draft_model = use_speculation && is_draft_loaded() && draft_kv_rm_supported_ && kv_rm_supported_;
    const bool enable_ngram_fallback = use_speculation && !enable_draft_model && kv_rm_supported_;

    const int max_hist = 1024;
    llama_token* history = enable_ngram_fallback
        ? new (std::nothrow) llama_token[static_cast<size_t>(max_hist)]
        : nullptr;
    int hist_len = 0;
    if (history != nullptr && prompt_count > 0) {
        const int copy_n = (prompt_count < max_hist) ? prompt_count : max_hist;
        std::memcpy(history, prompt_ptr + (prompt_count - copy_n),
                    static_cast<size_t>(copy_n) * sizeof(llama_token));
        hist_len = copy_n;
    }

    // Optional Forge-mode 0.5B draft model prefill (skipped completely on casual Chat turns)
    llama_context* dctx = enable_draft_model ? static_cast<llama_context*>(draft_ctx_) : nullptr;
    llama_memory_t dmem = (dctx != nullptr) ? llama_get_memory(dctx) : nullptr;
    llama_sampler* draft_sampler = nullptr;
    int draft_pos = 0;
    bool draft_ready = false;
    if (enable_draft_model && dctx != nullptr && dmem != nullptr) {
        llama_token* full_toks = nullptr;
        const int n_full = tokenize_dynamic(vocab, prompt_utf8, static_cast<int>(prompt_len), true, &full_toks);
        if (n_full > 0 && n_full < max_prompt) {
            llama_memory_clear(dmem, true);
            llama_batch dbatch = llama_batch_get_one(full_toks, n_full);
            if (llama_decode(dctx, dbatch) == 0) {
                draft_pos = n_full;
                draft_sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
                llama_sampler_chain_add(draft_sampler, llama_sampler_init_greedy());
                draft_ready = true;
            }
        }
        delete[] full_toks;
    }

    llama_batch batch = llama_batch_get_one(prompt_ptr, prompt_count);
    const int decode_rc = llama_decode(ctx, batch);
    delete[] decode_tokens;

    if (decode_rc != 0) {
        delete[] history;
        if (draft_sampler != nullptr) llama_sampler_free(draft_sampler);
        char dec_err[384] = {};
        copy_last_llama_error(dec_err, sizeof(dec_err));
        std::snprintf(out_buf, out_cap, "llama_decode failed (%d)%s%s",
                      decode_rc,
                      dec_err[0] != '\0' ? ": " : "",
                      dec_err);
        return -4;
    }

    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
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

    int pending_tokens_since_flush = 0;

    auto flush_token_cb = [&](int generated_tokens,
                              unsigned char* utf8_pending,
                              size_t& pending_len,
                              const std::chrono::steady_clock::time_point& gen_start,
                              bool force_flush) {
        if (token_cb == nullptr || pending_len == 0u) return;
        const size_t ready = complete_utf8_len(utf8_pending, pending_len);
        if (ready == 0u) return;
        bool has_newline = false;
        for (size_t k = 0u; k < ready; ++k) {
            if (utf8_pending[k] == '\n') {
                has_newline = true;
                break;
            }
        }
        // Stream progressively every 2 tokens (or immediately on newline / buffer pressure / final flush)
        if (!force_flush && !has_newline && pending_tokens_since_flush < 2 && pending_len < 192u) {
            return;
        }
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
        pending_tokens_since_flush = 0;

        const auto now = std::chrono::steady_clock::now();
        const double elapsed_s = std::chrono::duration<double>(now - gen_start).count();
        const float tps = (elapsed_s > 0.001)
            ? static_cast<float>(generated_tokens / elapsed_s)
            : 0.0f;
        token_cb(emit_buf, tps, user_data);
    };

    auto emit_token = [&](llama_token tok,
                          int generated_tokens,
                          size_t& written,
                          unsigned char* utf8_pending,
                          size_t& pending_len,
                          const std::chrono::steady_clock::time_point& gen_start) -> bool {
        char piece[128];
        int plen = llama_token_to_piece(vocab, tok, piece, sizeof(piece), 0, true);
        if (plen <= 0) return true;
        size_t copy_len = static_cast<size_t>(plen);
        if (written + copy_len >= out_cap - 1u) {
            copy_len = (out_cap - 1u) - written;
        }
        if (copy_len > 0u) {
            std::memcpy(out_buf + written, piece, copy_len);
            written += copy_len;
            out_buf[written] = '\0';

            if (token_cb != nullptr) {
                const size_t room = 255u - pending_len;
                const size_t pcopy = (copy_len < room) ? copy_len : room;
                if (pcopy > 0u) {
                    std::memcpy(utf8_pending + pending_len, piece, pcopy);
                    pending_len += pcopy;
                    ++pending_tokens_since_flush;
                }
                flush_token_cb(generated_tokens, utf8_pending, pending_len, gen_start, false);
            }
        }
        return written < out_cap - 1u;
    };

    const auto gen_start = std::chrono::steady_clock::now();
    int generated_tokens = 0;
    size_t written = 0u;
    unsigned char utf8_pending[256];
    size_t pending_len = 0u;
    const int limit = (max_tokens > 0 && max_tokens <= 1024) ? max_tokens : 384;
    int cur_pos = (reused_pinned_kv ? kernel_token_count_ : 0) + prompt_count;
    int accepted_spec = 0;

    llama_token pending_tok = llama_sampler_sample(sampler, ctx, -1);

    while (generated_tokens < limit) {
        if (llama_vocab_is_eog(vocab, pending_tok)) {
            break;
        }
        ++generated_tokens;
        if (history != nullptr && hist_len < max_hist) {
            history[hist_len++] = pending_tok;
        }
        if (!emit_token(pending_tok, generated_tokens, written, utf8_pending, pending_len, gen_start)) {
            break;
        }
        if (generated_tokens >= limit) {
            break;
        }

        // Speculative decoding runs ONLY when explicitly requested (Forge code + iridium.gbnf).
        // Casual Chat turns skip drafting completely so 100% of LPDDR5 bandwidth serves the primary model.
        llama_token draft[3];
        int n_draft = 0;
        const int draft_base_pos = draft_pos;

        if (draft_ready && kv_rm_supported_ && draft_kv_rm_supported_ && (cur_pos + 4 < n_ctx_) && (draft_pos + 4 < n_ctx_)) {
            llama_token d_cur = pending_tok;
            for (int d = 0; d < 3; ++d) {
                llama_batch db = llama_batch_get_one(&d_cur, 1);
                if (llama_decode(dctx, db) != 0) {
                    draft_ready = false;
                    break;
                }
                ++draft_pos;
                d_cur = llama_sampler_sample(draft_sampler, dctx, -1);
                if (llama_vocab_is_eog(vocab, d_cur)) {
                    break;
                }
                draft[n_draft++] = d_cur;
            }
        } else if (enable_ngram_fallback && kv_rm_supported_ && history != nullptr && (cur_pos + 4 < n_ctx_)) {
            n_draft = ngram_prompt_lookup(history, hist_len, draft, 3);
        }

        if (n_draft > 0) {
            llama_batch spec_batch = llama_batch_init(1 + n_draft, 0, 1);
            spec_batch.token[0] = pending_tok;
            spec_batch.pos[0] = cur_pos;
            spec_batch.n_seq_id[0] = 1;
            spec_batch.seq_id[0][0] = 0;
            spec_batch.logits[0] = 1;
            for (int d = 0; d < n_draft; ++d) {
                spec_batch.token[1 + d] = draft[d];
                spec_batch.pos[1 + d] = cur_pos + 1 + d;
                spec_batch.n_seq_id[1 + d] = 1;
                spec_batch.seq_id[1 + d][0] = 0;
                spec_batch.logits[1 + d] = 1;
            }
            spec_batch.n_tokens = 1 + n_draft;

            if (llama_decode(ctx, spec_batch) != 0) {
                llama_batch_free(spec_batch);
                break;
            }
            llama_batch_free(spec_batch);

            int matched = 0;
            bool hit_eog = false;
            llama_token next_tok = llama_sampler_sample(sampler, ctx, 0);
            for (int d = 0; d < n_draft && generated_tokens < limit; ++d) {
                if (next_tok != draft[d]) {
                    break;
                }
                if (llama_vocab_is_eog(vocab, next_tok)) {
                    hit_eog = true;
                    break;
                }
                ++matched;
                ++accepted_spec;
                ++generated_tokens;
                if (history != nullptr && hist_len < max_hist) {
                    history[hist_len++] = next_tok;
                }
                if (!emit_token(next_tok, generated_tokens, written, utf8_pending, pending_len, gen_start)) {
                    hit_eog = true;
                    break;
                }
                next_tok = llama_sampler_sample(sampler, ctx, d + 1);
            }
            if (hit_eog) {
                break;
            }

            const int valid_end = cur_pos + 1 + matched;
            if (matched < n_draft) {
                if (!llama_memory_seq_rm(mem, 0, valid_end, -1)) {
                    kv_rm_supported_ = false;
                    break;
                }
            }
            if (draft_ready) {
                const int draft_valid_end = draft_base_pos + 1 + matched;
                if (draft_pos > draft_valid_end) {
                    if (!llama_memory_seq_rm(dmem, 0, draft_valid_end, -1)) {
                        draft_kv_rm_supported_ = false;
                        draft_ready = false;
                    } else {
                        draft_pos = draft_valid_end;
                    }
                }
            }
            cur_pos = valid_end;
            pending_tok = next_tok;
        } else {
            llama_batch next = llama_batch_get_one(&pending_tok, 1);
            if (llama_decode(ctx, next) != 0) {
                break;
            }
            ++cur_pos;
            pending_tok = llama_sampler_sample(sampler, ctx, -1);
        }
    }

    flush_token_cb(generated_tokens, utf8_pending, pending_len, gen_start, true);

    const auto gen_end = std::chrono::steady_clock::now();
    const double total_s = std::chrono::duration<double>(gen_end - gen_start).count();
    if (generated_tokens > 0 && total_s > 0.001) {
        const float final_tps = static_cast<float>(generated_tokens / total_s);
        std::snprintf(status_, sizeof(status_),
                      "Ready (%d tok @ %.1f tok/s, kv=%s, spec=%s:%d)",
                      generated_tokens,
                      final_tps,
                      reused_pinned_kv ? "pin-hit" : "miss",
                      use_speculation ? (is_draft_loaded() ? "draft" : "ngram") : "off",
                      accepted_spec);
    }

    delete[] history;
    if (draft_sampler != nullptr) llama_sampler_free(draft_sampler);
    llama_sampler_free(sampler);
    return static_cast<int>(written);
#else
    (void)grammar_gbnf;
    (void)max_tokens;
    (void)use_speculation;
    (void)token_cb;
    (void)user_data;
    std::snprintf(out_buf, out_cap, "llama.cpp not linked in this binary.");
    return -10;
#endif
}

} // namespace forge
