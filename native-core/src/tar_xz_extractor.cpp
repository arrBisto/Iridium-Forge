#include "forge/forge_c.h"

#include <chrono>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <mutex>
#include <string>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

#if defined(__ANDROID__)
#include <android/log.h>
#define FORGE_TAR_TAG "IridiumTarXz"
#endif

#if defined(FORGE_HAS_LZMA)
#include <lzma.h>
#endif

namespace {

constexpr size_t kTarBlockSize = 512u;
constexpr size_t kOutChunkSize = 262144u; // 256 KB streaming chunk
constexpr size_t kMaxMetaSize = 1024u * 1024u; // 1 MB safety cap for PAX / GNU long metadata

std::mutex g_extract_mutex;
char g_last_extract_error[512] = {};

void set_extract_error(const char* msg) noexcept {
    std::lock_guard<std::mutex> lock(g_extract_mutex);
    std::snprintf(g_last_extract_error, sizeof(g_last_extract_error), "%s", msg ? msg : "");
#if defined(__ANDROID__)
    if (msg != nullptr && msg[0] != '\0') {
        __android_log_print(ANDROID_LOG_ERROR, FORGE_TAR_TAG, "%s", msg);
    }
#endif
}

bool make_dirs(const std::string& path, mode_t leaf_mode = 0755) noexcept {
    if (path.empty()) return false;
    std::string cur;
    cur.reserve(path.size());
    for (size_t i = 0; i < path.size(); ++i) {
        const char c = path[i];
        cur.push_back(c);
        if ((c == '/' && i > 0) || i + 1 == path.size()) {
            const bool is_leaf = (i + 1 == path.size());
            const mode_t m = is_leaf ? (leaf_mode | 0700u) : 0755u;
            if (mkdir(cur.c_str(), m) != 0 && errno != EEXIST) {
                struct stat st{};
                if (stat(cur.c_str(), &st) != 0 || !S_ISDIR(st.st_mode)) {
                    return false;
                }
            }
        }
    }
    return true;
}

bool ensure_parent_dirs(const std::string& full_path) noexcept {
    const size_t slash = full_path.rfind('/');
    if (slash == std::string::npos || slash == 0u) return true;
    return make_dirs(full_path.substr(0, slash), 0755u);
}

bool has_parent_traversal(const char* rel) noexcept {
    if (rel == nullptr || rel[0] == '\0') return false;
    const char* p = rel;
    while (*p != '\0') {
        while (*p == '/') ++p;
        if (*p == '\0') break;
        const char* start = p;
        while (*p != '\0' && *p != '/') ++p;
        const size_t seg_len = static_cast<size_t>(p - start);
        if (seg_len == 2u && start[0] == '.' && start[1] == '.') {
            return true;
        }
    }
    return false;
}

const char* normalize_rootfs_relpath(const char* raw) noexcept {
    if (raw == nullptr) return "";
    const char* p = raw;
    while (*p == '/') ++p;
    while (p[0] == '.' && p[1] == '/') {
        p += 2;
        while (*p == '/') ++p;
    }
    if (std::strcmp(p, ".") == 0 || std::strcmp(p, "kali-arm64") == 0) {
        return "";
    }
    constexpr const char* kPrefix = "kali-arm64/";
    constexpr size_t kPrefixLen = 11u;
    if (std::strncmp(p, kPrefix, kPrefixLen) == 0) {
        p += kPrefixLen;
        while (*p == '/') ++p;
    }
    return p;
}

#if defined(FORGE_HAS_LZMA)

bool is_zero_block(const uint8_t* block) noexcept {
    for (size_t i = 0; i < kTarBlockSize; ++i) {
        if (block[i] != 0u) return false;
    }
    return true;
}

uint64_t parse_octal_or_base256(const uint8_t* field, size_t len) noexcept {
    if (len == 0u) return 0u;
    // GNU tar base-256 encoding when high bit of first byte is set
    if ((field[0] & 0x80u) != 0u) {
        uint64_t val = static_cast<uint64_t>(field[0] & 0x7Fu);
        for (size_t i = 1u; i < len; ++i) {
            val = (val << 8u) | static_cast<uint64_t>(field[i]);
        }
        return val;
    }
    uint64_t val = 0u;
    size_t i = 0u;
    while (i < len && (field[i] == ' ' || field[i] == '\0')) ++i;
    for (; i < len && field[i] >= '0' && field[i] <= '7'; ++i) {
        val = (val << 3u) | static_cast<uint64_t>(field[i] - '0');
    }
    return val;
}

bool verify_tar_checksum(const uint8_t* hdr) noexcept {
    const uint64_t expected = parse_octal_or_base256(hdr + 148u, 8u);
    uint64_t usum = 0u;
    int64_t ssum = 0;
    for (size_t i = 0u; i < kTarBlockSize; ++i) {
        const uint8_t b = (i >= 148u && i < 156u) ? static_cast<uint8_t>(' ') : hdr[i];
        usum += b;
        ssum += static_cast<int8_t>(b);
    }
    return (usum == expected) || (ssum >= 0 && static_cast<uint64_t>(ssum) == expected);
}

std::string read_c_field(const uint8_t* field, size_t max_len) {
    size_t n = 0u;
    while (n < max_len && field[n] != '\0') ++n;
    return std::string(reinterpret_cast<const char*>(field), n);
}

struct PaxOverrides {
    bool has_path = false;
    bool has_linkpath = false;
    bool has_size = false;
    std::string path;
    std::string linkpath;
    uint64_t size = 0u;

