package com.v2ray.ang.vultr

import android.content.Context
import android.util.Base64
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/**
 * 首次创建实例时生成 RSA 3072 SSH 密钥，并把公钥登记到 Vultr。
 * 私钥用 Android Keystore 加密保存在本机。
 */
object SshKeyManager {
    private const val NAME_PREFIX = "proxygw-android-"

    data class PreparedKey(
        val name: String,
        val privateKeyPem: String,
        val sshKeyId: String
    )

    fun ensure(context: Context, apiKey: String): PreparedKey {
        var privateKey = SecurePrefs.getSecret(context, SecurePrefs.KEY_SSH_PRIVATE)
        var name = SecurePrefs.getString(context, SecurePrefs.KEY_SSH_NAME)
        if (privateKey.isNullOrBlank() || name.isNullOrBlank()) {
            val jsch = JSch()
            val pair = KeyPair.genKeyPair(jsch, KeyPair.RSA, 3072)
            val out = ByteArrayOutputStream()
            pair.writePrivateKey(out)
            pair.dispose()
            privateKey = String(out.toByteArray(), Charsets.UTF_8)
            name = NAME_PREFIX + randomSuffix()
            SecurePrefs.putSecret(context, SecurePrefs.KEY_SSH_PRIVATE, privateKey)
            SecurePrefs.putString(context, SecurePrefs.KEY_SSH_NAME, name)
            SecurePrefs.putString(context, SecurePrefs.KEY_SSH_ID, null)
        }

        val pem = privateKey ?: throw IllegalStateException("SSH 私钥生成失败")
        val keyName = name ?: throw IllegalStateException("SSH 密钥名称生成失败")

        val cachedId = SecurePrefs.getString(context, SecurePrefs.KEY_SSH_ID)
        if (!cachedId.isNullOrBlank()) {
            val exists = runCatching {
                VultrApi.getSshKeys(apiKey).any { it.id == cachedId }
            }.getOrDefault(false)
            if (exists) return PreparedKey(keyName, pem, cachedId)
        }

        val publicKey = derivePublicKey(pem, keyName)
        val created = VultrApi.createSshKey(apiKey, keyName, publicKey)
        val id = created.id ?: throw VultrApi.VultrException("Vultr 未返回 SSH Key ID")
        SecurePrefs.putString(context, SecurePrefs.KEY_SSH_ID, id)
        return PreparedKey(keyName, pem, id)
    }

    /** 读取用户导入的 Windows 版 SSH 私钥 */
    fun importedPrivateKey(context: Context): String? =
        SecurePrefs.getSecret(context, SecurePrefs.KEY_SSH_IMPORTED)

    fun hasImportedKey(context: Context): Boolean =
        !importedPrivateKey(context).isNullOrBlank()

    /** 导入私钥；成功返回 null，失败返回错误提示 */
    fun importPrivateKey(context: Context, content: String): String? {
        val pem = content.trim().replace("\r\n", "\n")
        if (pem.length < 100 || !pem.contains("PRIVATE KEY")) {
            return "私钥内容不正确，请选择 vultr_proxy_key 原文件"
        }
        val parsed = runCatching {
            val jsch = JSch()
            val pair = KeyPair.load(jsch, pem.toByteArray(), null)
            pair.dispose()
        }.isSuccess
        if (!parsed) return "无法识别该私钥格式，请选择 vultr_proxy_key 原文件"
        SecurePrefs.putSecret(context, SecurePrefs.KEY_SSH_IMPORTED, pem)
        if (importedPrivateKey(context).isNullOrBlank()) {
            return "保存私钥失败，请重试"
        }
        return null
    }

    fun clearImportedKey(context: Context) {
        SecurePrefs.putSecret(context, SecurePrefs.KEY_SSH_IMPORTED, null)
    }

    private fun derivePublicKey(privateKey: String, comment: String): String {
        val jsch = JSch()
        val pair = KeyPair.load(jsch, privateKey.toByteArray(), null)
        val blob = pair.publicKeyBlob
        pair.dispose()
        return "ssh-rsa " + Base64.encodeToString(blob, Base64.NO_WRAP) + " " + comment
    }

    private fun randomSuffix(): String {
        val bytes = ByteArray(4)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
