package com.scheduleplan.data.prefs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** API Key 密文存储：密钥只存在 Android Keystore，SharedPreferences 仅保存 IV 与密文。 */
@Singleton
class SecureApiKeyStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun read(provider: String = "deepseek"): String? = runCatching {
        val suffix = provider.safeSuffix()
        val ivText = preferences.getString("${KEY_IV}_$suffix", null)
            ?: if (provider == "deepseek") preferences.getString(KEY_IV, null) else null
        val cipherText = preferences.getString("${KEY_CIPHERTEXT}_$suffix", null)
            ?: if (provider == "deepseek") preferences.getString(KEY_CIPHERTEXT, null) else null
        val iv = ivText?.decodeBase64() ?: return null
        val encrypted = cipherText?.decodeBase64() ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_LENGTH_BITS, iv))
        cipher.doFinal(encrypted).toString(Charsets.UTF_8)
    }.getOrNull()

    fun write(value: String, provider: String = "deepseek") {
        if (value.isBlank()) {
            clear(provider)
            return
        }
        val suffix = provider.safeSuffix()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(value.trim().toByteArray(Charsets.UTF_8))
        preferences.edit()
            .putString("${KEY_IV}_$suffix", cipher.iv.encodeBase64())
            .putString("${KEY_CIPHERTEXT}_$suffix", encrypted.encodeBase64())
            .also {
                if (provider == "deepseek") it.remove(KEY_IV).remove(KEY_CIPHERTEXT)
            }
            .apply()
    }

    fun clear(provider: String = "deepseek") {
        val suffix = provider.safeSuffix()
        preferences.edit()
            .remove("${KEY_IV}_$suffix")
            .remove("${KEY_CIPHERTEXT}_$suffix")
            .also {
                if (provider == "deepseek") it.remove(KEY_IV).remove(KEY_CIPHERTEXT)
            }
            .apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun String.safeSuffix(): String = lowercase().filter { it.isLetterOrDigit() }.ifBlank { "default" }
    private fun ByteArray.encodeBase64(): String = Base64.encodeToString(this, Base64.NO_WRAP)
    private fun String.decodeBase64(): ByteArray = Base64.decode(this, Base64.NO_WRAP)

    private companion object {
        const val PREFERENCES_NAME = "ai_direct_secure"
        const val KEY_IV = "api_key_iv"
        const val KEY_CIPHERTEXT = "api_key_ciphertext"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "schedule_plan_ai_direct_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_LENGTH_BITS = 128
    }
}
