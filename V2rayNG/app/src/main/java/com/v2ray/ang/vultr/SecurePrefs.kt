package com.v2ray.ang.vultr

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
 * 敏感数据（Vultr API Key、SSH 私钥）用 Android Keystore 的 AES-GCM 加密后落盘，
 * SharedPreferences 里只保存 IV + 密文的 Base64。
 */
object SecurePrefs {
    private const val PREF = "vultr_console"
    private const val KEY_ALIAS = "vultr_console_aes"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12

    const val KEY_API = "api_key"
    const val KEY_SSH_PRIVATE = "ssh_private"
    const val KEY_SSH_IMPORTED = "ssh_private_imported"
    const val KEY_SSH_ID = "ssh_key_id"
    const val KEY_SSH_NAME = "ssh_key_name"
    const val KEY_REGION = "region"
    const val KEY_AUTO_START = "auto_start"
    const val KEY_REMIND_EXIT = "remind_exit"

    fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun getApiKey(context: Context): String? = getSecret(context, KEY_API)

    fun setApiKey(context: Context, value: String?) = putSecret(context, KEY_API, value)

    fun getSecret(context: Context, name: String): String? {
        val raw = prefs(context).getString(name, null) ?: return null
        return try {
            decrypt(raw)
        } catch (_: Exception) {
            null
        }
    }

    fun putSecret(context: Context, name: String, value: String?) {
        if (value.isNullOrBlank()) {
            prefs(context).edit().remove(name).apply()
            return
        }
        try {
            prefs(context).edit().putString(name, encrypt(value)).apply()
        } catch (_: Exception) {
            // 加密失败时不落盘，避免明文泄露
        }
    }

    fun getString(context: Context, name: String): String? = prefs(context).getString(name, null)

    fun putString(context: Context, name: String, value: String?) {
        prefs(context).edit().apply {
            if (value.isNullOrBlank()) remove(name) else putString(name, value)
        }.apply()
    }

    fun getBool(context: Context, name: String): Boolean =
        prefs(context).getBoolean(name, false)

    fun putBool(context: Context, name: String, value: Boolean) {
        prefs(context).edit().putBoolean(name, value).apply()
    }

    fun clearAll(context: Context) {
        prefs(context).edit().clear().apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val data = Base64.decode(encoded, Base64.NO_WRAP)
        require(data.size > IV_LENGTH) { "bad cipher text" }
        val iv = data.copyOfRange(0, IV_LENGTH)
        val body = data.copyOfRange(IV_LENGTH, data.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(body), Charsets.UTF_8)
    }
}