    void clear() noexcept {
        has_path = false;
        has_linkpath = false;
        has_size = false;
        path.clear();
        linkpath.clear();
        size = 0u;
    }
};

void parse_pax_records(const std::string& blob, PaxOverrides& out) {
    const size_t total = blob.size();
    size_t pos = 0u;
    while (pos < total) {
        // Format: "<decimal_length> <key>=<value>\n"
        size_t len_end = blob.find(' ', pos);
        if (len_end == std::string::npos || len_end == pos) break;
        size_t rec_len = 0u;
        bool valid_num = true;
        for (size_t i = pos; i < len_end; ++i) {
            const char c = blob[i];
            if (c < '0' || c > '9') {
                valid_num = false;
                break;
            }
            rec_len = rec_len * 10u + static_cast<size_t>(c - '0');
        }
        if (!valid_num || rec_len < 3u || pos + rec_len > total) break;

        const size_t kv_start = len_end + 1u;
        size_t kv_end = pos + rec_len;
        if (kv_end > kv_start && blob[kv_end - 1u] == '\n') --kv_end;
        const size_t eq = blob.find('=', kv_start);
        if (eq != std::string::npos && eq < kv_end) {
            const std::string key = blob.substr(kv_start, eq - kv_start);
            const std::string val = blob.substr(eq + 1u, kv_end - (eq + 1u));
            if (key == "path") {
                out.has_path = true;
                out.path = val;
            } else if (key == "linkpath") {
                out.has_linkpath = true;
                out.linkpath = val;
            } else if (key == "size") {
                char* endp = nullptr;
                unsigned long long parsed = std::strtoull(val.c_str(), &endp, 10);
                if (endp != val.c_str() && *endp == '\0') {
                    out.has_size = true;
                    out.size = static_cast<uint64_t>(parsed);
                }
            }
        }
        pos += rec_len;
    }
}

struct DeferredChmod {
    std::string path;
    mode_t mode;
};

class StreamingTarExtractor {
public:
    StreamingTarExtractor(const std::string& dest_base,
                          ForgeExtractProgressCb progress_cb,
                          void* user_data)
        : dest_base_(dest_base),
          progress_cb_(progress_cb),
          user_data_(user_data),
          last_emit_(std::chrono::steady_clock::now()) {}

    ~StreamingTarExtractor() {
        close_out_fd();
    }

