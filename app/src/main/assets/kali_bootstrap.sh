#!/usr/bin/env sh
# Iridium Forge — Kali Linux ARM64 full rootfs (~1.5 GB) proot & apocrypha-verifierd bootstrap
set -eu

FILES_DIR="${1:-$PWD}"
ACTION="${2:-launch}"

KALI_BASE_URL="https://kali.download/nethunter-images/current/rootfs"
KALI_PRIMARY_ARCHIVE="kali-nethunter-rootfs-full-arm64.tar.xz"
KALI_LEGACY_ARCHIVE="kalifs-arm64-full.tar.xz"
KALI_SUMS_NAME="SHA256SUMS"

ROOTFS_DIR="$FILES_DIR/rootfs/kali-arm64"
SHARED_DIR="$FILES_DIR/shared/apocrypha_workspace"
CACHE_DIR="$FILES_DIR/cache/kali"
PROOT_TMP_DIR="$FILES_DIR/../cache/proot_tmp"
VERIFIER_SOCK="$SHARED_DIR/apocrypha_verifier.sock"
VERIFIER_MARKER="$ROOTFS_DIR/root/.apocrypha_verifier_ready"
PROVISION_SCRIPT="$ROOTFS_DIR/root/provision_apocrypha_verifier.sh"

VERIFIER_PACKAGES="libsymengine-dev libcapstone-dev libunicorn-dev libmpfr-dev libz3-dev python3-sympy python3-z3 radare2 rizin apktool jadx"

mkdir -p "$ROOTFS_DIR" "$SHARED_DIR" "$CACHE_DIR" "$PROOT_TMP_DIR" "$ROOTFS_DIR/shared/apocrypha_workspace"

is_rootfs_ready() {
    [ -f "$ROOTFS_DIR/.extracted_ok" ] || [ -f "$ROOTFS_DIR/bin/bash" ]
}

resolve_proot() {
    if [ -x "$FILES_DIR/bin/proot" ]; then
        printf '%s' "$FILES_DIR/bin/proot"
        return 0
    fi
    if command -v proot >/dev/null 2>&1; then
        command -v proot
        return 0
    fi
    if [ -x "/data/data/com.termux/files/usr/bin/proot" ]; then
        printf '%s' "/data/data/com.termux/files/usr/bin/proot"
        return 0
    fi
    return 1
}

write_provision_script() {
    mkdir -p "$ROOTFS_DIR/root"
    cat > "$PROVISION_SCRIPT" <<'EOF'
#!/usr/bin/env sh
set -eu
export DEBIAN_FRONTEND=noninteractive
echo "[apocrypha-verifierd] Updating Kali apt index..."
apt-get update -y
echo "[apocrypha-verifierd] Installing symbolic & reverse-engineering dependencies..."
apt-get install -y --no-install-recommends \
    libsymengine-dev \
    libcapstone-dev \
    libunicorn-dev \
    libmpfr-dev \
    libz3-dev \
    python3-sympy \
    python3-z3 \
    radare2 \
    rizin \
    apktool \
    jadx
touch /root/.apocrypha_verifier_ready
echo "[apocrypha-verifierd] Provisioning complete."
EOF
    chmod +x "$PROVISION_SCRIPT"
}

find_archive() {
    if [ -f "$CACHE_DIR/$KALI_PRIMARY_ARCHIVE" ]; then
        printf '%s' "$CACHE_DIR/$KALI_PRIMARY_ARCHIVE"
        return 0
    fi
    if [ -f "$CACHE_DIR/$KALI_LEGACY_ARCHIVE" ]; then
        printf '%s' "$CACHE_DIR/$KALI_LEGACY_ARCHIVE"
        return 0
    fi
    return 1
}

download_resumable() {
    URL="$1"
    OUT="$2"
    if command -v curl >/dev/null 2>&1; then
        curl -fSL -C - --retry 5 --retry-delay 3 -o "$OUT" "$URL"
    elif command -v wget >/dev/null 2>&1; then
        wget -c -O "$OUT" "$URL"
    else
        echo "[forge-proot] Neither curl nor wget available in this shell; use the Onboarding Wizard downloader."
        return 1
    fi
}

