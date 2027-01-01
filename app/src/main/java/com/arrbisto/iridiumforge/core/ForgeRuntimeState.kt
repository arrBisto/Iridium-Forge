package com.arrbisto.iridiumforge.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Shared singleton snapshot of the active offline llama.cpp GGUF runtime.
 *
 * Kept outside individual ViewModels so System -> AI Router & Models,
 * ChatScreen header telemetry, and AiRouterClient all observe the exact
 * same loaded model state and live generation speed.
 */
data class RuntimeModelSnapshot(
    val isLoaded: Boolean = false,
    val modelName: String = "",
    val draftName: String = "",
    val loadSource: String = "",
    val tokensPerSec: Float = 0f,
    val statusText: String = "No GGUF loaded",
    val lastError: String? = null,
    val isLoading: Boolean = false,
    val gpuBackend: Boolean = false,
)

object ForgeRuntimeState {
    private val _snapshot = MutableStateFlow(RuntimeModelSnapshot())
    val snapshot: StateFlow<RuntimeModelSnapshot> = _snapshot.asStateFlow()

    fun markLoading(modelName: String, draftName: String = "") {
        _snapshot.update {
            it.copy(
                isLoading = true,
                modelName = modelName,
                draftName = draftName,
                statusText = if (modelName.isNotBlank()) "Loading $modelName…" else "Loading GGUF…",
                lastError = null,
            )
        }
    }

    fun markLoaded(
        modelName: String,
        draftName: String,
        loadSource: String,
        statusText: String,
        gpuBackend: Boolean,
    ) {
        _snapshot.update {
            it.copy(
                isLoaded = true,
                isLoading = false,
                modelName = modelName,
                draftName = draftName,
                loadSource = loadSource,
                tokensPerSec = 0f,
                statusText = statusText,
                lastError = null,
                gpuBackend = gpuBackend,
            )
        }
    }

    fun markLoadFailed(
        modelName: String,
        error: String,
        statusText: String = error,
    ) {
        _snapshot.update {
            it.copy(
                isLoaded = false,
                isLoading = false,
                modelName = modelName,
                tokensPerSec = 0f,
                statusText = statusText,
                lastError = error,
                gpuBackend = false,
            )
        }
    }

    fun markUnloaded(statusText: String = "No GGUF loaded") {
        _snapshot.value = RuntimeModelSnapshot(statusText = statusText)
    }

    fun updateTokPerSec(tps: Float) {
        if (tps.isFinite() && tps > 0f) {
            _snapshot.update { it.copy(tokensPerSec = tps) }
        }
    }

    fun updateStatus(statusText: String) {
        _snapshot.update { it.copy(statusText = statusText) }
    }
}
