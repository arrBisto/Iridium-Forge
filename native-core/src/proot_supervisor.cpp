#include "forge/forge_c.h"

#include <sys/stat.h>

extern "C" int forge_proot_status(const char* rootfs_path) {
    if (rootfs_path == nullptr) {
        return -1;
    }
    struct stat st{};
    if (stat(rootfs_path, &st) == 0 && S_ISDIR(st.st_mode)) {
        return 1;
    }
    return 0;
}
