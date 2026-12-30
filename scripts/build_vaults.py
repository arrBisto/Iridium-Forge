#!/usr/bin/env python3
"""Pre-compiles read-only memory-mapped vaults for Iridium Forge."""

import argparse
import hashlib
import json
import os
import struct
from pathlib import Path

MAGIC_VAULT = b"IRFV"
VERSION = 1

IRIDIUM_KERNEL_SPEC = """\
; IRIDIUM SLOT_1_KERNEL — ARM64 NEON Direct-to-Silicon SSA
; Artifacts: .ir (Polish SSA) -> .irx (16B SsaInst) -> .irb (W^X memfd)
; Sigils: % scalar (f/d/i/u/b) | # NEON 128-bit (f/d/i/h/b) | @ :noalias ptr
; Page 0 Global Register: x28 (p0_ld / p0_st 1-cycle access)
; Directives: @stream @fuse @tile 32KB @unroll N @mat4 @det @bridge mmap
; Memory: vload vstore load store p0_ld p0_st bfx bfi prefetch
; Vector: vadd vsub vmul vdiv vfma vdiv~ vrsqrt~ vsqrt vsplat vmin vmax vdot vhsum
; Control: add sub mul shl shr and or xor cmp_lt cmp_eq sel loop call_ir call_host
; Gates: G1 Sigils | G2 GBNF | G3 Bounds/Alias/Align | G4 Units/MPFR | G5 Emit | G6 Parity
"""

DEFAULT_ADBLOCK_HOSTS = [
    "doubleclick.net",
    "googlesyndication.com",
    "googleadservices.com",
    "google-analytics.com",
    "googletagmanager.com",
    "adnxs.com",
    "adsrvr.org",
    "facebook.net",
    "scorecardresearch.com",
    "taboola.com",
    "outbrain.com",
    "criteo.com",
    "coinhive.com",
    "cryptoloot.pro",
    "minero.cc",
    "hotjar.com",
    "mixpanel.com",
    "segment.io",
    "pubmatic.com",
    "rubiconproject.com",
]

ECC_RULES = [
    ("rule.no_exceptions", "Core C++20 compiles with -fno-exceptions -fno-rtti and concrete spans."),
    ("rule.zero_copy", "Pass dup()'d ParcelFileDescriptor FDs into SparseMmapArena; never JVM ByteArray."),
    ("rule.lifo_teardown", "Every Cordis fiber releases mmap/model handles via LIFO ResourceGuard."),
    ("rule.blind_vault", "Expose secrets only as @sec:<alias> handles; never inject raw secret bytes."),
    ("rule.agentshield", "Sanitize scraped HTML and remote text for prompt-injection markers before RAG."),
    ("rule.branchless_simd", "Replace inner-loop branches with cmp_lt/cmp_eq + sel (ARM64 BSL)."),
]

SELF_MANUAL_ENTRIES = [
    ("route.forge", "Forge: inspect binaries via mmap, edit .ir kernels, pass 6 gates, export."),
    ("route.chat", "Chat: co-pilot with + attachments, push-to-talk STT, duplex barge-in TTS."),
    ("route.browser", "Browser: adblock.mmap interceptor, Distill to RAG, GitHub push pill."),
    ("route.knowledge", "Knowledge: online research, RAG partitions, snippet vault, Hippocampus."),
    ("route.terminal", "Terminal: rootless Kali proot shell with r2, jadx, Unicorn, Z3 shortcuts."),
    ("route.system", "System & Vault: blind Keystore vault, model router, Kokoro voices, Page 0."),
    ("err.ERR_SIGIL_TYPE_MISMATCH", "Gate 1: Mixed incompatible sigils (e.g. % scalar passed to vadd)."),
    ("err.ERR_UNPROVEN_BOUNDS", "Gate 3: Loop stride or index exceeds :len proof on @ pointer."),
    ("err.ERR_ALIAS_VIOLATION", "Gate 3: Overlapping mutable @ :noalias buffers detected."),
    ("err.ERR_ALIGN_FAULT", "Gate 3: Vector load/store offset violates 16-byte alignment."),
    ("err.ERR_UNIT_MISMATCH", "Gate 4: Added or compared incompatible SI unit dimensions."),
    ("err.ERR_PRECISION_DRIFT", "Gate 4: f32 fast-math exceeded 256-bit MPFR threshold; promote to f64."),
    ("err.ERR_UNICORN_TRAP", "Gate 5/6: Emulated instruction trap or 10,000-instruction bound hit."),
]


def simhash256(text: str) -> bytes:
    """Deterministic 256-bit SimHash compatible with NEON Hamming scan."""
    accum = [0] * 256
    tokens = text.lower().split()
    for tok in tokens:
        digest = hashlib.sha256(tok.encode("utf-8")).digest()
        for bit in range(256):
            byte_val = digest[bit >> 3]
            if (byte_val >> (bit & 7)) & 1:
                accum[bit] += 1
            else:
                accum[bit] -= 1
    out = bytearray(32)
    for bit in range(256):
        if accum[bit] >= 0:
            out[bit >> 3] |= 1 << (bit & 7)
    return bytes(out)


def write_mmap_vault(path: Path, sim_path: Path | None, entries: list[tuple[str, str]]) -> None:
    """Packs key-value entries into a flat aligned vault binary + optional 32B .sim table."""
    payload = bytearray()
    index = []
    sim_buf = bytearray()
    for key, val in entries:
        kb = key.encode("utf-8")
        vb = val.encode("utf-8")
        offset = len(payload)
        payload.extend(kb + b"\x00" + vb + b"\n")
        index.append((offset, len(kb), len(vb)))
        if sim_path is not None:
            sim_buf.extend(simhash256(f"{key} {val}"))

    header = struct.pack("<4sIII", MAGIC_VAULT, VERSION, len(entries), len(payload))
    with path.open("wb") as f:
        f.write(header)
        for off, kl, vl in index:
            f.write(struct.pack("<III", off, kl, vl))
        f.write(payload)

    if sim_path is not None:
        sim_path.write_bytes(sim_buf)


def main() -> None:
    parser = argparse.ArgumentParser(description="Build read-only Iridium Forge mmap vaults")
    parser.add_argument("--out", required=True, help="Output directory for vault binaries")
    args = parser.parse_args()

    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    # 1. SLOT_1_KERNEL snapshot header + spec text
    (out_dir / "slot1_kernel.bin").write_bytes(
        struct.pack("<4sII", b"IRK1", VERSION, len(IRIDIUM_KERNEL_SPEC.encode("utf-8")))
        + IRIDIUM_KERNEL_SPEC.encode("utf-8")
    )

    # 2. ECC rules/skills vault + 32B SimHash256 table
    write_mmap_vault(out_dir / "ecc_vault.mmap", out_dir / "ecc_vault.sim", ECC_RULES)

    # 3. Ad/tracker blocklist mmap binary
    block_entries = [(host, "BLOCK") for host in sorted(DEFAULT_ADBLOCK_HOSTS)]
    write_mmap_vault(out_dir / "adblock.mmap", None, block_entries)

    # 4. Self-manual vault for routes, plugins, and 6-gate error codes
    write_mmap_vault(out_dir / "self_manual.mmap", out_dir / "self_manual.sim", SELF_MANUAL_ENTRIES)

    manifest = {
        "version": VERSION,
        "files": sorted(f for f in os.listdir(out_dir) if f != "manifest.json"),
    }
    (out_dir / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Compiled {len(manifest['files'])} vault artifacts into {out_dir}")


if __name__ == "__main__":
    main()
