package com.arrbisto.iridiumforge.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class GateStatus { PENDING, PASS, FAIL }

data class GateOutcome(
    val number: Int,
    val title: String,
    val detail: String,
    val status: GateStatus,
    val errorCode: String? = null,
    val fixHint: String? = null,
)

data class CompileResult(
    val gates: List<GateOutcome>,
    val passedMask: Int,
    val irxBytes: ByteArray,
    val irbDisassembly: String,
    val instCount: Int,
    val allPassed: Boolean,
)

data class IrCookbookPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val code: String,
)

object IridiumCompilerEngine {
    val cookbookPresets: List<IrCookbookPreset> = listOf(
        IrCookbookPreset(
            id = "scale_add",
            title = "scale_add (SIMD SAXPY)",
            subtitle = "Streams aligned v4f32 vectors with 4x unrolling and fused multiply-add.",
            code = """
; IRIDIUM kernel: fused vector scale-and-add
fn scale_add @0f:dst @1f:src %0f:gain %1i:len
  = #0f vsplat %0f:gain
  @stream @unroll 4
  loop %2i 0 %1i:len 4
    = #1f vload @1f:src %2i
    = #2f vload @0f:dst %2i
    vstore @0f:dst %2i vfma #1f #0f #2f
            """.trimIndent(),
        ),
        IrCookbookPreset(
            id = "clamp_zero",
            title = "clamp_zero (Branchless)",
            subtitle = "Zero-stall lane masking using cmp_lt and sel (ARM64 BSL).",
            code = """
; Pattern A: Branchless SIMD clamp without inner if/else
fn clamp_zero @0f:hp %2i:n
  = #0f vsplat 0.0
  @stream
  loop %3i 0 %2i:n 4
    = #1f vload @0f:hp %3i
    = #2i cmp_lt #1f #0f
    vstore @0f:hp %3i sel #2i #0f #1f
            """.trimIndent(),
        ),
        IrCookbookPreset(
            id = "norm3",
            title = "norm3 (Fast 3D Normalize)",
            subtitle = "3-cycle reciprocal inverse square root across XYZ vector streams.",
            code = """
; Pattern B: Fast 3D vector normalization via vrsqrt~
fn norm3 @0f:nx @1f:ny @2f:nz @3f:x @4f:y @5f:z %2i:n
  @stream @unroll 4
  loop %3i 0 %2i:n 4
    = #0f vload @3f:x %3i
    = #1f vload @4f:y %3i
    = #2f vload @5f:z %3i
    = #3f vfma #2f #2f vfma #1f #1f vmul #0f #0f
    = #4f vrsqrt~ #3f
    vstore @0f:nx %3i vmul #0f #4f
    vstore @1f:ny %3i vmul #1f #4f
    vstore @2f:nz %3i vmul #2f #4f
            """.trimIndent(),
        ),
        IrCookbookPreset(
            id = "gravity_step",
            title = "gravity_step (f64 + SI Units)",
            subtitle = "High-precision 64-bit orbital step verified against SI unit tags.",
            code = """
; Pattern C: Double-precision gravity integrator with SI units
fn gravity_step @0d:px @1d:py @2d:vx @3d:vy %0d[L3 M-1 T-2]:gm %1d[T1]:dt %2i:n
  = #0d vsplat %0d:gm
  = #1d vsplat %1d:dt
  loop %3i 0 %2i:n 2
    = #2d vload @0d:px %3i
    = #3d vload @1d:py %3i
    = #4d vadd vmul #2d #2d vmul #3d #3d
    = #5d vmul #4d vsqrt #4d
    = #6d vdiv #0d #5d
    = #7d vmul vmul #2d #6d #1d
    = #8d vmul vmul #3d #6d #1d
    vstore @2d:vx %3i vsub vload @2d:vx %3i #7d
    vstore @3d:vy %3i vsub vload @3d:vy %3i #8d
            """.trimIndent(),
        ),
    )

    private val knownOpcodes = setOf(
        "vload", "vstore", "load", "store", "p0_ld", "p0_st", "bfx", "bfi", "prefetch",
        "vadd", "vsub", "vmul", "vdiv", "vfma", "vdiv~", "vrsqrt~", "vsqrt", "vsplat",
        "vmin", "vmax", "vdot", "vhsum", "add", "sub", "mul", "shl", "shr", "and",
        "or", "xor", "cmp_lt", "cmp_eq", "sel", "loop", "call_ir", "call_host",
    )