    int feed(const uint8_t* data, size_t len) noexcept {
        size_t off = 0u;
        while (off < len) {
            if (eof_reached_) return 0;

            if (state_ == State::HEADER) {
                const size_t need = kTarBlockSize - hdr_fill_;
                const size_t take = (len - off < need) ? (len - off) : need;
                std::memcpy(hdr_buf_ + hdr_fill_, data + off, take);
                hdr_fill_ += take;
                off += take;
                if (hdr_fill_ == kTarBlockSize) {
                    hdr_fill_ = 0u;
                    const int rc = process_header();
                    if (rc != 0) return rc;
                }
            } else if (state_ == State::DATA) {
                const uint64_t rem_chunk = static_cast<uint64_t>(len - off);
                const size_t take = static_cast<size_t>((rem_chunk < data_remaining_) ? rem_chunk : data_remaining_);
                const int rc = process_data(data + off, take);
                if (rc != 0) return rc;
                off += take;
                data_remaining_ -= take;
                if (data_remaining_ == 0u) {
                    const int frc = finish_entry();
                    if (frc != 0) return frc;
                    if (pad_remaining_ > 0u) {
                        state_ = State::PAD;
                    } else {
                        state_ = State::HEADER;
                    }
                }
            } else {
                const size_t take = (len - off < pad_remaining_) ? (len - off) : pad_remaining_;
                off += take;
                pad_remaining_ -= take;
                if (pad_remaining_ == 0u) {
                    state_ = State::HEADER;
                }
            }
        }
        return 0;
    }

    int finalize() noexcept {
        close_out_fd();
        if (state_ == State::DATA && data_remaining_ > 0u) {
            set_extract_error("Truncated tar stream: unexpected EOF inside file entry");
            return -6;
        }
        // Apply deferred restrictive directory permissions deepest-first so extraction never hits EACCES
        for (size_t i = deferred_dirs_.size(); i > 0u; --i) {
            const auto& d = deferred_dirs_[i - 1u];
            (void)chmod(d.path.c_str(), d.mode & 07777u);
        }
        if (progress_cb_ != nullptr) {
            progress_cb_(files_done_, bytes_done_, "done", user_data_);
        }
#if defined(__ANDROID__)
        __android_log_print(ANDROID_LOG_INFO, FORGE_TAR_TAG,
                            "forge_extract_tar_xz complete: files=%lld bytes=%lld skipped_dev=%lld",
                            static_cast<long long>(files_done_),
                            static_cast<long long>(bytes_done_),
                            static_cast<long long>(skipped_devices_));
#endif
        return 0;
    }

private:
    enum class State { HEADER, DATA, PAD };
    enum class MetaKind { NONE, PAX_LOCAL, PAX_GLOBAL, GNU_LONGNAME, GNU_LONGLINK };

    void close_out_fd() noexcept {
        if (out_fd_ >= 0) {
            if (current_mode_ != 0u) {
                (void)fchmod(out_fd_, current_mode_ & 07777u);
            }
            close(out_fd_);
            out_fd_ = -1;
        }
    }

    void emit_progress(const char* entry_label) noexcept {
        if (progress_cb_ == nullptr) return;
        const auto now = std::chrono::steady_clock::now();
        const auto elapsed_ms = std::chrono::duration_cast<std::chrono::milliseconds>(now - last_emit_).count();
        if (elapsed_ms >= 200 || (files_done_ % 250) == 0) {
            last_emit_ = now;
            progress_cb_(files_done_, bytes_done_, entry_label ? entry_label : "", user_data_);
        }
    }

