#include "forge/forge_c.h"
#include "forge/adblock_scraper.hpp"
#include "forge/hippocampus.hpp"
#include "forge/llama_runtime.hpp"
#include "forge/plugins.hpp"
#include "forge/voice_engine.hpp"

#include <cstdio>
#include <jni.h>
#include <new>
#include <sys/mman.h>
#include <unistd.h>

#if defined(FORGE_HAS_XXHASH)
#include <xxhash.h>
#endif

#if defined(FORGE_HAS_CRAFT_BRIDGE)
extern "C" {
struct CraftProbeResult {
    uint32_t format_code;
    uint32_t arch_code;
    uint32_t bit_width;
    uint32_t section_count;
    uint32_t has_symbols;
    uint32_t flags;
};
int craft_probe_buffer(const uint8_t* ptr, size_t len, CraftProbeResult* out_result);
}
#endif

namespace forge {

MmapHandle::~MmapHandle() noexcept {
    if (addr_ != nullptr && len_ > 0) {
        munmap(addr_, len_);
        addr_ = nullptr;
        len_ = 0;
    }
    if (fd_ >= 0) {
        close(fd_);
        fd_ = -1;
    }
}

CordisRuntime::CordisRuntime() noexcept : plugins_{}, count_(0) {}

CordisRuntime::~CordisRuntime() noexcept {
    stop_all_lifo();
}

int CordisRuntime::register_plugin(IFiberPlugin* plugin) noexcept {
    if (plugin == nullptr || count_ >= kMaxPlugins) {
        return -1;
    }
    plugins_[count_++] = plugin;
    return 0;
}

int CordisRuntime::start_all() noexcept {
    for (size_t i = 0; i < count_; ++i) {
        int rc = plugins_[i]->start();
        if (rc != 0) {
            for (size_t j = i; j > 0; --j) {
                plugins_[j - 1]->stop();
            }
            return rc;
        }
    }
    return 0;
}

void CordisRuntime::stop_all_lifo() noexcept {
    for (size_t i = count_; i > 0; --i) {
        if (plugins_[i - 1] != nullptr) {
            plugins_[i - 1]->stop();
        }
    }
    count_ = 0;
}

} // namespace forge

namespace {
forge::KokoroVoiceEngine g_voice_engine;
forge::LlamaRuntime g_llama_runtime;
}

extern "C" int forge_runtime_init(const char* files_dir, const char* cache_dir) {
    if (files_dir != nullptr && files_dir[0] != '\0') {
        char kv_cache_dir[256];
        std::snprintf(kv_cache_dir, sizeof(kv_cache_dir), "%s/cache", files_dir);
        g_llama_runtime.set_cache_dir(kv_cache_dir);
    } else {
        g_llama_runtime.set_cache_dir(cache_dir);
    }
    return 0;
}

extern "C" void forge_runtime_shutdown(void) {
    g_llama_runtime.unload_model();
}

extern "C" int forge_ingest_fd(int fd, uint64_t byte_len, ForgeBinaryProbe* out_probe) {
    if (fd < 0 || out_probe == nullptr) {
        return -1;
    }
    if (byte_len == 0u) {
        return -4;
    }
    int dup_fd = dup(fd);
    if (dup_fd < 0) {
        return -2;
    }
    size_t map_len = static_cast<size_t>(byte_len > 65536u ? 65536u : byte_len);
    void* addr = mmap(nullptr, map_len, PROT_READ, MAP_PRIVATE, dup_fd, 0);
    if (addr == MAP_FAILED) {
        close(dup_fd);
        return -3;
    }
    forge::MmapHandle handle(addr, map_len, dup_fd);
    madvise(addr, map_len, MADV_WILLNEED);

    out_probe->format_code = 0u;
    out_probe->arch_code = 0u;
    out_probe->bit_width = 0u;
    out_probe->section_count = 0u;
    out_probe->byte_length = byte_len;
    out_probe->xxh3_low = 0u;
    out_probe->xxh3_high = 0u;

#if defined(FORGE_HAS_XXHASH)
    XXH128_hash_t h = XXH3_128bits(handle.data(), handle.size());
    out_probe->xxh3_low = h.low64;
    out_probe->xxh3_high = h.high64;
#endif

#if defined(FORGE_HAS_CRAFT_BRIDGE)
    CraftProbeResult craft{};
    if (craft_probe_buffer(static_cast<const uint8_t*>(handle.data()), handle.size(), &craft) == 0) {
        out_probe->format_code = craft.format_code;
        out_probe->arch_code = craft.arch_code;
        out_probe->bit_width = craft.bit_width;
        out_probe->section_count = craft.section_count;
    }
#endif
    return 0;
}

