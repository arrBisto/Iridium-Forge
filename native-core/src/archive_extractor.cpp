#include "forge/forge_c.h"

#include <chrono>
#include <cerrno>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <sys/stat.h>

#if defined(__ANDROID__)
#include <android/log.h>
#define FORGE_ARCHIVE_TAG "IridiumArchive"
#endif

#if defined(FORGE_HAS_LIBARCHIVE)
#include <archive.h>
#include <archive_entry.h>
#endif

namespace {

std::mutex g_extract_mutex;
char g_last_extract_error[512] = {};

void set_extract_error(const char* msg) noexcept {
    std::lock_guard<std::mutex> lock(g_extract_mutex);
    std::snprintf(g_last_extract_error, sizeof(g_last_extract_error), "%s", msg ? msg : "");
#if defined(__ANDROID__)
    if (msg != nullptr && msg[0] != '\0') {
        __android_log_print(ANDROID_LOG_ERROR, FORGE_ARCHIVE_TAG, "%s", msg);
    }
#endif
}

bool make_dirs(const std::string& path) noexcept {
    if (path.empty()) return false;
    std::string cur;
    cur.reserve(path.size());
    for (size_t i = 0; i < path.size(); ++i) {
        const char c = path[i];
        cur.push_back(c);
        if ((c == '/' && i > 0) || i + 1 == path.size()) {
            if (mkdir(cur.c_str(), 0755) != 0 && errno != EEXIST) {
                struct stat st{};
                if (stat(cur.c_str(), &st) != 0 || !S_ISDIR(st.st_mode)) {
                    return false;
                }
            }
        }
    }
    return true;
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

#if defined(FORGE_HAS_LIBARCHIVE)
    std::string dest_base(dest_dir);
    while (dest_base.size() > 1u && dest_base.back() == '/') {
        dest_base.pop_back();
    }
    if (!make_dirs(dest_base)) {
        char buf[384];
        std::snprintf(buf, sizeof(buf), "Failed to create destination directory: %s (errno=%d)",
                      dest_base.c_str(), errno);
        set_extract_error(buf);
        return -1;
    }

    struct archive* a = archive_read_new();
    struct archive* ext = archive_write_disk_new();
    if (a == nullptr || ext == nullptr) {
        if (a != nullptr) archive_read_free(a);
        if (ext != nullptr) archive_write_free(ext);
        set_extract_error("Failed to allocate libarchive handles");
        return -2;
    }

    archive_read_support_filter_xz(a);
    archive_read_support_format_tar(a);

    const int flags = ARCHIVE_EXTRACT_TIME | ARCHIVE_EXTRACT_PERM | ARCHIVE_EXTRACT_UNLINK;
    archive_write_disk_set_options(ext, flags);

    if (archive_read_open_filename(a, archive_path, 262144u) != ARCHIVE_OK) {
        char buf[512];
        std::snprintf(buf, sizeof(buf), "Failed to open .tar.xz: %s", archive_error_string(a));
        set_extract_error(buf);
        archive_read_free(a);
        archive_write_free(ext);
        return -2;
    }

    int64_t files_done = 0;
    int64_t bytes_done = 0;
    int64_t skipped_devices = 0;
    auto last_emit = std::chrono::steady_clock::now();
    std::string full_path;
    std::string link_path;
    full_path.reserve(512);
    link_path.reserve(512);

    struct archive_entry* entry = nullptr;
    int result_code = 0;

    while (true) {
        const int r = archive_read_next_header(a, &entry);
        if (r == ARCHIVE_EOF) {
            break;
        }
        if (r < ARCHIVE_WARN) {
            char buf[512];
            std::snprintf(buf, sizeof(buf), "Archive read error: %s", archive_error_string(a));
            set_extract_error(buf);
            result_code = -3;
            break;
        }

        const char* rel = normalize_rootfs_relpath(archive_entry_pathname(entry));
        if (rel[0] == '\0') {
            archive_read_data_skip(a);
            continue;
        }
        if (has_parent_traversal(rel)) {
            char buf[512];
            std::snprintf(buf, sizeof(buf), "Blocked unsafe path traversal entry: %s", rel);
            set_extract_error(buf);
            result_code = -4;
            break;
        }

        const mode_t ftype = archive_entry_filetype(entry);
        // Unprivileged Android cannot mknod /dev/* nodes; proot bind-mounts host /dev at runtime.
        if (ftype == AE_IFBLK || ftype == AE_IFCHR || ftype == AE_IFSOCK) {
            ++skipped_devices;
            archive_read_data_skip(a);
            continue;
        }

        full_path.assign(dest_base);
        full_path.push_back('/');
        full_path.append(rel);
        archive_entry_set_pathname(entry, full_path.c_str());

        const char* hardlink = archive_entry_hardlink(entry);
        if (hardlink != nullptr && hardlink[0] != '\0') {
            const char* hl_rel = normalize_rootfs_relpath(hardlink);
            if (hl_rel[0] != '\0' && !has_parent_traversal(hl_rel)) {
                link_path.assign(dest_base);
                link_path.push_back('/');
                link_path.append(hl_rel);
                archive_entry_set_hardlink(entry, link_path.c_str());
            }
        }

        const int wr = archive_write_header(ext, entry);
        if (wr < ARCHIVE_WARN) {
            char buf[512];
            std::snprintf(buf, sizeof(buf), "Write header error (%s): %s",
                          rel, archive_error_string(ext));
#if defined(__ANDROID__)
            __android_log_print(ANDROID_LOG_WARN, FORGE_ARCHIVE_TAG, "%s", buf);
#endif
            // Continue past non-fatal permission/special-node anomalies unless fatal.
            if (wr == ARCHIVE_FATAL) {
                set_extract_error(buf);
                result_code = -5;
                break;
            }
        } else if (archive_entry_size(entry) > 0) {
            const void* buff = nullptr;
            size_t size = 0u;
            la_int64_t offset = 0;
            while (true) {
                const int dr = archive_read_data_block(a, &buff, &size, &offset);
                if (dr == ARCHIVE_EOF) break;
                if (dr < ARCHIVE_WARN) {
                    char buf[512];
                    std::snprintf(buf, sizeof(buf), "Read block error (%s): %s",
                                  rel, archive_error_string(a));
                    set_extract_error(buf);
                    result_code = -6;
                    break;
                }
                const la_ssize_t dwr = archive_write_data_block(ext, buff, size, offset);
                if (dwr < ARCHIVE_OK) {
                    if (dwr == ARCHIVE_FATAL) {
                        char buf[512];
                        std::snprintf(buf, sizeof(buf), "Write block error (%s): %s",
                                      rel, archive_error_string(ext));
                        set_extract_error(buf);
                        result_code = -7;
                        break;
                    }
                } else {
                    bytes_done += static_cast<int64_t>(size);
                }
            }
            if (result_code != 0) break;
        }

        const int fr = archive_write_finish_entry(ext);
        if (fr == ARCHIVE_FATAL) {
            char buf[512];
            std::snprintf(buf, sizeof(buf), "Finish entry fatal error (%s): %s",
                          rel, archive_error_string(ext));
            set_extract_error(buf);
            result_code = -8;
            break;
        }

        ++files_done;
        if (progress_cb != nullptr) {
            const auto now = std::chrono::steady_clock::now();
            const auto elapsed_ms = std::chrono::duration_cast<std::chrono::milliseconds>(now - last_emit).count();
            if (elapsed_ms >= 200 || (files_done % 250) == 0) {
                last_emit = now;
                progress_cb(files_done, bytes_done, rel, user_data);
            }
        }
    }

    if (result_code == 0 && progress_cb != nullptr) {
        progress_cb(files_done, bytes_done, "done", user_data);
    }

#if defined(__ANDROID__)
    __android_log_print(ANDROID_LOG_INFO, FORGE_ARCHIVE_TAG,
                        "forge_extract_tar_xz finished rc=%d files=%lld bytes=%lld skipped_dev=%lld",
                        result_code,
                        static_cast<long long>(files_done),
                        static_cast<long long>(bytes_done),
                        static_cast<long long>(skipped_devices));
#endif

    archive_read_close(a);
    archive_read_free(a);
    archive_write_close(ext);
    archive_write_free(ext);
    return result_code;
#else
    (void)progress_cb;
    (void)user_data;
    set_extract_error("libarchive not linked in this build (enable FORGE_ENABLE_LIBARCHIVE=ON)");
    return -10;
#endif
}
