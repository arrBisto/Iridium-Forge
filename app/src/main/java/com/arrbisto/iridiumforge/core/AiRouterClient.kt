package com.arrbisto.iridiumforge.core

import com.arrbisto.iridiumforge.data.local.KnowledgeChunk
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class AiRouterClient(private val vault: KeystoreVaultManager) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    companion object {
        val SLOT_1_KERNEL_SYSTEM_PROMPT: String = """
            You are the Iridium Forge Co-Pilot specializing in direct-to-silicon ARM64 NEON IRIDIUM (.ir -> 16B .irx -> .irb).
            Sigils: % scalar (f/d/i/u/b), # 128-bit NEON (f/d/i/h/b), @ :noalias pointer.
            Keep explanations concise, include fenced ```ir code blocks when writing kernels, and never emit raw secrets.
        """.trimIndent()

        val SLOT_1_KERNEL_CHATML: String
            get() = "<|im_start|>system\n${SLOT_1_KERNEL_SYSTEM_PROMPT}<|im_end|>\n"
    }

    private val kernelSystemPrompt = SLOT_1_KERNEL_SYSTEM_PROMPT

    private val emptyThinkRegex = Regex("<think>\\s*</think>\\s*", RegexOption.IGNORE_CASE)
    private val trailingEmptyThinkRegex = Regex("<think>\\s*$", RegexOption.IGNORE_CASE)
    private val blockCommentRegex = Regex("/\\*[\\s\\S]*?\\*/")
    private val singleLineCommentRegex = Regex("(^|\\s)(//|;)[^\\n]*")
    private val multiBlankRegex = Regex("\\n{3,}")

    suspend fun respond(
        userPrompt: String,
        settings: ForgeSettings,
        attachmentSummary: String?,
        ragChunks: List<KnowledgeChunk>,
        onPartial: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        if (settings.routerMode == "Online") {
            if (attachmentSummary.isNullOrBlank()) {
                tryDeterministicAstBypass(userPrompt)?.let { bypassed ->
                    onPartial(bypassed)
                    return@withContext bypassed
                }
            }
            val apiKey = vault.resolveForRequest(settings.onlineSecretAlias)
            if (!apiKey.isNullOrBlank() && settings.onlineEndpointUrl.startsWith("https://")) {
                val onlineReply = runCatching {
                    streamOpenAiCompatible(
                        endpoint = settings.onlineEndpointUrl,
                        model = settings.onlineModelName,
                        apiKey = apiKey,
                        userPrompt = userPrompt,
                        attachmentSummary = attachmentSummary,
                        ragChunks = ragChunks,
                        onPartial = onPartial,
                    )
                }
                onlineReply.getOrNull()?.let { if (it.isNotBlank()) return@withContext it }
            }
        }

        // Execute live native llama.cpp token streaming whenever a local GGUF model is loaded
        if (settings.routerMode == "Offline" && IridiumNativeBridge.isLlamaModelLoaded()) {
            val contextHint = ragChunks.take(2).joinToString("\n") { "${it.title}: ${it.content.take(180)}" }
            val activeModelName = ForgeRuntimeState.snapshot.value.modelName
            val suppressQwen3Thinking = activeModelName.contains("qwen3", ignoreCase = true) &&
                !userPrompt.contains("/think", ignoreCase = true)
            val userBlock = buildString {
                if (suppressQwen3Thinking && !userPrompt.startsWith("/no_think", ignoreCase = true)) {
                    appendLine("/no_think")
                }
                if (contextHint.isNotBlank()) {
                    appendLine("Relevant local RAG context:")
                    appendLine(contextHint)
                    appendLine()
                }
                if (!attachmentSummary.isNullOrBlank()) appendLine("Attachment: $attachmentSummary")
                append(userPrompt)
            }
            // Keep SLOT_1_KERNEL byte-identical so llama_runtime keeps positions 0..kernel_token_count-1 pinned.
            val llamaPrompt = buildString {
                append(SLOT_1_KERNEL_CHATML)
                append("<|im_start|>user\n")
                append(userBlock)
                append("<|im_end|>\n<|im_start|>assistant\n")
            }
            val streamed = StringBuilder()
            // Skip speculative draft model overhead on short conversational Chat turns
            val nativeReply = IridiumNativeBridge.generateLlamaStream(
                prompt = llamaPrompt,
                grammarGbnf = null,
                maxTokens = 384,
                useSpeculation = false,
                listener = object : TokenStreamListener {
                    override fun onToken(piece: String, tokensPerSec: Float) {
                        if (piece.isNotEmpty()) {
                            streamed.append(piece)
                            ForgeRuntimeState.updateTokPerSec(tokensPerSec)
                            val preview = stripEmptyThinkBlocks(
                                streamed.toString().replace("<|im_end|>", ""),
                                isFinal = false,
                            ).trimStart()
                            if (preview.isNotEmpty()) {
                                onPartial(preview)
                            }
                        }
                    }
                },
            )?.replace("<|im_end|>", "")?.let { stripEmptyThinkBlocks(it, isFinal = true).trim() }

            ForgeRuntimeState.updateStatus(IridiumNativeBridge.llamaStatus())
            if (!nativeReply.isNullOrBlank()) {
                onPartial(nativeReply)
                return@withContext nativeReply
            }
            val errReply = "Loaded GGUF model returned no tokens (${IridiumNativeBridge.llamaStatus()})."
            ForgeRuntimeState.updateStatus(errReply)
            onPartial(errReply)
            return@withContext errReply
        }

        // Offline local co-pilot backed by RAG brain + live 6-gate verifier
        val runtimeSnap = ForgeRuntimeState.snapshot.value
        val reply = buildOfflineReply(
            prompt = userPrompt,
            mode = settings.routerMode,
            onlineAlias = settings.onlineSecretAlias,
            attachmentSummary = attachmentSummary,
            ragChunks = ragChunks,
            modelLoadError = runtimeSnap.lastError,
            llamaStatus = IridiumNativeBridge.llamaStatus(),
        )
        onPartial(reply)
        reply
    }

    private fun stripEmptyThinkBlocks(text: String, isFinal: Boolean): String {
        var cleaned = emptyThinkRegex.replace(text, "")
        if (isFinal) {
            cleaned = trailingEmptyThinkRegex.replace(cleaned, "")
        }
        return cleaned
    }

    private fun tryDeterministicAstBypass(prompt: String): String? {
        val q = prompt.lowercase()
        val isComplexRequest = q.contains("review") ||
            q.contains("explain") ||
            q.contains("debug") ||
            q.contains("err_") ||
            q.contains("why") ||
            q.contains("refactor") ||
            prompt.length > 180
        if (isComplexRequest) return null

        val presetIndex = when {
            q.contains("scale_add") || q.contains("saxpy") -> 0
            q.contains("clamp") || q.contains("relu") || q.contains("branchless") -> 1
            q.contains("norm3") || q.contains("normalize") || q.contains("rsqrt") -> 2
            q.contains("gravity") || q.contains("physics") || q.contains("f64") -> 3
            else -> return null
        }
        val preset = IridiumCompilerEngine.cookbookPresets[presetIndex]
        return buildString {
            appendLine("Generated **${preset.title}** locally _(0-token AST bypass)_:")
            appendLine("```ir")
            appendLine(preset.code)
            appendLine("```")
            append(preset.subtitle)
        }.trim()
    }

    private fun minifySourceForApi(raw: String): String {
        val withoutBlocks = blockCommentRegex.replace(raw, "")
        val withoutLineComments = singleLineCommentRegex.replace(withoutBlocks) { m -> m.groupValues[1] }
        val trimmedLines = withoutLineComments.lines().joinToString("\n") { it.trimEnd() }
        return multiBlankRegex.replace(trimmedLines, "\n\n").trim()
    }

    private fun extractGateErrorDelta(raw: String): String {
        if (!raw.contains("ERR_", ignoreCase = false)) return minifySourceForApi(raw)
        val lines = raw.lines()
        val keepIndices = linkedSetOf<Int>()
        lines.forEachIndexed { idx, line ->
            if (line.contains("ERR_") || line.contains("Gate ", ignoreCase = true) || line.startsWith("```")) {
                keepIndices.add(idx)
                // Keep nearest enclosing `fn` block context
                var scan = idx
                while (scan >= 0) {
                    val t = lines[scan].trimStart()
                    if (t.startsWith("fn ")) {
                        val endScan = minOf(lines.lastIndex, scan + 24)
                        for (k in scan..endScan) {
                            keepIndices.add(k)
                            if (k > idx && lines[k].trimStart().startsWith("fn ")) break
                        }
                        break
                    }
                    scan--
                }
            }
        }
        return if (keepIndices.isEmpty()) {
            minifySourceForApi(raw)
        } else {
            minifySourceForApi(keepIndices.sorted().joinToString("\n") { lines[it] })
        }
    }

    private fun streamOpenAiCompatible(
        endpoint: String,
        model: String,
        apiKey: String,
        userPrompt: String,
        attachmentSummary: String?,
        ragChunks: List<KnowledgeChunk>,
        onPartial: (String) -> Unit,
    ): String {
        val condensedPrompt = if (userPrompt.contains("ERR_")) {
            extractGateErrorDelta(userPrompt)
        } else {
            minifySourceForApi(userPrompt)
        }
        val contextText = ragChunks.take(3).joinToString("\n") {
            "- [${it.partition}] ${it.title}: ${minifySourceForApi(it.content).take(220)}"
        }
        val userContent = buildString {
            if (!attachmentSummary.isNullOrBlank()) appendLine("Attachment: $attachmentSummary")
            if (contextText.isNotBlank()) appendLine("Local RAG context:\n$contextText")
            append(condensedPrompt)
        }

        val supportsEphemeralCache = endpoint.contains("anthropic", ignoreCase = true) ||
            endpoint.contains("openrouter", ignoreCase = true) ||
            model.contains("claude", ignoreCase = true)

        // Keep SLOT_1_KERNEL byte-identical at index 0 for prefix KV/prompt caching.
        val systemMessage = if (supportsEphemeralCache) {
            JSONObject()
                .put("role", "system")
                .put(
                    "content",
                    JSONArray().put(
                        JSONObject()
                            .put("type", "text")
                            .put("text", kernelSystemPrompt)
                            .put("cache_control", JSONObject().put("type", "ephemeral")),
                    ),
                )
        } else {
            JSONObject().put("role", "system").put("content", kernelSystemPrompt)
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put(
                "messages",
                JSONArray().apply {
                    put(systemMessage)
                    put(JSONObject().put("role", "user").put("content", userContent))
                },
            )
        }

        val req = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val sb = StringBuilder()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                return "Online endpoint returned HTTP ${resp.code}. Switched to local co-pilot context."
            }
            val body = resp.body ?: return ""
            BufferedReader(InputStreamReader(body.byteStream())).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    runCatching {
                        val json = JSONObject(data)
                        val delta = json.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("delta")
                            ?.optString("content", "")
                            .orEmpty()
                        if (delta.isNotEmpty()) {
                            sb.append(delta)
                            onPartial(stripEmptyThinkBlocks(sb.toString(), isFinal = false))
                        }
                    }
                }
            }
        }
        return stripEmptyThinkBlocks(sb.toString(), isFinal = true)
    }

    private fun buildOfflineReply(
        prompt: String,
        mode: String,
        onlineAlias: String,
        attachmentSummary: String?,
        ragChunks: List<KnowledgeChunk>,
        modelLoadError: String? = null,
        llamaStatus: String = "",
    ): String {
        val q = prompt.lowercase()
        val matched = ragChunks.filter {
            val words = q.split(Regex("\\W+")).filter { w -> w.length > 3 }
            words.any { w -> it.title.lowercase().contains(w) || it.content.lowercase().contains(w) }
        }.take(2)

        return buildString {
            when {
                q.contains("norm") || q.contains("vector") || q.contains("3d") || q.contains("rsqrt") -> {
                    appendLine("Here is a branchless 3D normalization kernel using `vrsqrt~` (`FRSQRTE` + `FRSQRTS`) with 4× unrolling:")
                    appendLine("```ir")
                    appendLine(IridiumCompilerEngine.cookbookPresets[2].code)
                    appendLine("```")
                    append("All `@` pointers are `:noalias` and stride `4` matches 128-bit `v4f32` lanes. Open **Forge** to run all 6 gates.")
                }
                q.contains("clamp") || q.contains("branch") || q.contains("if") || q.contains("else") -> {
                    appendLine("Avoid scalar branches inside SIMD loops. Use `cmp_lt` + `sel` (ARM64 `BSL`):")
                    appendLine("```ir")
                    appendLine(IridiumCompilerEngine.cookbookPresets[1].code)
                    appendLine("```")
                    append("Zero branch mispredictions on Cortex-X1 / Cortex-A78 pipelines.")
                }
                q.contains("gravity") || q.contains("physics") || q.contains("f64") || q.contains("unit") -> {
                    appendLine("For physics steps sensitive to drift, promote registers to `#d` (`v2f64`) with compile-time SI tags:")
                    appendLine("```ir")
                    appendLine(IridiumCompilerEngine.cookbookPresets[3].code)
                    appendLine("```")
                    append("Gate 4 validates dimensional compatibility before ARM64 emission.")
                }
                q.contains("saxpy") || q.contains("scale") || q.contains("fma") || q.contains("kernel") -> {
                    appendLine("Here is a fused multiply-add SIMD streaming kernel:")
                    appendLine("```ir")
                    appendLine(IridiumCompilerEngine.cookbookPresets[0].code)
                    appendLine("```")
                    append("Tap **Save** on the block above to archive it into your Snippet Vault.")
                }
                mode == "Vision" || attachmentSummary?.contains("Image") == true -> {
                    appendLine("Screenshot / visual attachment received (`$attachmentSummary`).")
                    appendLine("For full on-device vision decoding, place `Gemma-4-E4B` + `mmproj` inside your configured Offline Models folder (or switch to Online mode with `@sec:$onlineAlias`).")
                }
                else -> {
                    appendLine("I'm running in **$mode** mode with no active GGUF model loaded yet.")
                    if (!modelLoadError.isNullOrBlank()) {
                        appendLine("Last model load error: `$modelLoadError`")
                    } else if (llamaStatus.isNotBlank()) {
                        appendLine("Runtime status: `$llamaStatus`")
                    }
                    if (!attachmentSummary.isNullOrBlank()) {
                        appendLine("Attached: **$attachmentSummary**.")
                    }
                    if (matched.isNotEmpty()) {
                        appendLine("Retrieved from your local Knowledge Hub:")
                        matched.forEach { c ->
                            appendLine("- **${c.title}** (${c.partition}): ${c.content.take(140)}")
                        }
                    } else {
                        appendLine("Open **System → AI Router & Models** and tap **Load GGUF** to run live local inference, or ask for a **norm3**, **clamp_zero**, **gravity_step**, or **scale_add** IRIDIUM kernel.")
                    }
                }
            }
        }.trim()
    }
}
