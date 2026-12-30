package com.arrbisto.iridiumforge.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.forgePrefs by preferencesDataStore(name = "forge_prefs_v1")

data class ForgeSettings(
    val onboardingComplete: Boolean = false,
    val modelsFolderUri: String = "",
    val exportFolderUri: String = "",
    val primaryModelUri: String = "",
    val primaryModelName: String = "",
    val draftModelUri: String = "",
    val draftModelName: String = "",
    val routerMode: String = "Offline",
    val onlineEndpointUrl: String = "https://api.openai.com/v1/chat/completions",
    val onlineModelName: String = "gpt-4o-mini",
    val onlineSecretAlias: String = "openai_api_key",
    val activeVoice: String = "af_nova",
    val speculativeDraftEnabled: Boolean = true,
    val openClPrefillEnabled: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val agenticOverlayActive: Boolean = false,
)

class SettingsStore(private val context: Context) {
    private val keyDone = booleanPreferencesKey("done")
    private val keyModels = stringPreferencesKey("models_uri")
    private val keyExport = stringPreferencesKey("export_uri")
    private val keyPrimaryModelUri = stringPreferencesKey("primary_model_uri")
    private val keyPrimaryModelName = stringPreferencesKey("primary_model_name")
    private val keyDraftModelUri = stringPreferencesKey("draft_model_uri")
    private val keyDraftModelName = stringPreferencesKey("draft_model_name")
    private val keyRouter = stringPreferencesKey("router_mode")
    private val keyEndpoint = stringPreferencesKey("endpoint_url")
    private val keyModel = stringPreferencesKey("model_name")
    private val keyAlias = stringPreferencesKey("secret_alias")
    private val keyVoice = stringPreferencesKey("voice_id")
    private val keySpec = booleanPreferencesKey("spec_draft")
    private val keyOpenCl = booleanPreferencesKey("opencl")
    private val keyAdBlock = booleanPreferencesKey("adblock")
    private val keyOverlay = booleanPreferencesKey("overlay")

    val settings: Flow<ForgeSettings> = context.forgePrefs.data.map { p ->
        ForgeSettings(
            onboardingComplete = p[keyDone] ?: false,
            modelsFolderUri = p[keyModels] ?: "",
            exportFolderUri = p[keyExport] ?: "",
            primaryModelUri = p[keyPrimaryModelUri] ?: "",
            primaryModelName = p[keyPrimaryModelName] ?: "",
            draftModelUri = p[keyDraftModelUri] ?: "",
            draftModelName = p[keyDraftModelName] ?: "",
            routerMode = p[keyRouter] ?: "Offline",
            onlineEndpointUrl = p[keyEndpoint] ?: "https://api.openai.com/v1/chat/completions",
            onlineModelName = p[keyModel] ?: "gpt-4o-mini",
            onlineSecretAlias = p[keyAlias] ?: "openai_api_key",
            activeVoice = p[keyVoice] ?: "af_nova",
            speculativeDraftEnabled = p[keySpec] ?: true,
            openClPrefillEnabled = p[keyOpenCl] ?: true,
            adBlockEnabled = p[keyAdBlock] ?: true,
            agenticOverlayActive = p[keyOverlay] ?: false,
        )
    }

    suspend fun setOnboardingComplete(done: Boolean) = updateBool(keyDone, done)
    suspend fun setModelsFolderUri(uri: String) = updateString(keyModels, uri)
    suspend fun setExportFolderUri(uri: String) = updateString(keyExport, uri)
    suspend fun setRouterMode(mode: String) = updateString(keyRouter, mode)
    suspend fun setActiveVoice(voiceId: String) = updateString(keyVoice, voiceId)
    suspend fun setSpeculativeDraft(enabled: Boolean) = updateBool(keySpec, enabled)
    suspend fun setOpenClPrefill(enabled: Boolean) = updateBool(keyOpenCl, enabled)
    suspend fun setAdBlockEnabled(enabled: Boolean) = updateBool(keyAdBlock, enabled)
    suspend fun setAgenticOverlay(active: Boolean) = updateBool(keyOverlay, active)

    suspend fun setPrimaryModel(uri: String, name: String) {
        context.forgePrefs.edit {
            it[keyPrimaryModelUri] = uri.trim()
            it[keyPrimaryModelName] = name.trim()
        }
    }

    suspend fun setDraftModel(uri: String, name: String) {
        context.forgePrefs.edit {
            it[keyDraftModelUri] = uri.trim()
            it[keyDraftModelName] = name.trim()
        }
    }

    suspend fun setOnlineConfig(endpoint: String, model: String, alias: String) {
        context.forgePrefs.edit {
            it[keyEndpoint] = endpoint.trim()
            it[keyModel] = model.trim()
            it[keyAlias] = KeystoreVaultManager.sanitizeAlias(alias)
        }
    }

    private suspend fun updateBool(key: androidx.datastore.preferences.core.Preferences.Key<Boolean>, value: Boolean) {
        context.forgePrefs.edit { it[key] = value }
    }

    private suspend fun updateString(key: androidx.datastore.preferences.core.Preferences.Key<String>, value: String) {
        context.forgePrefs.edit { it[key] = value }
    }
}
