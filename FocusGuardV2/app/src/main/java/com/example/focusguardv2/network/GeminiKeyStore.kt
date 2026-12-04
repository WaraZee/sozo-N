package com.example.focusguardv2.network

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class GeminiKeyStore(context: Context) {
    private val preferences = context.getSharedPreferences("gemini_credentials", Context.MODE_PRIVATE)

    fun isConfigured() = preferences.contains(ENTRY)

    // このエントリーが存在するのは、操作者が課金未設定の無料枠を確認して保存した場合のみ。
    fun read(): String? {
        val encrypted = preferences.getString(ENTRY, null) ?: return null
        val (iv, payload) = encrypted.split(':', limit = 2)
        val key = keyStore().getKey(ALIAS, null) as? SecretKey ?: error("Gemini encryption key missing")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        return String(cipher.doFinal(Base64.decode(payload, Base64.NO_WRAP)), Charsets.UTF_8)
    }

    fun save(key: String) {
        val existing = keyStore().getKey(ALIAS, null) as? SecretKey
        val secret = existing ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
            generateKey()
        }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, secret) }
        val bytes = key.toByteArray(Charsets.UTF_8)
        val ciphertext = try { cipher.doFinal(bytes) } finally { bytes.fill(0) }
        val encrypted = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        check(preferences.edit().putString(ENTRY, encrypted).commit())
    }

    fun delete() {
        check(preferences.edit().remove(ENTRY).commit())
        keyStore().deleteEntry(ALIAS)
    }

    private fun keyStore() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ENTRY = "encrypted_api_key"
        const val ALIAS = "focusguard_gemini_api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
