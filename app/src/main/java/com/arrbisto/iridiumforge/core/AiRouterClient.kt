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

    private val kernelSystemPrompt = """
        You are the Iridium Forge Co-Pilot specializing in direct-to-silicon ARM64 NEON IRIDIUM (.ir -> 16B .irx -> .irb).
        Sigils: % scalar (f/d/i/u/b), # 128-bit NEON (f/d/i/h/b), @ :noalias pointer.
        Keep explanations concise, include fenced ```ir code blocks when writing kernels, and never emit raw secrets.
    """.trimIndent()

    suspend fun respond(
        userPrompt: String,
        settings: ForgeSettings,
        attachmentSummary: String?,
        ragChunks: List<KnowledgeChunk>,
        onPartial: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        if (settings.routerMode == "Online") {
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
            val systemBlock = buildString {
                append(kernelSystemPrompt)
                if (contextHint.isNotBlank()) {
                    append("\n\nRelevant local RAG context:\n")
                    append(contextHint)
                }
            }
            val userBlock = buildString {
                if (!attachmentSummary.isNullOrBlank()) appendLine("Attachment: $attachmentSummary")
                append(userPrompt)
            }
            val llamaPrompt = buildString {
                append("<|im_start|>system\n")
                append(systemBlock)
                append("<|im_end|>\n<|im_start|>user\n")
                append(userBlock)
                append("<|im_end|>\n<|im_start|>assistant\n")
            }
            val streamed = StringBuilder()
            val nativeReply = IridiumNativeBridge.generateLlamaStream(
                prompt = llamaPrompt,
                grammarGbnf = null,
                maxTokens = 384,
                listener = object : TokenStreamListener {
                    override fun onToken(piece: String, tokensPerSec: Float) {
                        if (piece.isNotEmpty()) {
                            streamed.append(piece)
                            ForgeRuntimeState.updateTokPerSec(tokensPerSec)
                            val preview = streamed.toString().replace("<|im_end|>", "").trimStart()
                            if (preview.isNotEmpty()) {
                                onPartial(preview)
                            }
                        }
                    }
                },
            )?.replace("<|im_end|>", "")?.trim()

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

    private fun streamOpenAiCompatible(
        endpoint: String,
        model: String,
        apiKey: String,
        userPrompt: String,
        attachmentSummary: String?,
        ragChunks: List<KnowledgeChunk>,
        onPartial: (String) -> Unit,
    ): String {
        val contextText = ragChunks.take(3).joinToString("\n") { "- [${it.partition}] ${it.title}: ${it.content.take(220)}" }
        val userContent = buildString {
            if (!attachmentSummary.isNullOrBlank()) appendLine("Attachment: $attachmentSummary")
            if (contextText.isNotBlank()) appendLine("Local RAG context:\n$contextText")
            append(userPrompt)
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", kernelSystemPrompt))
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
                            onPartial(sb.toString())
                        }
                    }
                }
            }
        }
        return sb.toString()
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