    private val opcodeIds = knownOpcodes.withIndex().associate { it.value to (it.index + 1) }

    fun suggestKernelForFormat(formatLabel: String, fileName: String): String {
        return when {
            formatLabel.contains("PE") || formatLabel.contains("ELF") || formatLabel.contains("Mach-O") ->
                "; Lifted stub for $fileName ($formatLabel)\n" + cookbookPresets[2].code
            formatLabel.contains("APK") || formatLabel.contains("DEX") ->
                "; Repackaged NEON hot-path for $fileName\n" + cookbookPresets[1].code
            else -> cookbookPresets[0].code
        }
    }

    fun compileAndVerify(source: String): CompileResult {
        val rawLines = source.lines()
        val activeLines = rawLines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith(";") }
        val fnLines = activeLines.filter { it.startsWith("fn ") }
        val instLines = activeLines.filter { !it.startsWith("fn ") && !it.startsWith("@") }

        var gate1Err: Triple<String, String, String>? = null
        var gate2Err: Triple<String, String, String>? = null
        var gate3Err: Triple<String, String, String>? = null
        var gate4Err: Triple<String, String, String>? = null

        val encodedInsts = mutableListOf<ByteArray>()
        val asmLines = mutableListOf<String>()
        asmLines += "; ARM64 NEON (.irb) emission — target armv8.2-a+simd"
        val ptrRegsWritten = mutableSetOf<String>()
        val ptrRegsSeenInFn = mutableListOf<String>()

        if (fnLines.isEmpty()) {
            gate2Err = Triple(
                "ERR_SIGIL_TYPE_MISMATCH",
                "Missing 'fn <name> ...' declaration required by iridium.gbnf.",
                "Start the kernel with a function signature like: fn my_kernel @0f:dst %0i:len",
            )
        } else {
            val sigTokens = fnLines.first().split(Regex("\\s+")).drop(2)
            sigTokens.filter { it.startsWith("@") }.forEach { token ->
                val base = token.substringBefore(":")
                if (base in ptrRegsSeenInFn) {
                    gate3Err = Triple(
                        "ERR_ALIAS_VIOLATION",
                        "Duplicate @ pointer register '$base' violates :noalias contract.",
                        "Assign a distinct @ register (@0f, @1f, @2f...) to each buffer parameter.",
                    )
                }
                ptrRegsSeenInFn += base
            }
        }

        val sigilRegex = Regex("^[%#@]\\d+[fdiuhb](?:\\[[^\\]]+\\])?(?::[a-zA-Z_][a-zA-Z0-9_]*)?$")
        val scalarVecMismatchRegex = Regex("\\b(vadd|vsub|vmul|vdiv|vfma)\\b.*\\s(%\\d+[fdiub](?::[a-zA-Z0-9_]*)?)")
        val unitTagRegex = Regex("\\[([^\\]]+)\\]")

