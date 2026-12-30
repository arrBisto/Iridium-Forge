package com.arrbisto.iridiumforge.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BinaryInspectionResult(
    val fileName: String,
    val sourceUri: String,
    val formatLabel: String,
    val archLabel: String,
    val byteSize: Long,
    val hashHex: String,
    val summary: String,
    val textPreview: String = "",
    val suggestedIrKernel: String = "",
)

object ZeroCopyInspector {
    suspend fun inspectUri(context: Context, uri: Uri): BinaryInspectionResult = withContext(Dispatchers.IO) {
        val fileName = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "artifact.bin"
        var byteSize = 0L
        var headerBytes = ByteArray(0)
        var textPreview = ""
        val digest = MessageDigest.getInstance("SHA-256")

        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val statSize = pfd.statSize
            FileInputStream(pfd.fileDescriptor).use { fis ->
                val channel = fis.channel
                val totalSize = if (statSize >= 0) statSize else runCatching { channel.size() }.getOrDefault(0L)
                byteSize = totalSize

                if (totalSize > 0L) {
                    val mapLen = totalSize.coerceAtMost(65_536L)
                    val mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0L, mapLen)
                    val sliceLen = mapLen.toInt()
                    headerBytes = ByteArray(sliceLen)
                    mapped.get(headerBytes)
                    digest.update(headerBytes)
                }
            }
        }

        val hashHex = digest.digest().take(8).joinToString("") { "%02x".format(it) }
        val (formatLabel, archLabel, summary) = classifyHeader(fileName, headerBytes)

        if (formatLabel == "Source / Text" || formatLabel == "IRIDIUM Source" || formatLabel == "Markdown / Docs") {
            val previewLen = headerBytes.size.coerceAtMost(2048)
            textPreview = headerBytes.copyOf(previewLen).toString(Charsets.UTF_8)
        }

        val suggestedKernel = if (formatLabel == "IRIDIUM Source" && textPreview.isNotBlank()) {
            textPreview
        } else {
            IridiumCompilerEngine.suggestKernelForFormat(formatLabel, fileName)
        }

        BinaryInspectionResult(
            fileName = fileName,
            sourceUri = uri.toString(),
            formatLabel = formatLabel,
            archLabel = archLabel,
            byteSize = byteSize,
            hashHex = hashHex,
            summary = summary,
            textPreview = textPreview,
            suggestedIrKernel = suggestedKernel,
        )
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun classifyHeader(fileName: String, b: ByteArray): Triple<String, String, String> {
        if (b.size >= 4 && b[0] == 0x7F.toByte() && b[1] == 'E'.code.toByte() && b[2] == 'L'.code.toByte() && b[3] == 'F'.code.toByte()) {
            val bits = if (b.size > 4 && b[4].toInt() == 2) "64-bit" else "32-bit"
            val arch = if (b.size >= 20) {
                val machine = (b[18].toInt() and 0xFF) or ((b[19].toInt() and 0xFF) shl 8)
                when (machine) {
                    0xB7 -> "ARM64 ($bits)"
                    0x3E -> "x86_64 ($bits)"
                    0x28 -> "ARM32 ($bits)"
                    else -> "ELF machine 0x${machine.toString(16)}"
                }
            } else "ELF ($bits)"
            return Triple("ELF Binary", arch, "Linux/Android executable mapped via zero-copy FileChannel. Ready for clean-room lift.")
        }

        if (b.size >= 2 && b[0] == 'M'.code.toByte() && b[1] == 'Z'.code.toByte()) {
            return Triple("PE / Windows Binary", "x86 / x86_64", "Windows PE header detected. Ready for REA/Craft inspection and ARM64 NEON porting.")
        }

        if (b.size >= 4 &&
            ((b[0] == 0xCF.toByte() && b[1] == 0xFA.toByte() && b[2] == 0xED.toByte() && b[3] == 0xFE.toByte()) ||
                (b[0] == 0xFE.toByte() && b[1] == 0xED.toByte() && b[2] == 0xFA.toByte() && b[3] == 0xCF.toByte()))
        ) {
            return Triple("Mach-O Binary", "ARM64 / x86_64", "Apple Mach-O executable header verified via zero-copy mmap probe.")
        }

        if (b.size >= 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte()) {
            val isApk = fileName.endsWith(".apk", ignoreCase = true) || fileName.endsWith(".aab", ignoreCase = true)
            return if (isApk) {
                Triple("Android APK / Bundle", "Multi-ABI / DEX", "Android package archive mapped zero-copy. Inspect DEX/native libs or repackage in place.")
            } else {
                Triple("ZIP Archive", "Container", "Compressed archive detected. Ready for streaming extraction and deduplication.")
            }
        }

        if (b.size >= 4 && b[0] == 'd'.code.toByte() && b[1] == 'e'.code.toByte() && b[2] == 'x'.code.toByte() && b[3] == '\n'.code.toByte()) {
            return Triple("Android DEX", "Dalvik Bytecode", "Raw Dalvik executable bytecode ready for jadx/radare2 analysis.")
        }

        if (b.size >= 4 && b[0] == 'G'.code.toByte() && b[1] == 'G'.code.toByte() && b[2] == 'U'.code.toByte() && b[3] == 'F'.code.toByte()) {
            return Triple("GGUF Model", "Quantized Tensor Weights", "Offline llama.cpp GGUF model header verified for Adreno OpenCL + big.LITTLE pinning.")
        }

        if (b.size >= 7 && b.copyOfRange(0, 7).toString(Charsets.US_ASCII) == "UnityFS") {
            return Triple("Unity AssetBundle", "UnityFS", "Unity engine resource bundle detected for clean-room asset mapping.")
        }

        if (b.size >= 4 && b.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "GDPC") {
            return Triple("Godot PCK", "Godot Archive", "Godot engine pack archive detected for asset and script inspection.")
        }

        if (b.size >= 4 && b.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "%PDF") {
            return Triple("PDF Document", "Knowledge", "PDF manual detected. Route to Knowledge Hub for RAG chunking.")
        }

        if (b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() ||
            (b.size >= 4 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte())
        ) {
            return Triple("Image / Screenshot", "Raster UI", "Visual asset ready for layout inspection and IRIDIUM UI kernel drafting.")
        }

        return when {
            fileName.endsWith(".ir", ignoreCase = true) ->
                Triple("IRIDIUM Source", "ARM64 NEON SSA", "Direct-to-silicon Polish SSA source ready for 6-gate verification.")
            fileName.endsWith(".md", ignoreCase = true) || fileName.endsWith(".txt", ignoreCase = true) ->
                Triple("Markdown / Docs", "UTF-8", "Documentation file ready for Knowledge RAG ingestion.")
            else ->
                Triple("Source / Text", "UTF-8", "Mapped file ready for tokenization, inspection, or IRIDIUM lifting.")
        }
    }
}
