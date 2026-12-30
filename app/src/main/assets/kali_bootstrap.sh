#!/usr/bin/env sh
# Iridium Forge — Kali Linux ARM64 proot rootfs & verifier daemon bootstrap
set -eu

FILES_DIR="${1:-$PWD}"
ROOTFS_DIR="$FILES_DIR/rootfs/kali-arm64"
SHARED_DIR="$FILES_DIR/shared/apocrypha_workspace"
CACHE_DIR="$FILES_DIR/cache"
VERIFIER_SOCK="$SHARED_DIR/apocrypha_verifier.sock"

mkdir -p "$ROOTFS_DIR" "$SHARED_DIR" "$CACHE_DIR"

echo "[forge-proot] Target rootfs: $ROOTFS_DIR"
echo "[forge-proot] Shared workspace: $SHARED_DIR"

if [ ! -f "$ROOTFS_DIR/bin/bash" ]; then
    echo "[forge-proot] Kali ARM64 rootfs not installed yet."
    echo "[forge-proot] Ready for resumable download with SHA-256 verification."
    echo "[forge-proot] Required packages: radare2 rizin apktool jadx libsymengine-dev"
    echo "[forge-proot]                    libcapstone-dev libunicorn-dev libmpfr-dev"
    echo "[forge-proot]                    libz3-dev python3-sympy python3-z3"
    exit 0
fi

echo "[forge-proot] Launching rootless proot environment..."
exec proot \
    --link2symlink \
    -0 \
    -r "$ROOTFS_DIR" \
    -b /dev \
    -b /proc \
    -b /sys \
    -b "$SHARED_DIR:/shared/apocrypha_workspace" \
    -w /root \
    /usr/bin/env -i \
    HOME=/root \
    PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    TERM=xterm-256color \
    APOCRYPHA_SOCK="$VERIFIER_SOCK" \
    /bin/bash --login