    int process_header() noexcept {
        if (is_zero_block(hdr_buf_)) {
            ++zero_blocks_;
            if (zero_blocks_ >= 2) {
                eof_reached_ = true;
            }
            return 0;
        }
        zero_blocks_ = 0;

        if (!verify_tar_checksum(hdr_buf_)) {
            set_extract_error("Corrupt tar header checksum in .tar.xz stream");
            return -3;
        }

        const char typeflag = static_cast<char>(hdr_buf_[156u]);
        const mode_t mode = static_cast<mode_t>(parse_octal_or_base256(hdr_buf_ + 100u, 8u) & 07777u);
        uint64_t size = parse_octal_or_base256(hdr_buf_ + 124u, 12u);

        if (pax_local_.has_size && typeflag != 'x' && typeflag != 'g' && typeflag != 'L' && typeflag != 'K') {
            size = pax_local_.size;
        } else if (pax_global_.has_size && typeflag != 'x' && typeflag != 'g' && typeflag != 'L' && typeflag != 'K') {
            size = pax_global_.size;
        }

        const size_t pad = static_cast<size_t>((kTarBlockSize - (size % kTarBlockSize)) % kTarBlockSize);
        data_remaining_ = size;
        pad_remaining_ = pad;
        meta_kind_ = MetaKind::NONE;
        meta_buf_.clear();
        close_out_fd();
        current_mode_ = mode;
        current_rel_.clear();

        // Handle PAX extended headers & GNU long name/link headers
        if (typeflag == 'x' || typeflag == 'g' || typeflag == 'L' || typeflag == 'K') {
            if (size > kMaxMetaSize) {
                set_extract_error("Tar extended metadata header exceeds 1 MB limit");
                return -3;
            }
            if (typeflag == 'x') meta_kind_ = MetaKind::PAX_LOCAL;
            else if (typeflag == 'g') meta_kind_ = MetaKind::PAX_GLOBAL;
            else if (typeflag == 'L') meta_kind_ = MetaKind::GNU_LONGNAME;
            else meta_kind_ = MetaKind::GNU_LONGLINK;
            meta_buf_.reserve(static_cast<size_t>(size));
            state_ = (size > 0u) ? State::DATA : ((pad > 0u) ? State::PAD : State::HEADER);
            return 0;
        }

        // Assemble path from overrides (PAX local > GNU long > PAX global > UStar prefix+name)
        std::string raw_path;
        if (pax_local_.has_path) {
            raw_path = pax_local_.path;
        } else if (!gnu_longname_.empty()) {
            raw_path = gnu_longname_;
        } else if (pax_global_.has_path) {
            raw_path = pax_global_.path;
        } else {
            const std::string name = read_c_field(hdr_buf_, 100u);
            const bool is_ustar = (std::memcmp(hdr_buf_ + 257u, "ustar", 5u) == 0);
            const std::string prefix = is_ustar ? read_c_field(hdr_buf_ + 345u, 155u) : std::string();
            raw_path = prefix.empty() ? name : (prefix + "/" + name);
        }

        std::string raw_link;
        if (pax_local_.has_linkpath) {
            raw_link = pax_local_.linkpath;
        } else if (!gnu_longlink_.empty()) {
            raw_link = gnu_longlink_;
        } else if (pax_global_.has_linkpath) {
            raw_link = pax_global_.linkpath;
        } else {
            raw_link = read_c_field(hdr_buf_ + 157u, 100u);
        }

        // Per-entry overrides are consumed immediately
        pax_local_.clear();
        gnu_longname_.clear();
        gnu_longlink_.clear();

        // Strip trailing slashes from directory entries before normalization
        while (raw_path.size() > 1u && raw_path.back() == '/') {
            raw_path.pop_back();
        }
        const char* rel = normalize_rootfs_relpath(raw_path.c_str());
        if (rel[0] == '\0') {
            state_ = (size > 0u) ? State::DATA : ((pad > 0u) ? State::PAD : State::HEADER);
            return 0;
        }
        if (has_parent_traversal(rel)) {
            char buf[512];
            std::snprintf(buf, sizeof(buf), "Blocked unsafe path traversal entry: %s", rel);
            set_extract_error(buf);
            return -4;
        }

        current_rel_.assign(rel);
        const std::string full_path = dest_base_ + "/" + current_rel_;

        // Unprivileged Android cannot mknod /dev/* nodes or FIFOs; proot bind-mounts host /dev at runtime
        if (typeflag == '3' || typeflag == '4' || typeflag == '6') {
            ++skipped_devices_;
            state_ = (size > 0u) ? State::DATA : ((pad > 0u) ? State::PAD : State::HEADER);
            return 0;
        }

        if (typeflag == '5') {
            if (!make_dirs(full_path, 0755u)) {
                char buf[512];
                std::snprintf(buf, sizeof(buf), "Failed to create directory %s (errno=%d)",
                              current_rel_.c_str(), errno);
                set_extract_error(buf);
                return -5;
            }
            if ((mode & 0700u) != 0700u) {
                deferred_dirs_.push_back(DeferredChmod{full_path, mode});
            } else {
                (void)chmod(full_path.c_str(), mode & 07777u);
            }
            ++files_done_;
            emit_progress(current_rel_.c_str());
            state_ = (size > 0u) ? State::DATA : ((pad > 0u) ? State::PAD : State::HEADER);
            return 0;
        }

        if (typeflag == '2') {
            // Symbolic link (may point to absolute path inside Kali rootfs like /etc/alternatives/...)
            if (!ensure_parent_dirs(full_path)) {
                char buf[512];
                std::snprintf(buf, sizeof(buf), "Failed to create parent dirs for symlink %s",
                              current_rel_.c_str());
                set_extract_error(buf);
                return -5;
            }
            unlink(full_path.c_str());
            if (symlink(raw_link.c_str(), full_path.c_str()) != 0) {
#if defined(__ANDROID__)
                __android_log_print(ANDROID_LOG_WARN, FORGE_TAR_TAG,
                                    "symlink failed (%s -> %s, errno=%d)",
                                    current_rel_.c_str(), raw_link.c_str(), errno);
#endif
            }
            ++files_done_;
            emit_progress(current_rel_.c_str());
            state_ = (size > 0u) ? State::DATA : ((pad > 0u) ? State::PAD : State::HEADER);
            return 0;
        }

        if (typeflag == '1') {
            // Hard link inside rootfs
            const char* link_rel = normalize_rootfs_relpath(raw_link.c_str());
            if (link_rel[0] != '\0' && !has_parent_traversal(link_rel)) {
                if (!ensure_parent_dirs(full_path)) {
                    char buf[512];
                    std::snprintf(buf, sizeof(buf), "Failed to create parent dirs for hardlink %s",
                                  current_rel_.c_str());
                    set_extract_error(buf);
                    return -5;
                }
                const std::string target_full = dest_base_ + "/" + link_rel;
                unlink(full_path.c_str());
                if (link(target_full.c_str(), full_path.c_str()) != 0) {
#if defined(__ANDROID__)
                    __android_log_print(ANDROID_LOG_WARN, FORGE_TAR_TAG,
                                        "hardlink failed (%s -> %s, errno=%d)",
                                        current_rel_.c_str(), link_rel, errno);
#endif
                }
            }
            ++files_done_;
            emit_progress(current_rel_.c_str());
            state_ = (size > 0u) ? State::DATA : ((pad > 0u) ? State::PAD : State::HEADER);
            return 0;
        }

        if (typeflag == '0' || typeflag == '\0') {
            if (!ensure_parent_dirs(full_path)) {
                char buf[512];
                std::snprintf(buf, sizeof(buf), "Failed to create parent dirs for file %s",
                              current_rel_.c_str());
                set_extract_error(buf);
                return -5;
            }
            unlink(full_path.c_str());
            out_fd_ = open(full_path.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0644);
            if (out_fd_ < 0) {
                char buf[512];
                std::snprintf(buf, sizeof(buf), "Failed to create file %s (errno=%d)",
                              current_rel_.c_str(), errno);
                set_extract_error(buf);
                return -5;
            }
            if (size == 0u) {
                close_out_fd();
                ++files_done_;
                emit_progress(current_rel_.c_str());
                state_ = (pad > 0u) ? State::PAD : State::HEADER;
            } else {
                state_ = State::DATA;
            }
            return 0;
        }

        // Skip unrecognized vendor metadata headers cleanly
        state_ = (size > 0u) ? State::DATA : ((pad > 0u) ? State::PAD : State::HEADER);
        return 0;
    }

