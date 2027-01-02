package com.arrbisto.iridiumforge.core

interface ExtractProgressListener {
    fun onProgress(filesDone: Long, bytesDone: Long, currentEntry: String)
}

interface TokenStreamListener {
    fun onToken(piece: String, tokensPerSec: Float)
}

interface PtyOutputListener {
    fun onOutput(chunk: String)
}

object IridiumNativeBridge {
    val isNativeLoaded: Boolean = try {
        System.loadLibrary("iridium_forge")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun nativeVersion(): String
    external fun nativeInitRuntime(filesDir: String, cacheDir: String): Int
    external fun nativeShutdownRuntime()
    external fun nativeAdBlockMatch(host: String): Boolean
    external fun nativeSelectVoice(voiceId: String): Int
    external fun nativeProotStatus(rootfsPath: String): Int
    external fun nativeCompileIridium(sourceUtf8: String): Int
    external fun nativeSimhashDistance(a: ByteArray, b: ByteArray): Int
    external fun nativePinKernelPrompt(kernelPromptUtf8: String)
    external fun nativeLoadLlamaModel(modelPath: String, nCtx: Int, nThreads: Int, nGpuLayers: Int): Int
    external fun nativeLoadModelFd(detachedFd: Int, nCtx: Int, nThreads: Int, nGpuLayers: Int): Int
    external fun nativeLoadDraftModel(draftPath: String?): Int
    external fun nativeUnloadDraftModel()
    external fun nativeUnloadLlamaModel()
    external fun nativeIsLlamaLoaded(): Boolean
    external fun nativeHasGpuBackend(): Boolean
    external fun nativeLlamaStatus(): String
    external fun nativeGenerateLlama(promptUtf8: String, grammarGbnf: String?, maxTokens: Int): String
    external fun nativeGenerateLlamaStream(
        promptUtf8: String,
        grammarGbnf: String?,
        maxTokens: Int,
        useSpeculation: Boolean,
        listener: TokenStreamListener?,
    ): String
    external fun nativeExtractTarXz(archivePath: String, destDir: String, listener: ExtractProgressListener?): Int
    external fun nativeExtractLastError(): String
    external fun nativeExecPty(
        args: Array<String>,
        env: Array<String>,
        cwd: String,
        cols: Int,
        rows: Int,
        timeoutSec: Int,
        outExitCode: IntArray,
        listener: PtyOutputListener?,
    ): String

    fun runtimeSummary(): String {
        return if (isNativeLoaded) {
            runCatching { nativeVersion() }.getOrDefault("libiridium_forge.so loaded")
        } else {
            "Kotlin fallback engine (build arm64-v8a libiridium_forge.so via CI)"
        }
    }

    fun initRuntime(filesDir: String, cacheDir: String): Int {
        return if (isNativeLoaded) runCatching { nativeInitRuntime(filesDir, cacheDir) }.getOrDefault(-1) else 0
    }

    fun checkAdBlockHost(host: String): Boolean {
        return if (isNativeLoaded) runCatching { nativeAdBlockMatch(host) }.getOrDefault(false) else false
    }

    fun selectVoice(voiceId: String): Int {
        return if (isNativeLoaded) runCatching { nativeSelectVoice(voiceId) }.getOrDefault(-1) else 0
    }

    fun prootStatus(rootfsPath: String): Int? {
        return if (isNativeLoaded) runCatching { nativeProotStatus(rootfsPath) }.getOrNull() else null
    }

    fun compileIridiumMask(source: String): Int? {
        return if (isNativeLoaded) runCatching { nativeCompileIridium(source) }.getOrNull() else null
    }

    fun simhashDistance(a: ByteArray, b: ByteArray): Int? {
        return if (isNativeLoaded) runCatching { nativeSimhashDistance(a, b) }.getOrNull() else null
    }

    fun isLlamaModelLoaded(): Boolean {
        return if (isNativeLoaded) {
            runCatching { nativeIsLlamaLoaded() }.getOrDefault(false)
        } else {
            false
        }
    }

    fun hasGpuBackend(): Boolean {
        return if (isNativeLoaded) {
            runCatching { nativeHasGpuBackend() }.getOrDefault(false)
        } else {
            false
        }
    }

    fun llamaStatus(): String {
        return if (isNativeLoaded) {
            runCatching { nativeLlamaStatus() }.getOrDefault("llama.cpp status unavailable")
        } else {
            "Kotlin fallback (libiridium_forge.so not loaded — cross-compile via CI to enable llama.cpp)"
        }
    }

    fun loadLlamaModel(modelPath: String, nCtx: Int = 2048, nThreads: Int = 4, nGpuLayers: Int = 0): Int {
        return if (isNativeLoaded) {
            runCatching { nativeLoadLlamaModel(modelPath, nCtx, nThreads, nGpuLayers) }.getOrDefault(-99)
        } else {
            -10
        }
    }

    fun loadLlamaModelFd(detachedFd: Int, nCtx: Int = 2048, nThreads: Int = 4, nGpuLayers: Int = 0): Int {
        return if (isNativeLoaded) {
            runCatching { nativeLoadModelFd(detachedFd, nCtx, nThreads, nGpuLayers) }.getOrDefault(-99)
        } else {
            -10
        }
    }

    fun pinKernelPrompt(kernelPrompt: String) {
        if (isNativeLoaded) {
            runCatching { nativePinKernelPrompt(kernelPrompt) }
        }
    }

    fun loadDraftModel(draftPath: String?): Int {
        return if (isNativeLoaded) {
            runCatching { nativeLoadDraftModel(draftPath) }.getOrDefault(-99)
        } else {
            -10
        }
    }

    fun unloadDraftModel() {
        if (isNativeLoaded) {
            runCatching { nativeUnloadDraftModel() }
        }
    }

    fun unloadLlamaModel() {
        if (isNativeLoaded) {
            runCatching { nativeUnloadLlamaModel() }
        }
    }

    fun generateLlama(prompt: String, grammarGbnf: String? = null, maxTokens: Int = 384): String? {
        if (!isNativeLoaded) return null
        val out = runCatching { nativeGenerateLlama(prompt, grammarGbnf, maxTokens) }.getOrNull()
        return out?.takeIf { it.isNotBlank() }
    }

    fun generateLlamaStream(
        prompt: String,
        grammarGbnf: String? = null,
        maxTokens: Int = 384,
        useSpeculation: Boolean = !grammarGbnf.isNullOrBlank(),
        listener: TokenStreamListener? = null,
    ): String? {
        if (!isNativeLoaded) return null
        val out = runCatching {
            nativeGenerateLlamaStream(prompt, grammarGbnf, maxTokens, useSpeculation, listener)
        }.getOrNull()
        return out?.takeIf { it.isNotBlank() }
    }

    fun extractTarXz(
        archivePath: String,
        destDir: String,
        listener: ExtractProgressListener? = null,
    ): Int {
        return if (isNativeLoaded) {
            runCatching { nativeExtractTarXz(archivePath, destDir, listener) }.getOrDefault(-99)
        } else {
            -10
        }
    }

    fun extractLastError(): String {
        return if (isNativeLoaded) {
            runCatching { nativeExtractLastError() }.getOrDefault("")
        } else {
            "libiridium_forge.so not loaded"
        }
    }

    fun execPty(
        args: List<String>,
        env: Map<String, String>,
        cwd: String,
        cols: Int = 100,
        rows: Int = 32,
        timeoutSec: Int = 300,
        listener: PtyOutputListener? = null,
    ): Pair<String, Int>? {
        if (!isNativeLoaded || args.isEmpty()) return null
        val exitCodeArr = IntArray(1) { -1 }
        val envArray = env.entries.map { (k, v) -> "$k=$v" }.toTypedArray()
        val output = runCatching {
            nativeExecPty(
                args = args.toTypedArray(),
                env = envArray,
                cwd = cwd,
                cols = cols,
                rows = rows,
                timeoutSec = timeoutSec,
                outExitCode = exitCodeArr,
                listener = listener,
            )
        }.getOrNull() ?: return null
        return output to exitCodeArr[0]
    }
}
