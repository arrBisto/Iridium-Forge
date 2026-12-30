package com.arrbisto.iridiumforge.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM vault storing secret bytes
 * separately from Room metadata. Callers reference secrets strictly via @sec:<alias>.
 */
class KeystoreVaultManager(context: Context) {
    private val prefs = context.getSharedPreferences("iridium_blind_vault", Context.MODE_PRIVATE)
    private val keyAlias = "iridium_forge_master_key_v1"

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keyStore.getKey(keyAlias, null)?.let { return it as SecretKey }

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    fun storeSecret(alias: String, secretPlaintext: String): Boolean {
        val cleanAlias = sanitizeAlias(alias)
        if (cleanAlias.isBlank() || secretPlaintext.isBlank()) return false
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
            val iv = cipher.iv
            val raw = secretPlaintext.toByteArray(Charsets.UTF_8)
            val encrypted = cipher.doFinal(raw)
            raw.fill(0)
            val payload = Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(encrypted, Base64.NO_WRAP)
            prefs.edit().putString(cleanAlias, payload).apply()
            true
        }.getOrDefault(false)
    }

    fun resolveForRequest(alias: String): String? {
        val cleanAlias = sanitizeAlias(alias.removePrefix("@sec:"))
        val payload = prefs.getString(cleanAlias, null) ?: return null
        val parts = payload.split(":")
        if (parts.size != 2) return null
        return runCatching {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    fun hasSecret(alias: String): Boolean = prefs.contains(sanitizeAlias(alias))

    fun deleteSecret(alias: String) {
        prefs.edit().remove(sanitizeAlias(alias)).apply()
    }

    companion object {
        fun sanitizeAlias(input: String): String =
            input.trim().lowercase().replace(Regex("[^a-z0-9_.-]"), "_")

        fun blindHandle(alias: String): String = "@sec:${sanitizeAlias(alias)}"
    }
}
