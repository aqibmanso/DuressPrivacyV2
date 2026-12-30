package com.example.duressprivacy

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.example.duressprivacy.VaultCrypto.toHex
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

data class VaultItem(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val encryptedBytes: Long,
    val addedAtMillis: Long,
    val file: File
)

data class VaultSummary(
    val itemCount: Int,
    val totalEncryptedBytes: Long
)

enum class UnlockResult {
    NORMAL,
    DURESS,
    INVALID
}

/**
 * Manages encrypted vault files, Android Keystore key lifecycle, and
 * PIN verifier preferences.
 */
class VaultStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val vaultDir: File
        get() = File(appContext.filesDir, VAULT_DIR_NAME)

    fun isInitialized(): Boolean =
        !prefs.getString("normal_hash", null).isNullOrEmpty() &&
            !prefs.getString("normal_salt", null).isNullOrEmpty() &&
            !prefs.getString("duress_hash", null).isNullOrEmpty() &&
            !prefs.getString("duress_salt", null).isNullOrEmpty()

    fun savePins(normalPin: CharArray, duressPin: CharArray) {
        try {
            val normalSalt = VaultCrypto.generateSalt()
            val duressSalt = VaultCrypto.generateSalt()
            val normalHash = VaultCrypto.deriveKey(normalPin, normalSalt)
            val duressHash = VaultCrypto.deriveKey(duressPin, duressSalt)
            try {
                prefs.edit()
                    .putString("normal_salt", normalSalt.toHex())
                    .putString("normal_hash", normalHash.toHex())
                    .putString("duress_salt", duressSalt.toHex())
                    .putString("duress_hash", duressHash.toHex())
                    .commit()
            } finally {
                normalHash.fill(0)
                duressHash.fill(0)
            }
        } finally {
            normalPin.fill('\u0000')
            duressPin.fill('\u0000')
        }
    }

    /**
     * Always evaluates both verifiers so normal and duress entries execute the
     * same PBKDF2 workload before returning.
     */
    fun verifyUnlockPin(pin: CharArray): UnlockResult {
        return try {
            val isDuress = VaultCrypto.verifyPin(
                pin,
                prefs.getString("duress_salt", null),
                prefs.getString("duress_hash", null)
            )
            val isNormal = VaultCrypto.verifyPin(
                pin,
                prefs.getString("normal_salt", null),
                prefs.getString("normal_hash", null)
            )
            when {
                isDuress -> UnlockResult.DURESS
                isNormal -> UnlockResult.NORMAL
                else -> UnlockResult.INVALID
            }
        } finally {
            pin.fill('\u0000')
        }
    }

    fun verifyNormalPin(pin: CharArray): Boolean = try {
        VaultCrypto.verifyPin(
            pin,
            prefs.getString("normal_salt", null),
            prefs.getString("normal_hash", null)
        )
    } finally {
        pin.fill('\u0000')
    }

    fun isFullWipeEnabled(): Boolean = prefs.getBoolean(KEY_FULL_WIPE, false)

    fun setFullWipeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FULL_WIPE, enabled).commit()
    }

    fun encryptIntoVault(contentResolver: ContentResolver, uri: Uri): VaultItem {
        val dir = vaultDir
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Unable to create encrypted vault directory")
        }

        val displayName = queryDisplayName(contentResolver, uri)
        val id = UUID.randomUUID().toString()
        val tempFile = File(dir, "$id.tmp")
        val destination = File(dir, "$id.vault")
        var totalPlainBytes = 0L
        var ivLength = 0

        try {
            val input = contentResolver.openInputStream(uri)
                ?: throw IOException("Cannot read selected file")

            input.use { source ->
                val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
                val iv = cipher.iv
                ivLength = iv.size
                if (ivLength !in 1..32) {
                    throw IOException("Unexpected IV length: $ivLength")
                }

                FileOutputStream(tempFile).use { raw ->
                    raw.write(byteArrayOf(VaultCrypto.VAULT_FORMAT_VERSION, ivLength.toByte()))
                    raw.write(iv)
                    CipherOutputStream(raw, cipher).use { encrypted ->
                        val buffer = ByteArray(IO_BUFFER_SIZE)
                        while (true) {
                            val read = source.read(buffer)
                            if (read == -1) break
                            encrypted.write(buffer, 0, read)
                            totalPlainBytes += read
                        }
                    }
                    raw.fd.sync()
                }
            }

            val minExpectedSize = 2L + ivLength + GCM_TAG_BYTES
            if (!tempFile.exists() || tempFile.length() < minExpectedSize) {
                throw IOException("Encrypted output was incomplete")
            }

            if (!tempFile.renameTo(destination)) {
                throw IOException("Could not finalize encrypted vault file")
            }

            val addedAt = System.currentTimeMillis()
            prefs.edit()
                .putString("name_$id", displayName)
                .putLong("size_$id", totalPlainBytes)
                .putLong("added_$id", addedAt)
                .commit()

            return VaultItem(
                id = id,
                name = displayName,
                sizeBytes = totalPlainBytes,
                encryptedBytes = destination.length(),
                addedAtMillis = addedAt,
                file = destination
            )
        } catch (e: Exception) {
            tempFile.delete()
            destination.delete()
            throw e
        }
    }

    fun listVaultItems(): List<VaultItem> {
        val dir = vaultDir
        if (!dir.exists()) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.extension == "vault" }
            ?.map { file ->
                val id = file.nameWithoutExtension
                val name = prefs.getString("name_$id", "Encrypted file") ?: "Encrypted file"
                val size = if (prefs.contains("size_$id")) prefs.getLong("size_$id", file.length()) else file.length()
                val added = if (prefs.contains("added_$id")) prefs.getLong("added_$id", file.lastModified()) else file.lastModified()
                VaultItem(
                    id = id,
                    name = name,
                    sizeBytes = size,
                    encryptedBytes = file.length(),
                    addedAtMillis = added,
                    file = file
                )
            }
            ?.sortedByDescending { it.addedAtMillis }
            ?: emptyList()
    }

    fun getVaultSummary(): VaultSummary {
        val items = listVaultItems()
        return VaultSummary(
            itemCount = items.size,
            totalEncryptedBytes = items.sumOf { it.encryptedBytes }
        )
    }

    fun deleteItem(item: VaultItem): Boolean {
        val deleted = !item.file.exists() || item.file.delete()
        if (deleted) {
            prefs.edit()
                .remove("name_${item.id}")
                .remove("size_${item.id}")
                .remove("added_${item.id}")
                .commit()
        }
        return deleted
    }

    fun wipeVaultAndKeys() {
        runCatching { vaultDir.deleteRecursively() }
        runCatching {
            appContext.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        }
        runCatching {
            val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (store.containsAlias(KEY_ALIAS)) {
                store.deleteEntry(KEY_ALIAS)
            }
        }
        prefs.edit().clear().commit()
    }

    private fun queryDisplayName(contentResolver: ContentResolver, uri: Uri): String {
        var rawName: String? = null
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) rawName = cursor.getString(index)
                }
            }
        }
        return VaultCrypto.sanitizeDisplayName(rawName)
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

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
        private const val PREFS_NAME = "duress_v2"
        private const val VAULT_DIR_NAME = "encrypted_vault"
        private const val KEY_ALIAS = "duress_vault_aes_key"
        private const val KEY_FULL_WIPE = "full_wipe_enabled"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IO_BUFFER_SIZE = 8192
        private const val GCM_TAG_BYTES = 16L
    }
}