    int process_data(const uint8_t* data, size_t len) noexcept {
        if (meta_kind_ != MetaKind::NONE) {
            meta_buf_.append(reinterpret_cast<const char*>(data), len);
            return 0;
        }
        if (out_fd_ < 0) {
            return 0;
        }
        size_t written = 0u;
        while (written < len) {
            const ssize_t n = write(out_fd_, data + written, len - written);
            if (n < 0) {
                if (errno == EINTR) continue;
                char buf[512];
                std::snprintf(buf, sizeof(buf), "Write failed for %s (errno=%d)",
                              current_rel_.c_str(), errno);
                set_extract_error(buf);
                return -7;
            }
            written += static_cast<size_t>(n);
        }
        bytes_done_ += static_cast<int64_t>(len);
        return 0;
    }

    int finish_entry() noexcept {
        if (meta_kind_ != MetaKind::NONE) {
            if (meta_kind_ == MetaKind::PAX_LOCAL) {
                parse_pax_records(meta_buf_, pax_local_);
            } else if (meta_kind_ == MetaKind::PAX_GLOBAL) {
                parse_pax_records(meta_buf_, pax_global_);
            } else if (meta_kind_ == MetaKind::GNU_LONGNAME) {
                while (!meta_buf_.empty() && meta_buf_.back() == '\0') meta_buf_.pop_back();
                gnu_longname_ = meta_buf_;
            } else if (meta_kind_ == MetaKind::GNU_LONGLINK) {
                while (!meta_buf_.empty() && meta_buf_.back() == '\0') meta_buf_.pop_back();
                gnu_longlink_ = meta_buf_;
            }
            meta_buf_.clear();
            meta_kind_ = MetaKind::NONE;
            return 0;
        }

        if (out_fd_ >= 0) {
            close_out_fd();
            ++files_done_;
            emit_progress(current_rel_.c_str());
        }
        return 0;
    }

