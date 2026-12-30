package com.example.duressprivacy

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SosSettings(
    val contactName: String = "",
    val phoneNumber: String = "",
    val customMessage: String = "I may be in danger. Please contact me and check my location.",
    val testMode: Boolean = true
)

/**
 * Stores SOS recipient details as AES-256-GCM ciphertext using a non-exportable
 * Android Keystore key. Test mode is enabled by default.
 */
class EmergencySosStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun load(): SosSettings {
        val encoded = prefs.getString(KEY_SETTINGS, null) ?: return SosSettings()
        return runCatching {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            require(packed.size > IV_BYTES + TAG_BYTES)
            val iv = packed.copyOfRange(0, IV_BYTES)
            val ciphertext = packed.copyOfRange(IV_BYTES, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            val raw = cipher.doFinal(ciphertext).toString(StandardCharsets.UTF_8)
            val parts = raw.split('\n')
            require(parts.size == 4)
            SosSettings(
                contactName = decodeField(parts[0]),
                phoneNumber = decodeField(parts[1]),
                customMessage = decodeField(parts[2]),
                testMode = parts[3] == "1"
            )
        }.getOrDefault(SosSettings())
    }

    @Synchronized
    fun save(settings: SosSettings) {
        val raw = listOf(
            encodeField(settings.contactName),
            encodeField(settings.phoneNumber),
            encodeField(settings.customMessage),
            if (settings.testMode) "1" else "0"
        ).joinToString("\n")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(raw.toByteArray(StandardCharsets.UTF_8))
        val packed = cipher.iv + encrypted
        check(prefs.edit().putString(KEY_SETTINGS, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()) {
            "Could not save encrypted SOS settings"
        }
    }

    private fun encodeField(value: String): String =
        Base64.encodeToString(value.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)

    private fun decodeField(value: String): String =
        String(Base64.decode(value, Base64.NO_WRAP), StandardCharsets.UTF_8)

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val PREFS = "duress_emergency_sos"
        private const val KEY_SETTINGS = "encrypted_settings"
        private const val KEY_ALIAS = "duress_sos_settings_key"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 16
    }
}