verify_sha256() {
    ARCHIVE_FILE="$1"
    SUMS_FILE="$2"
    BASE_NAME="$(basename "$ARCHIVE_FILE")"
    if ! command -v sha256sum >/dev/null 2>&1; then
        echo "[forge-proot] sha256sum not found in this shell."
        return 1
    fi
    EXPECTED="$(awk -v f="$BASE_NAME" '$2 == f || $2 == "*"f { print $1; exit }' "$SUMS_FILE")"
    if [ -z "$EXPECTED" ]; then
        echo "[forge-proot] No SHA-256 entry found for $BASE_NAME in $SUMS_FILE"
        return 1
    fi
    ACTUAL="$(sha256sum "$ARCHIVE_FILE" | awk '{ print $1 }')"
    if [ "$EXPECTED" != "$ACTUAL" ]; then
        echo "[forge-proot] SHA-256 mismatch for $BASE_NAME!"
        echo "[forge-proot]   expected: $EXPECTED"
        echo "[forge-proot]   actual:   $ACTUAL"
        return 1
    fi
    echo "$ACTUAL  $BASE_NAME" > "$CACHE_DIR/verified.sha256"
    echo "[forge-proot] SHA-256 verified: $ACTUAL"
}

extract_archive() {
    ARCHIVE_FILE="$1"
    if ! command -v tar >/dev/null 2>&1; then
        echo "[forge-proot] tar binary unavailable in this shell — use native liblzma via Run Bootstrap."
        return 1
    fi
    if ! command -v xz >/dev/null 2>&1; then
        echo "[forge-proot] External 'xz' binary not installed; Iridium Forge extracts .tar.xz via native liblzma (libiridium_forge.so)."
        return 1
    fi
    echo "[forge-proot] Extracting $ARCHIVE_FILE into $ROOTFS_DIR..."
    FIRST_ENTRY="$(tar -tJf "$ARCHIVE_FILE" | head -n 1 || true)"
    case "$FIRST_ENTRY" in
        kali-arm64/*|./kali-arm64/*|kali-arm64|./kali-arm64)
            tar -xJf "$ARCHIVE_FILE" -C "$ROOTFS_DIR" --strip-components=1
            ;;
        *)
            tar -xJf "$ARCHIVE_FILE" -C "$ROOTFS_DIR"
            ;;
    esac
    write_provision_script
    echo "[forge-proot] Extraction complete."
}

run_provision() {
    write_provision_script
    if [ ! -f "$ROOTFS_DIR/bin/bash" ]; then
        echo "[forge-proot] Rootfs not extracted yet — staged $PROVISION_SCRIPT."
        return 0
    fi
    PROOT_BIN=""
    if ! PROOT_BIN="$(resolve_proot)"; then
        echo "[forge-proot] proot binary not found; staged $PROVISION_SCRIPT for first login."
        return 0
    fi
    echo "[forge-proot] Provisioning apocrypha-verifierd packages inside Kali proot..."
    PROOT_TMP_DIR="$PROOT_TMP_DIR" "$PROOT_BIN" \
        --link2symlink \
        -0 \
        -r "$ROOTFS_DIR" \
        -b /dev \
        -b /proc \
        -b /sys \
        -b /sdcard \
        -b "$SHARED_DIR:/shared/apocrypha_workspace" \
        -w /root \
        /usr/bin/env -i \
        HOME=/root \
        PATH=/usr/local/sbin:/usr/local/bin:/bin:/usr/bin:/sbin:/usr/sbin \
        /bin/sh /root/provision_apocrypha_verifier.sh
}

case "$ACTION" in
    status)
        echo "[forge-proot] Rootfs dir: $ROOTFS_DIR"
        echo "[forge-proot] Shared workspace: $SHARED_DIR"
        echo "[forge-proot] Verifier socket: $VERIFIER_SOCK"
        if is_rootfs_ready; then
            echo "[forge-proot] Rootfs state: INSTALLED (.extracted_ok)"
        else
            echo "[forge-proot] Rootfs state: NOT INSTALLED"
        fi
        if [ -f "$VERIFIER_MARKER" ]; then
            echo "[forge-proot] apocrypha-verifierd: PROVISIONED"
        else
            echo "[forge-proot] apocrypha-verifierd: PENDING"
        fi
        echo "[forge-proot] Packages: $VERIFIER_PACKAGES"
        ;;

    install)
        if is_rootfs_ready; then
            echo "[forge-proot] Kali ARM64 rootfs already extracted (.extracted_ok) — skipping download."
            run_provision
            exit 0
        fi
        echo "[forge-proot] Installing official full Kali ARM64 rootfs (~1.5 GB)..."
        SUMS_FILE="$CACHE_DIR/$KALI_SUMS_NAME"
        download_resumable "$KALI_BASE_URL/$KALI_SUMS_NAME" "$SUMS_FILE"

        TARGET_ARCHIVE="$CACHE_DIR/$KALI_PRIMARY_ARCHIVE"
        if ! grep -q "$KALI_PRIMARY_ARCHIVE" "$SUMS_FILE"; then
            TARGET_ARCHIVE="$CACHE_DIR/$KALI_LEGACY_ARCHIVE"
        fi
        ARCHIVE_NAME="$(basename "$TARGET_ARCHIVE")"

        if [ ! -f "$TARGET_ARCHIVE" ]; then
            download_resumable "$KALI_BASE_URL/$ARCHIVE_NAME" "$TARGET_ARCHIVE.part"
            mv "$TARGET_ARCHIVE.part" "$TARGET_ARCHIVE"
        fi

        verify_sha256 "$TARGET_ARCHIVE" "$SUMS_FILE"
        extract_archive "$TARGET_ARCHIVE"
        rm -f "$TARGET_ARCHIVE"
        run_provision
        ;;

    extract)
        if ARCHIVE_FILE="$(find_archive)"; then
            extract_archive "$ARCHIVE_FILE"
        else
            echo "[forge-proot] No downloaded Kali ARM64 rootfs archive found in $CACHE_DIR"
            exit 1
        fi
        ;;

    provision)
        run_provision
        ;;

    launch|*)
        write_provision_script
        echo "[forge-proot] Target rootfs: $ROOTFS_DIR"
        echo "[forge-proot] Shared workspace: $SHARED_DIR"

        if ! is_rootfs_ready; then
            echo "[forge-proot] Kali ARM64 full rootfs (~1.5 GB) not installed yet."
            echo "[forge-proot] Use the Onboarding Wizard or run: forge-bootstrap install"
            echo "[forge-proot] Source: $KALI_BASE_URL/$KALI_PRIMARY_ARCHIVE"
            echo "[forge-proot] Fallback: $KALI_LEGACY_ARCHIVE"
            echo "[forge-proot] Required packages: $VERIFIER_PACKAGES"
            exit 0
        fi

        PROOT_BIN=""
        if ! PROOT_BIN="$(resolve_proot)"; then
            echo "[forge-proot] Rootfs present, waiting for arm64 proot binary in $FILES_DIR/bin/proot or PATH."
            exit 1
        fi

        echo "[forge-proot] Launching rootless proot environment..."
        export PROOT_TMP_DIR
        exec "$PROOT_BIN" \
            --link2symlink \
            -0 \
            -r "$ROOTFS_DIR" \
            -b /dev \
            -b /proc \
            -b /sys \
            -b /sdcard \
            -b "$SHARED_DIR:/shared/apocrypha_workspace" \
            -w /root \
            /usr/bin/env -i \
            HOME=/root \
            PATH=/usr/local/sbin:/usr/local/bin:/bin:/usr/bin:/sbin:/usr/sbin \
            TERM=xterm-256color \
            APOCRYPHA_SOCK="$VERIFIER_SOCK" \
            /bin/bash --login
        ;;
esac
