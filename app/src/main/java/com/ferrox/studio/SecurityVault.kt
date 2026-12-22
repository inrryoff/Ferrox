package com.ferrox.studio

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecurityVault(context: Context) {
    private val prefs = context.getSharedPreferences("ferrox_vault_enc", Context.MODE_PRIVATE)
    private val keyAlias = "ferrox_studio_master_aes256"
    private val payloadKey = "encrypted_kv_v1"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }

    private fun readMap(): MutableMap<String, String> {
        val encoded = prefs.getString(payloadKey, null) ?: return mutableMapOf()
        return runCatching {
            val parts = encoded.split(":", limit = 2)
            if (parts.size != 2) return mutableMapOf()
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            val plain = String(cipher.doFinal(ct), Charsets.UTF_8)
            val obj = JSONObject(plain)
            val out = mutableMapOf<String, String>()
            obj.keys().forEach { k -> out[k] = obj.optString(k, "") }
            out
        }.getOrDefault(mutableMapOf())
    }

    private fun writeMap(map: Map<String, String>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ct = cipher.doFinal(obj.toString().toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) +
            ":" +
            Base64.encodeToString(ct, Base64.NO_WRAP)
        prefs.edit().putString(payloadKey, encoded).apply()
    }

    fun listKeys(): List<String> = readMap().keys.sorted()
    fun get(key: String): String = readMap()[key] ?: ""

    fun put(key: String, value: String) {
        val clean = key.trim()
        if (clean.isEmpty()) return
        val map = readMap()
        map[clean] = value
        writeMap(map)
    }

    fun remove(key: String) {
        val map = readMap()
        map.remove(key)
        writeMap(map)
    }

    fun exportEnvJson(): String {
        val obj = JSONObject()
        readMap().forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    fun effectiveGeminiKey(): String {
        val stored = get("GEMINI_API_KEY").trim()
        if (stored.isNotEmpty()) return stored
        return BuildConfig.GEMINI_API_KEY.trim()
    }

    fun effectiveApiKeyFor(provider: AiProvider): String {
        if (provider == AiProvider.GEMINI) return effectiveGeminiKey()
        return get(provider.vaultKeyName).trim()
    }

    fun effectiveBaseUrlFor(provider: AiProvider): String {
        if (provider == AiProvider.CUSTOM) {
            return get("CUSTOM_AI_BASE_URL").trim().ifEmpty { provider.defaultBaseUrl }
        }
        return provider.defaultBaseUrl
    }

    fun isProviderConfigured(provider: AiProvider): Boolean {
        return when (provider) {
            AiProvider.CUSTOM -> get("CUSTOM_AI_BASE_URL").isNotBlank() || get(provider.vaultKeyName).isNotBlank()
            else -> effectiveApiKeyFor(provider).isNotBlank()
        }
    }

    fun listExternalApiSecrets(): List<String> = listKeys().filter { it !in INTERNAL_SECRET_KEYS }

    companion object {
        val INTERNAL_SECRET_KEYS = setOf(
            "GEMINI_API_KEY", "OPENAI_API_KEY", "ANTHROPIC_API_KEY",
            "OPENROUTER_API_KEY", "GROQ_API_KEY", "CUSTOM_AI_API_KEY",
            "CUSTOM_AI_BASE_URL", "GOOGLE_WEB_CLIENT_ID",
            "GITHUB_OAUTH_CLIENT_ID", "OAUTH_GITHUB_ACCESS_TOKEN"
        )
    }
}
