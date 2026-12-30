#ifndef IRIDIUM_FORGE_PLUGINS_HPP
#define IRIDIUM_FORGE_PLUGINS_HPP

#include <stddef.h>
#include <stdint.h>
#include <string_view>

namespace forge {

class ResourceGuard final {
public:
    using CleanupFn = void (*)(void*);

    ResourceGuard() noexcept : fn_(nullptr), ctx_(nullptr) {}
    ResourceGuard(CleanupFn fn, void* ctx) noexcept : fn_(fn), ctx_(ctx) {}
    ResourceGuard(const ResourceGuard&) = delete;
    ResourceGuard& operator=(const ResourceGuard&) = delete;

    ResourceGuard(ResourceGuard&& other) noexcept : fn_(other.fn_), ctx_(other.ctx_) {
        other.fn_ = nullptr;
        other.ctx_ = nullptr;
    }

    ~ResourceGuard() noexcept {
        if (fn_ != nullptr) {
            fn_(ctx_);
        }
    }

    void release() noexcept {
        fn_ = nullptr;
        ctx_ = nullptr;
    }

private:
    CleanupFn fn_;
    void* ctx_;
};

class MmapHandle final {
public:
    MmapHandle() noexcept : addr_(nullptr), len_(0), fd_(-1) {}
    MmapHandle(void* addr, size_t len, int fd) noexcept : addr_(addr), len_(len), fd_(fd) {}
    MmapHandle(const MmapHandle&) = delete;
    MmapHandle& operator=(const MmapHandle&) = delete;
    ~MmapHandle() noexcept;

    void* data() const noexcept { return addr_; }
    size_t size() const noexcept { return len_; }
    bool valid() const noexcept { return addr_ != nullptr && len_ > 0; }

private:
    void* addr_;
    size_t len_;
    int fd_;
};

class IFiberPlugin {
public:
    virtual ~IFiberPlugin() noexcept = default;
    virtual std::string_view id() const noexcept = 0;
    virtual int start() noexcept = 0;
    virtual void stop() noexcept = 0;
};

class CordisRuntime final {
public:
    static constexpr size_t kMaxPlugins = 16;

    CordisRuntime() noexcept;
    ~CordisRuntime() noexcept;

    int register_plugin(IFiberPlugin* plugin) noexcept;
    int start_all() noexcept;
    void stop_all_lifo() noexcept;
    size_t count() const noexcept { return count_; }

private:
    IFiberPlugin* plugins_[kMaxPlugins];
    size_t count_;
};

} // namespace forge

#endif
