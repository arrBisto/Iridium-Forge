#include "forge/forge_c.h"

#include <cstdio>
#include <sys/stat.h>

extern "C" int forge_proot_status(const char* rootfs_path) {
    if (rootfs_path == nullptr || rootfs_path[0] == '\0') {
        return -1;
    }

    struct stat st{};
    if (stat(rootfs_path, &st) != 0 || !S_ISDIR(st.st_mode)) {
        return 0;
    }

    char path_buf[512];
    int bash_len = std::snprintf(path_buf, sizeof(path_buf), "%s/bin/bash", rootfs_path);
    if (bash_len <= 0 || static_cast<size_t>(bash_len) >= sizeof(path_buf)) {
        return 1;
    }
    if (stat(path_buf, &st) != 0 || !S_ISREG(st.st_mode)) {
        return 1;
    }

    int ready_len = std::snprintf(path_buf, sizeof(path_buf), "%s/root/.apocrypha_verifier_ready", rootfs_path);
    if (ready_len > 0 && static_cast<size_t>(ready_len) < sizeof(path_buf) &&
        stat(path_buf, &st) == 0 && S_ISREG(st.st_mode)) {
        return 3;
    }

    return 2;
}