extern "C" uint32_t forge_adblock_match_host(const char* host_utf8, size_t host_len) {
    if (host_utf8 == nullptr) {
        return 0u;
    }
    return forge::AdBlockMatcher::should_block_host(std::string_view(host_utf8, host_len)) ? 1u : 0u;
}

extern "C" uint32_t forge_simhash_distance(const uint8_t* a32, const uint8_t* b32) {
    if (a32 == nullptr || b32 == nullptr) {
        return 256u;
    }
    return forge::NeonSimhashScanner::hamming_distance(
        std::span<const uint8_t>(a32, 32u),
        std::span<const uint8_t>(b32, 32u));
}

extern "C" int forge_voice_select(const char* voice_id) {
    if (voice_id == nullptr) {
        return -1;
    }
    return g_voice_engine.select_voice(std::string_view(voice_id));
}

extern "C" void forge_llama_set_kernel_prompt(const char* kernel_prompt_utf8) {
    g_llama_runtime.set_kernel_prompt(kernel_prompt_utf8);
}

extern "C" int forge_llama_load_model(const char* model_path, int n_ctx, int n_threads, int n_gpu_layers) {
    return g_llama_runtime.load_model(model_path, n_ctx, n_threads, n_gpu_layers);
}

extern "C" int forge_llama_load_draft_model(const char* draft_path) {
    return g_llama_runtime.load_draft_model(draft_path);
}

extern "C" void forge_llama_unload_draft_model(void) {
    g_llama_runtime.unload_draft_model();
}

extern "C" void forge_llama_unload_model(void) {
    g_llama_runtime.unload_model();
}

extern "C" int forge_llama_is_loaded(void) {
    return g_llama_runtime.is_loaded() ? 1 : 0;
}

extern "C" int forge_llama_has_gpu_backend(void) {
    return g_llama_runtime.has_gpu_backend() ? 1 : 0;
}

extern "C" const char* forge_llama_status(void) {
    return g_llama_runtime.status_text().data();
}

extern "C" int forge_llama_generate(const char* prompt_utf8,
                                    const char* grammar_gbnf,
                                    int max_tokens,
                                    char* out_buf,
                                    size_t out_cap) {
    return g_llama_runtime.generate(prompt_utf8, grammar_gbnf, max_tokens, out_buf, out_cap);
}

extern "C" int forge_llama_generate_stream(const char* prompt_utf8,
                                           const char* grammar_gbnf,
                                           int max_tokens,
                                           int use_speculation,
                                           ForgeTokenCb token_cb,
                                           void* user_data,
                                           char* out_buf,
                                           size_t out_cap) {
    return g_llama_runtime.generate_stream(
        prompt_utf8, grammar_gbnf, max_tokens, use_speculation != 0, token_cb, user_data, out_buf, out_cap);
}

// --- JNI Exports ---

extern "C" JNIEXPORT jstring JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeVersion(JNIEnv* env, jobject /*thiz*/) {
#if defined(FORGE_HAS_LLAMA) && defined(FORGE_HAS_LZMA)
    return env->NewStringUTF("iridium-core 1.2 (arm64-v8a c++20 + llama.cpp + liblzma)");
#elif defined(FORGE_HAS_LLAMA)
    return env->NewStringUTF("iridium-core 1.2 (arm64-v8a c++20 + llama.cpp)");
#elif defined(FORGE_HAS_LZMA)
    return env->NewStringUTF("iridium-core 1.2 (arm64-v8a c++20 + liblzma)");
#else
    return env->NewStringUTF("iridium-core 1.2 (arm64-v8a c++20)");
#endif
}

