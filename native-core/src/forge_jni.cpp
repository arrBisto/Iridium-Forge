#include "forge/forge_c.h"
#include "forge/adblock_scraper.hpp"
#include "forge/hippocampus.hpp"
#include "forge/llama_runtime.hpp"
#include "forge/plugins.hpp"
#include "forge/voice_engine.hpp"

#include <cstdio>
#include <jni.h>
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

extern "C" int forge_runtime_init(const char* /*files_dir*/, const char* /*cache_dir*/) {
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

extern "C" int forge_llama_load_model(const char* model_path, int n_ctx, int n_threads, int n_gpu_layers) {
    return g_llama_runtime.load_model(model_path, n_ctx, n_threads, n_gpu_layers);
}

extern "C" void forge_llama_unload_model(void) {
    g_llama_runtime.unload_model();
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

// --- JNI Exports ---

extern "C" JNIEXPORT jstring JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeVersion(JNIEnv* env, jobject /*thiz*/) {
#if defined(FORGE_HAS_LLAMA)
    return env->NewStringUTF("iridium-core 1.0 (arm64-v8a c++20 + llama.cpp)");
#else
    return env->NewStringUTF("iridium-core 1.0 (arm64-v8a c++20)");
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
    JNIEnv* /*env*/, jobject /*thiz*/, jint fd, jint n_ctx, jint n_threads, jint n_gpu_layers) {
    if (fd < 0) return -1;
    int dup_fd = dup(fd);
    if (dup_fd < 0) return -2;
    char fd_path[64];
    std::snprintf(fd_path, sizeof(fd_path), "/proc/self/fd/%d", dup_fd);
    int rc = forge_llama_load_model(fd_path, n_ctx, n_threads, n_gpu_layers);
    close(dup_fd);
    return rc;
}

extern "C" JNIEXPORT void JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeUnloadLlamaModel(JNIEnv* /*env*/, jobject /*thiz*/) {
    forge_llama_unload_model();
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
