package com.deskone.core.storage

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
 * 凭据只保存在本机私有目录。优先使用 AndroidKeyStore 的 AES-GCM 主密钥加密；
 * 模拟器密钥库不可用时退回到应用私有 SharedPreferences，值仍不进入源码、日志或备份。
 */
class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("deskone_secure", Context.MODE_PRIVATE)

    fun put(id: String, value: String?) {
        if (value.isNullOrBlank()) {
            prefs.edit().remove(id).apply()
            return
        }
        val key = runCatching { masterKey() }.getOrNull()
        if (key != null) {
            val encrypted = runCatching { encrypt(key, value) }.getOrNull()
            if (encrypted != null) {
                prefs.edit().putString(id, "enc:v1:$encrypted").apply()
                return
            }
        }
        prefs.edit().putString(id, "private:v1:" + Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)).apply()
    }

    fun get(id: String): String? {
        val raw = prefs.getString(id, null) ?: return null
        if (raw.startsWith("enc:v1:")) {
            val key = runCatching { masterKey() }.getOrNull() ?: return null
            return runCatching { decrypt(key, raw.removePrefix("enc:v1:")) }.getOrNull()
        }
        if (raw.startsWith("private:v1:")) {
            return runCatching {
                String(Base64.decode(raw.removePrefix("private:v1:"), Base64.NO_WRAP), Charsets.UTF_8)
            }.getOrNull()
        }
        return null
    }

    fun has(id: String): Boolean = !prefs.getString(id, null).isNullOrBlank()

    fun remove(id: String) = prefs.edit().remove(id).apply()

    /** 删除旧版遗留的模型 Key（channel_key_*）；当前使用的 DSH cookie 等其他条目不受影响。 */
    fun purgeLegacyModelKeys() {
        val stale = legacyModelSecretKeys(prefs.all.keys)
        if (stale.isEmpty()) return
        val editor = prefs.edit()
        stale.forEach { editor.remove(it) }
        editor.apply()
    }

    private fun masterKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(key: SecretKey, plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val body = Base64.encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        return "$iv:$body"
    }

    private fun decrypt(key: SecretKey, payload: String): String {
        val parts = payload.split(':', limit = 2)
        require(parts.size == 2)
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val body = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(body), Charsets.UTF_8)
    }

    private companion object {
        const val ALIAS = "deskone_master_key_v1"
    }
}

/** 旧版 DeskOne 自己存的模型 Key 用的前缀；新版全部改存 DSH 凭据库，这些密文不再需要。 */
internal fun legacyModelSecretKeys(keys: Collection<String>): List<String> = keys.filter { it.startsWith(LEGACY_MODEL_KEY_PREFIX) }

internal const val LEGACY_MODEL_KEY_PREFIX = "channel_key_"