# Iridium Forge

Offline-first polyglot transpiler, binary inspection workbench, and direct-to-silicon ARM64 NEON compiler targeted for Snapdragon 888+ (`arm64-v8a`, 12 GB LPDDR5, UFS 3.1).

## Architecture

```text
+-------------------------------------------------------------------+
|  Android Shell (Jetpack Compose · OLED Black + Electric Cyan)     |
|  [Forge]  [Chat]  [Browser]  [Knowledge]  [Terminal]  [System]    |
|  Top Bar Import v  (SAF File / Folder / APK / Photo / Docs)       |
+------------------------------+------------------------------------+
                               |  zero-copy ParcelFileDescriptor
                               v
+-------------------------------------------------------------------+
|  Kotlin Core + JNI Bridge (IridiumNativeBridge.kt)                |
|  - ZeroCopyInspector     (FileChannel.map magic/hash inspector)   |
|  - IridiumCompilerEngine (6-gate verifier, .ir -> 16B .irx/.irb)  |
|  - KeystoreVaultManager  (AES-256-GCM blind @sec:<alias> vault)   |
|  - AiRouterClient        (HTTPS SSE streaming + offline RAG)      |
|  - AdBlockEngine         (WebView interceptor + AgentShield)      |
|  - VoiceEngineController (4-profile TTS prosody + duplex STT)     |
|  - KaliProotManager      (rootfs/kali-arm64 bootstrap & shell)    |
|  - SkyDiveAccessibility  (user-enabled UI node-tree inspector)    |
+------------------------------+------------------------------------+
                               |  extern "C" / libiridium_forge.so
                               v
+-------------------------------------------------------------------+
|  native-core/ (C++20 -fno-exceptions -fno-rtti -O3 armv8.2-a+simd)|
|  - CordisRuntime         (LIFO ResourceGuard / MmapHandle)        |
|  - NeonSimhashScanner    (ARM64 veorq_u8 / vcntq_u8 Hamming)      |
|  - rust-craft            (libcraft_bridge.a clean-room probes)    |
|  - grammars/iridium.gbnf (hard grammar lock for llama.cpp)        |
+-------------------------------------------------------------------+
```

## Repository Layout

- `.github/workflows/build-iridium-forge.yml` — Automated CI pipeline building read-only vaults, `libcraft_bridge.a`, `libiridium_forge.so`, and the signed `arm64-v8a` APK.
- `CMakeLists.txt` — Root NDK r27 C++20 build configuring `-fno-exceptions -fno-rtti -O3 -march=armv8.2-a+simd` and upstream `FetchContent` options.
- `scripts/build_vaults.py` — Pre-compiles `slot1_kernel.bin`, `ecc_vault.mmap` / `.sim`, `adblock.mmap`, and `self_manual.mmap` / `.sim`.
- `rust-craft/` — Clean-room Rust static library (`libcraft_bridge.a`) probing ELF, PE, Mach-O, ZIP/APK, DEX, GGUF, UnityFS, and Godot PCK headers.
- `native-core/` — Strict C++20 runtime headers, NEON SimHash256 scanner, IRIDIUM `ForgeSsaInst` (`static_assert == 16 bytes`), and JNI bridge.
- `app/src/main/assets/kali_bootstrap.sh` — Rootless Kali Linux ARM64 `proot` staging and launcher script.
- `app/src/main/java/com/arrbisto/iridiumforge/` — Full Jetpack Compose application, Room persistence, DataStore preferences, and core engines.

## IRIDIUM Quick Reference

- **Artifacts:** `.ir` (Polish SSA) -> `.irx` (packed 16-byte `SsaInst`) -> `.irb` (ARM64 NEON words)
- **Sigils:** `%` scalar (`f/d/i/u/b`), `#` 128-bit NEON (`f/d/i/h/b`), `@` aligned `:noalias` pointer
- **6-Gate Pipeline:**
  1. Sigil Types (`ERR_SIGIL_TYPE_MISMATCH`)
  2. Grammar Lock (`iridium.gbnf`)
  3. Bounds, Alias & Alignment (`ERR_UNPROVEN_BOUNDS`, `ERR_ALIAS_VIOLATION`, `ERR_ALIGN_FAULT`)
  4. SI Units & MPFR Drift (`ERR_UNIT_MISMATCH`, `ERR_PRECISION_DRIFT`)
  5. ARM64 Emit (`.irx` + `.irb`)
  6. Parity Check (`ERR_UNICORN_TRAP`)

## Pre-Compiling Read-Only Vaults

```bash
python3 scripts/build_vaults.py --out app/src/main/assets/vaults
```

## Cross-Compiling Native Core (`arm64-v8a`)

```bash
cd rust-craft && cargo build --release --target aarch64-linux-android && cd ..
cmake -B build-android-arm64 -S . -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-24 \
  -DCMAKE_BUILD_TYPE=Release \
  -DFORGE_FETCH_UPSTREAM=ON \
  -DCRAFT_BRIDGE_LIB="$PWD/rust-craft/target/aarch64-linux-android/release/libcraft_bridge.a"
cmake --build build-android-arm64 --parallel
```

## Building the Android App

```bash
./gradlew :app:assembleDebug
```