    std::string dest_base_;
    ForgeExtractProgressCb progress_cb_;
    void* user_data_;
    std::chrono::steady_clock::time_point last_emit_;

    State state_ = State::HEADER;
    MetaKind meta_kind_ = MetaKind::NONE;
    uint8_t hdr_buf_[kTarBlockSize] = {};
    size_t hdr_fill_ = 0u;
    int zero_blocks_ = 0;
    bool eof_reached_ = false;
    uint64_t data_remaining_ = 0u;
    size_t pad_remaining_ = 0u;

    int out_fd_ = -1;
    mode_t current_mode_ = 0u;
    std::string current_rel_;
    std::string meta_buf_;
    std::string gnu_longname_;
    std::string gnu_longlink_;
    PaxOverrides pax_local_;
    PaxOverrides pax_global_;
    std::vector<DeferredChmod> deferred_dirs_;

    int64_t files_done_ = 0;
    int64_t bytes_done_ = 0;
    int64_t skipped_devices_ = 0;
};

#endif // FORGE_HAS_LZMA

} // namespace

extern "C" const char* forge_extract_last_error(void) {
    return g_last_extract_error;
}

extern "C" int forge_extract_tar_xz(const char* archive_path,
                                    const char* dest_dir,
                                    ForgeExtractProgressCb progress_cb,
                                    void* user_data) {
    set_extract_error("");

    if (archive_path == nullptr || archive_path[0] == '\0' ||
        dest_dir == nullptr || dest_dir[0] == '\0') {
        set_extract_error("Invalid archive_path or dest_dir");
        return -1;
    }

#if defined(FORGE_HAS_LZMA)
    std::string dest_base(dest_dir);
    while (dest_base.size() > 1u && dest_base.back() == '/') {
        dest_base.pop_back();
    }
    if (!make_dirs(dest_base, 0755u)) {
        char buf[384];
        std::snprintf(buf, sizeof(buf), "Failed to create destination directory: %s (errno=%d)",
                      dest_base.c_str(), errno);
        set_extract_error(buf);
        return -1;
    }

    const int in_fd = open(archive_path, O_RDONLY);
    if (in_fd < 0) {
        char buf[384];
        std::snprintf(buf, sizeof(buf), "Failed to open archive %s (errno=%d)", archive_path, errno);
        set_extract_error(buf);
        return -2;
    }

    struct stat st{};
    if (fstat(in_fd, &st) != 0 || st.st_size <= 0) {
        close(in_fd);
        set_extract_error("Archive file is empty or unreadable");
        return -2;
    }

    const size_t file_size = static_cast<size_t>(st.st_size);
    void* mapped = mmap(nullptr, file_size, PROT_READ, MAP_PRIVATE, in_fd, 0);
    const bool use_mmap = (mapped != MAP_FAILED);
    if (use_mmap) {
        (void)madvise(mapped, file_size, MADV_SEQUENTIAL);
    }

    lzma_stream strm = LZMA_STREAM_INIT;
    const lzma_ret init_ret = lzma_stream_decoder(&strm, UINT64_MAX, 0u);
    if (init_ret != LZMA_OK) {
        if (use_mmap) munmap(mapped, file_size);
        close(in_fd);
        char buf[128];
        std::snprintf(buf, sizeof(buf), "lzma_stream_decoder init failed (%d)", static_cast<int>(init_ret));
        set_extract_error(buf);
        return -2;
    }

    std::vector<uint8_t> out_buf(kOutChunkSize);
    std::vector<uint8_t> read_buf;
    if (!use_mmap) {
        read_buf.resize(kOutChunkSize);
    }

    StreamingTarExtractor extractor(dest_base, progress_cb, user_data);
    int rc = 0;
    size_t mmap_offset = 0u;
    bool input_eof = false;

    while (true) {
        if (strm.avail_in == 0u && !input_eof) {
            if (use_mmap) {
                const size_t rem = file_size - mmap_offset;
                if (rem == 0u) {
                    input_eof = true;
                } else {
                    const size_t chunk = (rem < kOutChunkSize) ? rem : kOutChunkSize;
                    strm.next_in = static_cast<const uint8_t*>(mapped) + mmap_offset;
                    strm.avail_in = chunk;
                    mmap_offset += chunk;
                }
            } else {
                const ssize_t n = read(in_fd, read_buf.data(), read_buf.size());
                if (n < 0) {
                    if (errno == EINTR) continue;
                    char buf[128];
                    std::snprintf(buf, sizeof(buf), "Archive read error (errno=%d)", errno);
                    set_extract_error(buf);
                    rc = -3;
                    break;
                }
                if (n == 0) {
                    input_eof = true;
                } else {
                    strm.next_in = read_buf.data();
                    strm.avail_in = static_cast<size_t>(n);
                }
            }
        }

        strm.next_out = out_buf.data();
        strm.avail_out = out_buf.size();

        const lzma_action action = input_eof ? LZMA_FINISH : LZMA_RUN;
        const lzma_ret lret = lzma_code(&strm, action);
        const size_t produced = out_buf.size() - strm.avail_out;

        if (produced > 0u) {
            rc = extractor.feed(out_buf.data(), produced);
            if (rc != 0) break;
        }

        if (lret == LZMA_STREAM_END) {
            break;
        }
        if (lret != LZMA_OK) {
            char buf[160];
            std::snprintf(buf, sizeof(buf), "XZ decompression failed (lzma_ret=%d)", static_cast<int>(lret));
            set_extract_error(buf);
            rc = -3;
            break;
        }
    }

    if (rc == 0) {
        rc = extractor.finalize();
    }

    lzma_end(&strm);
    if (use_mmap) {
        munmap(mapped, file_size);
    }
    close(in_fd);
    return rc;
#else
    (void)progress_cb;
    (void)user_data;
    set_extract_error("liblzma not linked in this build (enable FORGE_ENABLE_LZMA=ON)");
    return -10;
#endif
}