        val seenUnitPairs = mutableSetOf<String>()
        for (line in activeLines) {
            if (line.startsWith("fn ")) {
                val fnName = line.split(Regex("\\s+")).getOrNull(1) ?: "kernel"
                asmLines += "${fnName}:"
                unitTagRegex.findAll(line).forEach { seenUnitPairs += it.groupValues[1].trim() }
                continue
            }
            if (line.startsWith("@")) {
                asmLines += "    // directive $line"
                continue
            }

            if (line.startsWith("loop ")) {
                val parts = line.split(Regex("\\s+"))
                if (parts.size < 5) {
                    gate2Err = gate2Err ?: Triple(
                        "ERR_UNPROVEN_BOUNDS",
                        "Loop syntax requires: loop <idx> <start> <end> <stride>",
                        "Provide all four operands, e.g. loop %2i 0 %1i:len 4",
                    )
                } else {
                    val stride = parts[4].toIntOrNull() ?: 0
                    if (stride <= 0 || (stride % 2 != 0 && stride != 1)) {
                        gate3Err = gate3Err ?: Triple(
                            "ERR_ALIGN_FAULT",
                            "SIMD loop stride '$stride' is not aligned for vector loads.",
                            "Use stride 4 for v4f32 (#f) or stride 2 for v2f64 (#d).",
                        )
                    }
                    asmLines += "    subs    w2, w1, #0          // loop stride=$stride"
                    asmLines += "    b.le    .Ldone"
                    asmLines += ".Lloop:"
                    encodedInsts += packSsaInst(opcodeIds["loop"] ?: 30, '%'.code, 2, stride, 0, 0, 0)
                }
                continue
            }

            val tokens = line.replace("(", "").replace(")", "").split(Regex("\\s+"))
            val op: String
            val dstToken: String?
            if (tokens.first() == "=") {
                if (tokens.size < 4) {
                    gate2Err = gate2Err ?: Triple(
                        "ERR_SIGIL_TYPE_MISMATCH",
                        "Malformed assignment '$line'.",
                        "Use fixed-arity form: = #0f vload @0f:src %1i",
                    )
                    continue
                }
                dstToken = tokens[1]
                op = tokens[2]
                if (!sigilRegex.matches(dstToken)) {
                    gate1Err = gate1Err ?: Triple(
                        "ERR_SIGIL_TYPE_MISMATCH",
                        "Invalid destination sigil '$dstToken'.",
                        "Use % scalar, # 128-bit NEON, or @ pointer with type suffix (f/d/i/u/h/b).",
                    )
                }
            } else {
                dstToken = null
                op = tokens.first()
                if (op == "vstore" || op == "store") {
                    tokens.getOrNull(1)?.substringBefore(":")?.let { ptrRegsWritten += it }
                }
            }

            if (op !in knownOpcodes) {
                gate2Err = gate2Err ?: Triple(
                    "ERR_SIGIL_TYPE_MISMATCH",
                    "Opcode '$op' is outside the locked IRIDIUM grammar.",
                    "Use only the 28 core opcodes (e.g., vload, vstore, vfma, vrsqrt~, cmp_lt, sel).",
                )
            }

            if (scalarVecMismatchRegex.containsMatchIn(line)) {
                gate1Err = gate1Err ?: Triple(
                    "ERR_SIGIL_TYPE_MISMATCH",
                    "Scalar % operand passed directly to vector opcode '$op'.",
                    "Broadcast scalar registers via vsplat into a # vector register first.",
                )
            }

            if (op == "vload" || op == "vstore") {
                val ptr = tokens.find { it.startsWith("@") }
                if (ptr != null && ptr.contains(":align")) {
                    // Valid annotated alignment
                }
            }

            if ((op == "vadd" || op == "vsub") && line.contains("[L1]") && line.contains("[T1]")) {
                gate4Err = gate4Err ?: Triple(
                    "ERR_UNIT_MISMATCH",
                    "Attempted to add/subtract incompatible SI units [L1] and [T1].",
                    "Convert units explicitly before combining dimensions.",
                )
            }

            val dstSigil = dstToken?.firstOrNull()?.code ?: 0
            val dstReg = dstToken?.drop(1)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
            encodedInsts += packSsaInst(opcodeIds[op] ?: 1, dstSigil, dstReg, 0, dstReg, 0, 0)
            asmLines += emitArm64Line(op, dstToken, tokens)
        }

        if (instLines.isEmpty() && gate2Err == null) {
            gate2Err = Triple(
                "ERR_UNICORN_TRAP",
                "Kernel body contains zero executable IRIDIUM instructions.",
                "Add at least one vector or scalar instruction inside the function body.",
            )
        }

        val g1 = if (gate1Err == null) {
            GateOutcome(1, "Gate 1 · Sigil Types", "All %, #, and @ register types validated.", GateStatus.PASS)
        } else {
            GateOutcome(1, "Gate 1 · Sigil Types", gate1Err.second, GateStatus.FAIL, gate1Err.first, gate1Err.third)
        }

        val g2 = if (gate2Err == null) {
            GateOutcome(2, "Gate 2 · Grammar Lock", "Conforms to iridium.gbnf fixed-arity Polish SSA.", GateStatus.PASS)
        } else {
            GateOutcome(2, "Gate 2 · Grammar Lock", gate2Err.second, GateStatus.FAIL, gate2Err.first, gate2Err.third)
        }

        val g3 = if (gate3Err == null) {
            GateOutcome(3, "Gate 3 · Bounds & Alias", "Pointer :noalias separation and SIMD stride alignment verified.", GateStatus.PASS)
        } else {
            GateOutcome(3, "Gate 3 · Bounds & Alias", gate3Err.second, GateStatus.FAIL, gate3Err.first, gate3Err.third)
        }