extern "C" JNIEXPORT jint JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeInitRuntime(
    JNIEnv* env, jobject /*thiz*/, jstring files_dir, jstring cache_dir) {
    const char* f = files_dir ? env->GetStringUTFChars(files_dir, nullptr) : nullptr;
    const char* c = cache_dir ? env->GetStringUTFChars(cache_dir, nullptr) : nullptr;
    int rc = forge_runtime_init(f, c);
    if (f) env->ReleaseStringUTFChars(files_dir, f);
    if (c) env->ReleaseStringUTFChars(cache_dir, c);
    return rc;
}

extern "C" JNIEXPORT void JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeShutdownRuntime(JNIEnv* /*env*/, jobject /*thiz*/) {
    forge_runtime_shutdown();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeAdBlockMatch(
    JNIEnv* env, jobject /*thiz*/, jstring host) {
    if (host == nullptr) {
        return JNI_FALSE;
    }
    const char* chars = env->GetStringUTFChars(host, nullptr);
    jsize len = env->GetStringUTFLength(host);
    uint32_t blocked = forge_adblock_match_host(chars, static_cast<size_t>(len));
    env->ReleaseStringUTFChars(host, chars);
    return blocked != 0u ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeSelectVoice(
    JNIEnv* env, jobject /*thiz*/, jstring voice_id) {
    if (voice_id == nullptr) return -1;
    const char* v = env->GetStringUTFChars(voice_id, nullptr);
    int rc = forge_voice_select(v);
    env->ReleaseStringUTFChars(voice_id, v);
    return rc;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeProotStatus(
    JNIEnv* env, jobject /*thiz*/, jstring rootfs_path) {
    if (rootfs_path == nullptr) return -1;
    const char* p = env->GetStringUTFChars(rootfs_path, nullptr);
    int rc = forge_proot_status(p);
    env->ReleaseStringUTFChars(rootfs_path, p);
    return rc;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeCompileIridium(
    JNIEnv* env, jobject /*thiz*/, jstring source_utf8) {
    if (source_utf8 == nullptr) return -1;
    const char* src = env->GetStringUTFChars(source_utf8, nullptr);
    jsize len = env->GetStringUTFLength(source_utf8);
    ForgeGateReport report{};
    int rc = forge_compile_iridium(src, static_cast<size_t>(len), &report);
    env->ReleaseStringUTFChars(source_utf8, src);
    return (rc == 0) ? static_cast<jint>(report.passed_mask) : -static_cast<jint>(report.failed_gate);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeSimhashDistance(
    JNIEnv* env, jobject /*thiz*/, jbyteArray a, jbyteArray b) {
    if (a == nullptr || b == nullptr || env->GetArrayLength(a) < 32 || env->GetArrayLength(b) < 32) {
        return 256;
    }
    jbyte* pa = env->GetByteArrayElements(a, nullptr);
    jbyte* pb = env->GetByteArrayElements(b, nullptr);
    uint32_t d = forge_simhash_distance(reinterpret_cast<const uint8_t*>(pa),
                                        reinterpret_cast<const uint8_t*>(pb));
    env->ReleaseByteArrayElements(a, pa, JNI_ABORT);
    env->ReleaseByteArrayElements(b, pb, JNI_ABORT);
    return static_cast<jint>(d);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeLoadLlamaModel(
    JNIEnv* env, jobject /*thiz*/, jstring model_path, jint n_ctx, jint n_threads, jint n_gpu_layers) {
    if (model_path == nullptr) return -1;
    const char* p = env->GetStringUTFChars(model_path, nullptr);
    int rc = forge_llama_load_model(p, n_ctx, n_threads, n_gpu_layers);
    env->ReleaseStringUTFChars(model_path, p);
    return rc;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeLoadModelFd(
    JNIEnv* /*env*/, jobject /*thiz*/, jint detached_fd, jint n_ctx, jint n_threads, jint n_gpu_layers) {
    if (detached_fd < 0) return -1;
    char fd_path[64];
    std::snprintf(fd_path, sizeof(fd_path), "/proc/self/fd/%d", detached_fd);
    int rc = forge_llama_load_model(fd_path, n_ctx, n_threads, n_gpu_layers);
    // Takes ownership of detachFd() from Kotlin; POSIX mmap keeps mapped pages valid after close().
    close(detached_fd);
    return rc;
}

extern "C" JNIEXPORT void JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativePinKernelPrompt(
    JNIEnv* env, jobject /*thiz*/, jstring kernel_prompt_utf8) {
    if (kernel_prompt_utf8 == nullptr) return;
    const char* p = env->GetStringUTFChars(kernel_prompt_utf8, nullptr);
    forge_llama_set_kernel_prompt(p);
    env->ReleaseStringUTFChars(kernel_prompt_utf8, p);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeLoadDraftModel(
    JNIEnv* env, jobject /*thiz*/, jstring draft_path) {
    if (draft_path == nullptr) {
        forge_llama_unload_draft_model();
        return 0;
    }
    const char* p = env->GetStringUTFChars(draft_path, nullptr);
    int rc = forge_llama_load_draft_model(p);
    env->ReleaseStringUTFChars(draft_path, p);
    return rc;
}

extern "C" JNIEXPORT void JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeUnloadDraftModel(JNIEnv* /*env*/, jobject /*thiz*/) {
    forge_llama_unload_draft_model();
}

extern "C" JNIEXPORT void JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeUnloadLlamaModel(JNIEnv* /*env*/, jobject /*thiz*/) {
    forge_llama_unload_model();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeIsLlamaLoaded(JNIEnv* /*env*/, jobject /*thiz*/) {
    return forge_llama_is_loaded() != 0 ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeHasGpuBackend(JNIEnv* /*env*/, jobject /*thiz*/) {
    return forge_llama_has_gpu_backend() != 0 ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeLlamaStatus(JNIEnv* env, jobject /*thiz*/) {
    return env->NewStringUTF(forge_llama_status());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeGenerateLlama(
    JNIEnv* env, jobject /*thiz*/, jstring prompt_utf8, jstring grammar_gbnf, jint max_tokens) {
    if (prompt_utf8 == nullptr) return env->NewStringUTF("");
    const char* prompt = env->GetStringUTFChars(prompt_utf8, nullptr);
    const char* grammar = grammar_gbnf ? env->GetStringUTFChars(grammar_gbnf, nullptr) : nullptr;
    char out_buf[8192];
    out_buf[0] = '\0';
    int n = forge_llama_generate(prompt, grammar, max_tokens, out_buf, sizeof(out_buf));
    env->ReleaseStringUTFChars(prompt_utf8, prompt);
    if (grammar) env->ReleaseStringUTFChars(grammar_gbnf, grammar);
    if (n < 0) {
        return env->NewStringUTF("");
    }
    return env->NewStringUTF(out_buf);
}

namespace {
struct JniTokenStreamCtx {
    JNIEnv* env;
    jobject listener;
    jmethodID method_id;
};

void jni_token_stream_bridge(const char* piece_utf8,
                             float tokens_per_sec,
                             void* user_data) {
    auto* ctx = static_cast<JniTokenStreamCtx*>(user_data);
    if (ctx == nullptr || ctx->env == nullptr || ctx->listener == nullptr || ctx->method_id == nullptr) {
        return;
    }
    jstring jpiece = ctx->env->NewStringUTF(piece_utf8 ? piece_utf8 : "");
    ctx->env->CallVoidMethod(
        ctx->listener,
        ctx->method_id,
        jpiece,
        static_cast<jfloat>(tokens_per_sec));
    if (jpiece != nullptr) {
        ctx->env->DeleteLocalRef(jpiece);
    }
    if (ctx->env->ExceptionCheck()) {
        ctx->env->ExceptionClear();
    }
}
} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeGenerateLlamaStream(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring prompt_utf8,
    jstring grammar_gbnf,
    jint max_tokens,
    jboolean use_speculation,
    jobject listener) {
    if (prompt_utf8 == nullptr) return env->NewStringUTF("");
    const char* prompt = env->GetStringUTFChars(prompt_utf8, nullptr);
    const char* grammar = grammar_gbnf ? env->GetStringUTFChars(grammar_gbnf, nullptr) : nullptr;

    JniTokenStreamCtx cb_ctx{env, nullptr, nullptr};
    ForgeTokenCb cb_ptr = nullptr;
    if (listener != nullptr) {
        jclass cls = env->GetObjectClass(listener);
        if (cls != nullptr) {
            jmethodID mid = env->GetMethodID(cls, "onToken", "(Ljava/lang/String;F)V");
            if (mid != nullptr) {
                cb_ctx.listener = listener;
                cb_ctx.method_id = mid;
                cb_ptr = jni_token_stream_bridge;
            }
            env->DeleteLocalRef(cls);
        }
    }

    char out_buf[8192];
    out_buf[0] = '\0';
    int n = forge_llama_generate_stream(
        prompt, grammar, max_tokens, use_speculation == JNI_TRUE ? 1 : 0, cb_ptr, &cb_ctx, out_buf, sizeof(out_buf));
    env->ReleaseStringUTFChars(prompt_utf8, prompt);
    if (grammar) env->ReleaseStringUTFChars(grammar_gbnf, grammar);
    if (n < 0) {
        return env->NewStringUTF("");
    }
    return env->NewStringUTF(out_buf);
}

namespace {
struct JniExtractProgressCtx {
    JNIEnv* env;
    jobject listener;
    jmethodID method_id;
};

void jni_extract_progress_bridge(int64_t files_done,
                                 int64_t bytes_done,
                                 const char* current_entry,
                                 void* user_data) {
    auto* ctx = static_cast<JniExtractProgressCtx*>(user_data);
    if (ctx == nullptr || ctx->env == nullptr || ctx->listener == nullptr || ctx->method_id == nullptr) {
        return;
    }
    jstring jentry = ctx->env->NewStringUTF(current_entry ? current_entry : "");
    ctx->env->CallVoidMethod(
        ctx->listener,
        ctx->method_id,
        static_cast<jlong>(files_done),
        static_cast<jlong>(bytes_done),
        jentry);
    if (jentry != nullptr) {
        ctx->env->DeleteLocalRef(jentry);
    }
    if (ctx->env->ExceptionCheck()) {
        ctx->env->ExceptionClear();
    }
}
} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeExtractTarXz(
    JNIEnv* env, jobject /*thiz*/, jstring archive_path, jstring dest_dir, jobject listener) {
    if (archive_path == nullptr || dest_dir == nullptr) {
        return -1;
    }
    const char* arch = env->GetStringUTFChars(archive_path, nullptr);
    const char* dest = env->GetStringUTFChars(dest_dir, nullptr);

    JniExtractProgressCtx cb_ctx{env, nullptr, nullptr};
    ForgeExtractProgressCb cb_ptr = nullptr;
    if (listener != nullptr) {
        jclass cls = env->GetObjectClass(listener);
        if (cls != nullptr) {
            jmethodID mid = env->GetMethodID(cls, "onProgress", "(JJLjava/lang/String;)V");
            if (mid != nullptr) {
                cb_ctx.listener = listener;
                cb_ctx.method_id = mid;
                cb_ptr = jni_extract_progress_bridge;
            }
            env->DeleteLocalRef(cls);
        }
    }

    int rc = forge_extract_tar_xz(arch, dest, cb_ptr, &cb_ctx);
    env->ReleaseStringUTFChars(archive_path, arch);
    env->ReleaseStringUTFChars(dest_dir, dest);
    return rc;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeExtractLastError(JNIEnv* env, jobject /*thiz*/) {
    return env->NewStringUTF(forge_extract_last_error());
}

namespace {
struct JniPtyOutputCtx {
    JNIEnv* env;
    jobject listener;
    jmethodID method_id;
};

void jni_pty_output_bridge(const char* chunk_utf8, void* user_data) {
    auto* ctx = static_cast<JniPtyOutputCtx*>(user_data);
    if (ctx == nullptr || ctx->env == nullptr || ctx->listener == nullptr || ctx->method_id == nullptr) {
        return;
    }
    jstring jchunk = ctx->env->NewStringUTF(chunk_utf8 ? chunk_utf8 : "");
    ctx->env->CallVoidMethod(ctx->listener, ctx->method_id, jchunk);
    if (jchunk != nullptr) {
        ctx->env->DeleteLocalRef(jchunk);
    }
    if (ctx->env->ExceptionCheck()) {
        ctx->env->ExceptionClear();
    }
}

void release_jstring_array(JNIEnv* env, jobjectArray arr, const char** c_strs, jsize count) noexcept {
    if (arr != nullptr && c_strs != nullptr) {
        for (jsize i = 0; i < count; ++i) {
            if (c_strs[i] != nullptr) {
                auto jstr = static_cast<jstring>(env->GetObjectArrayElement(arr, i));
                if (jstr != nullptr) {
                    env->ReleaseStringUTFChars(jstr, c_strs[i]);
                    env->DeleteLocalRef(jstr);
                }
            }
        }
    }
    delete[] c_strs;
}
} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeExecPty(
    JNIEnv* env,
    jobject /*thiz*/,
    jobjectArray args_arr,
    jobjectArray env_arr,
    jstring cwd,
    jint cols,
    jint rows,
    jint timeout_sec,
    jintArray out_exit_code,
    jobject listener) {
    if (args_arr == nullptr) {
        return env->NewStringUTF("Missing PTY argv");
    }
    const jsize argc = env->GetArrayLength(args_arr);
    if (argc <= 0) {
        return env->NewStringUTF("Empty PTY argv");
    }

    auto** argv = new (std::nothrow) const char*[static_cast<size_t>(argc + 1)];
    if (argv == nullptr) {
        return env->NewStringUTF("Out of memory allocating PTY argv");
    }
    for (jsize i = 0; i <= argc; ++i) argv[i] = nullptr;

    for (jsize i = 0; i < argc; ++i) {
        auto jstr = static_cast<jstring>(env->GetObjectArrayElement(args_arr, i));
        if (jstr != nullptr) {
            argv[i] = env->GetStringUTFChars(jstr, nullptr);
            env->DeleteLocalRef(jstr);
        } else {
            argv[i] = "";
        }
    }

    const jsize envc = (env_arr != nullptr) ? env->GetArrayLength(env_arr) : 0;
    const char** envp = nullptr;
    if (envc > 0) {
        envp = new (std::nothrow) const char*[static_cast<size_t>(envc + 1)];
        if (envp != nullptr) {
            for (jsize i = 0; i <= envc; ++i) envp[i] = nullptr;
            for (jsize i = 0; i < envc; ++i) {
                auto jstr = static_cast<jstring>(env->GetObjectArrayElement(env_arr, i));
                if (jstr != nullptr) {
                    envp[i] = env->GetStringUTFChars(jstr, nullptr);
                    env->DeleteLocalRef(jstr);
                }
            }
        }
    }

    const char* cwd_c = (cwd != nullptr) ? env->GetStringUTFChars(cwd, nullptr) : nullptr;

    JniPtyOutputCtx cb_ctx{env, nullptr, nullptr};
    ForgePtyOutputCb cb_ptr = nullptr;
    if (listener != nullptr) {
        jclass cls = env->GetObjectClass(listener);
        if (cls != nullptr) {
            jmethodID mid = env->GetMethodID(cls, "onOutput", "(Ljava/lang/String;)V");
            if (mid != nullptr) {
                cb_ctx.listener = listener;
                cb_ctx.method_id = mid;
                cb_ptr = jni_pty_output_bridge;
            }
            env->DeleteLocalRef(cls);
        }
    }

    constexpr size_t kOutCap = 65536u;
    auto* out_buf = new (std::nothrow) char[kOutCap];
    if (out_buf != nullptr) out_buf[0] = '\0';

    int exit_code = -1;
    forge_pty_run_stream(
        argv,
        envp,
        cwd_c,
        cols,
        rows,
        timeout_sec,
        cb_ptr,
        &cb_ctx,
        out_buf,
        out_buf != nullptr ? kOutCap : 0u,
        &exit_code);

    if (out_exit_code != nullptr && env->GetArrayLength(out_exit_code) >= 1) {
        jint val = static_cast<jint>(exit_code);
        env->SetIntArrayRegion(out_exit_code, 0, 1, &val);
    }

    if (cwd_c != nullptr) env->ReleaseStringUTFChars(cwd, cwd_c);
    release_jstring_array(env, args_arr, argv, argc);
    if (envp != nullptr) {
        release_jstring_array(env, env_arr, envp, envc);
    }

    jstring res = env->NewStringUTF(out_buf != nullptr ? out_buf : "");
    delete[] out_buf;
    return res;
}
