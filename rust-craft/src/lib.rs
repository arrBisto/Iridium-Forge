use std::ffi::CStr;
use std::os::raw::{c_char, c_int};
use std::slice;

#[repr(C)]
pub struct CraftProbeResult {
    pub format_code: u32,
    pub arch_code: u32,
    pub bit_width: u32,
    pub section_count: u32,
    pub has_symbols: u32,
    pub flags: u32,
}

pub const FORMAT_UNKNOWN: u32 = 0;
pub const FORMAT_ELF: u32 = 1;
pub const FORMAT_PE: u32 = 2;
pub const FORMAT_MACHO: u32 = 3;
pub const FORMAT_ZIP_APK: u32 = 4;
pub const FORMAT_DEX: u32 = 5;
pub const FORMAT_GGUF: u32 = 6;
pub const FORMAT_UNITY_FS: u32 = 7;
pub const FORMAT_GODOT_PCK: u32 = 8;

pub const ARCH_UNKNOWN: u32 = 0;
pub const ARCH_ARM64: u32 = 1;
pub const ARCH_X86_64: u32 = 2;
pub const ARCH_ARM32: u32 = 3;
pub const ARCH_WASM: u32 = 4;

fn inspect_bytes(data: &[u8]) -> CraftProbeResult {
    let mut out = CraftProbeResult {
        format_code: FORMAT_UNKNOWN,
        arch_code: ARCH_UNKNOWN,
        bit_width: 0,
        section_count: 0,
        has_symbols: 0,
        flags: 0,
    };

    if data.len() < 4 {
        return out;
    }

    if data.starts_with(b"\x7fELF") {
        out.format_code = FORMAT_ELF;
        if data.len() >= 20 {
            out.bit_width = if data[4] == 2 { 64 } else { 32 };
            let machine = u16::from_le_bytes([data[18], data[19]]);
            out.arch_code = match machine {
                0xB7 => ARCH_ARM64,
                0x3E => ARCH_X86_64,
                0x28 => ARCH_ARM32,
                _ => ARCH_UNKNOWN,
            };
        }
        return out;
    }

    if data.starts_with(b"MZ") {
        out.format_code = FORMAT_PE;
        out.bit_width = 64;
        return out;
    }

    if data.starts_with(&[0xCF, 0xFA, 0xED, 0xFE]) || data.starts_with(&[0xFE, 0xED, 0xFA, 0xCF]) {
        out.format_code = FORMAT_MACHO;
        out.bit_width = 64;
        return out;
    }

    if data.starts_with(b"PK\x03\x04") {
        out.format_code = FORMAT_ZIP_APK;
        return out;
    }

    if data.starts_with(b"dex\n") {
        out.format_code = FORMAT_DEX;
        out.bit_width = 32;
        return out;
    }

    if data.starts_with(b"GGUF") {
        out.format_code = FORMAT_GGUF;
        if data.len() >= 24 {
            let tensors = u64::from_le_bytes([
                data[8], data[9], data[10], data[11], data[12], data[13], data[14], data[15],
            ]);
            out.section_count = tensors.min(u32::MAX as u64) as u32;
        }
        return out;
    }

    if data.starts_with(b"UnityFS") {
        out.format_code = FORMAT_UNITY_FS;
        return out;
    }

    if data.starts_with(b"GDPC") {
        out.format_code = FORMAT_GODOT_PCK;
        return out;
    }

    out
}

#[no_mangle]
pub unsafe extern "C" fn craft_probe_buffer(
    ptr: *const u8,
    len: usize,
    out_result: *mut CraftProbeResult,
) -> c_int {
    if ptr.is_null() || out_result.is_null() {
        return -1;
    }
    let slice = slice::from_raw_parts(ptr, len);
    *out_result = inspect_bytes(slice);
    0
}

#[no_mangle]
pub unsafe extern "C" fn craft_verify_parity_stage(stage_name: *const c_char) -> c_int {
    if stage_name.is_null() {
        return -1;
    }
    let Ok(name) = CStr::from_ptr(stage_name).to_str() else {
        return -2;
    };
    match name {
        "Study" => 1,
        "Build" => 2,
        "Check" => 3,
        "Ready" => 4,
        _ => 0,
    }
}