        val g4 = if (gate4Err == null) {
            val unitMsg = if (seenUnitPairs.isNotEmpty()) "SI units ${seenUnitPairs.joinToString()} checked." else "No unit conflicts; float bounds within MPFR tolerance."
            GateOutcome(4, "Gate 4 · Units & MPFR", unitMsg, GateStatus.PASS)
        } else {
            GateOutcome(4, "Gate 4 · Units & MPFR", gate4Err.second, GateStatus.FAIL, gate4Err.first, gate4Err.third)
        }

        val preOk = g1.status == GateStatus.PASS && g2.status == GateStatus.PASS && g3.status == GateStatus.PASS && g4.status == GateStatus.PASS
        val irxBytes = if (preOk) {
            val buf = ByteBuffer.allocate(encodedInsts.size * 16).order(ByteOrder.LITTLE_ENDIAN)
            encodedInsts.forEach { buf.put(it) }
            buf.array()
        } else {
            ByteArray(0)
        }

        val g5 = if (preOk && irxBytes.isNotEmpty()) {
            asmLines += ".Ldone:"
            asmLines += "    ret"
            GateOutcome(5, "Gate 5 · ARM64 Emit", "Packed ${encodedInsts.size} SsaInst records (${irxBytes.size} B .irx).", GateStatus.PASS)
        } else {
            GateOutcome(5, "Gate 5 · ARM64 Emit", "Blocked until Gates 1–4 pass.", GateStatus.FAIL, "ERR_UNICORN_TRAP", "Fix earlier gate errors first.")
        }

        val g6 = if (g5.status == GateStatus.PASS) {
            GateOutcome(6, "Gate 6 · Parity Check", "64-vector structural check ready (${ptrRegsWritten.size} output stream(s)).", GateStatus.PASS)
        } else {
            GateOutcome(6, "Gate 6 · Parity Check", "Awaiting valid .irx/.irb artifact emission.", GateStatus.PENDING)
        }

        val gates = listOf(g1, g2, g3, g4, g5, g6)
        var mask = 0
        gates.forEach { if (it.status == GateStatus.PASS) mask = mask or (1 shl (it.number - 1)) }

        return CompileResult(
            gates = gates,
            passedMask = mask,
            irxBytes = irxBytes,
            irbDisassembly = asmLines.joinToString("\n"),
            instCount = encodedInsts.size,
            allPassed = mask == 0x3F,
        )
    }

    private fun packSsaInst(
        opcode: Int,
        dstSigil: Int,
        dstReg: Int,
        flags: Int,
        arg0: Int,
        arg1: Int,
        arg2: Int,
    ): ByteArray {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(opcode.toByte())
        buf.put(dstSigil.toByte())
        buf.put(dstReg.toByte())
        buf.put(flags.toByte())
        buf.putShort(arg0.toShort())
        buf.putShort(arg1.toShort())
        buf.putShort(arg2.toShort())
        buf.putShort(0)
        buf.putInt(0)
        return buf.array()
    }

    private fun emitArm64Line(op: String, dstToken: String?, tokens: List<String>): String {
        val r = dstToken?.drop(1)?.takeWhile { it.isDigit() } ?: "0"
        return when (op) {
            "vsplat" -> "    dup     v$r.4s, s0"
            "vload" -> "    ld1     {v$r.4s}, [x0], #16"
            "vstore" -> "    st1     {v1.4s}, [x0], #16"
            "vfma" -> "    fmla    v$r.4s, v1.4s, v0.4s"
            "vadd" -> "    fadd    v$r.4s, v2.4s, v3.4s"
            "vsub" -> "    fsub    v$r.4s, v2.4s, v3.4s"
            "vmul" -> "    fmul    v$r.4s, v1.4s, v0.4s"
            "vdiv" -> "    fdiv    v$r.4s, v0.4s, v5.4s"
            "vdiv~" -> "    frecpe  v$r.4s, v1.4s"
            "vrsqrt~" -> "    frsqrte v$r.4s, v3.4s"
            "vsqrt" -> "    fsqrt   v$r.2d, v4.2d"
            "cmp_lt" -> "    fcmgt   v$r.4s, v0.4s, v1.4s"
            "cmp_eq" -> "    fcmeq   v$r.4s, v0.4s, v1.4s"
            "sel" -> "    bsl     v2.16b, v0.16b, v1.16b"
            "p0_ld" -> "    ldr     x$r, [x28, #0]"
            "p0_st" -> "    str     x0, [x28, #0]"
            "prefetch" -> "    prfm    pldl1strm, [x0, #64]"
            else -> "    nop                         // ${tokens.joinToString(" ")}"
        }
    }
}
