#include "forge/forge_c.h"
#include "forge/adblock_scraper.hpp"
#include "forge/hippocampus.hpp"
#include "forge/plugins.hpp"
#include "forge/voice_engine.hpp"

#include <jni.h>
#include <sys/mman.h>
#include <unistd.h>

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
}

extern "C" int forge_runtime_init(const char* /*files_dir*/, const char* /*cache_dir*/) {
    return 0;
}

extern "C" void forge_runtime_shutdown(void) {}

extern "C" int forge_ingest_fd(int fd, uint64_t byte_len, ForgeBinaryProbe* out_probe) {
    if (fd < 0 || out_probe == nullptr) {
        return -1;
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

extern "C" JNIEXPORT jstring JNICALL
Java_com_arrbisto_iridiumforge_core_IridiumNativeBridge_nativeVersion(JNIEnv* env, jobject /*thiz*/) {
    return env->NewStringUTF("iridium-core 1.0 (arm64-v8a c++20 -fno-exceptions -fno-rtti)");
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
