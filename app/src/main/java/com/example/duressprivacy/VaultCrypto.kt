package com.example.duressprivacy

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Pure JVM cryptographic, validation, and formatting helpers so they can be
 * exercised directly by unit tests without an Android runtime.
 */
object VaultCrypto {
    const val MIN_PIN_LENGTH = 6
    const val MAX_PIN_LENGTH = 32
    const val PBKDF2_ITERATIONS = 310_000
    const val PBKDF2_KEY_BITS = 256
    const val SALT_BYTES = 16
    const val VAULT_FORMAT_VERSION: Byte = 1

    fun generateSalt(random: SecureRandom = SecureRandom()): ByteArray =
        ByteArray(SALT_BYTES).also(random::nextBytes)

    fun deriveKey(
        pin: CharArray,
        salt: ByteArray,
        iterations: Int = PBKDF2_ITERATIONS
    ): ByteArray {
        val spec = PBEKeySpec(pin, salt, iterations, PBKDF2_KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun verifyPin(
        pin: CharArray,
        saltHex: String?,
        hashHex: String?,
        iterations: Int = PBKDF2_ITERATIONS
    ): Boolean {
        val salt = saltHex?.hexToBytesOrNull() ?: return false
        val expected = hashHex?.hexToBytesOrNull() ?: return false
        if (salt.isEmpty() || expected.isEmpty()) return false
        return runCatching {
            val derived = deriveKey(pin, salt, iterations)
            try {
                MessageDigest.isEqual(derived, expected)
            } finally {
                derived.fill(0)
            }
        }.getOrDefault(false)
    }

    fun isValidPinFormat(pin: String): Boolean =
        pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all(Char::isDigit)

    fun validateSetupPins(normal: String, confirmNormal: String, duress: String): String? = when {
        !isValidPinFormat(normal) ->
            "Normal PIN must be $MIN_PIN_LENGTH–$MAX_PIN_LENGTH digits."
        normal != confirmNormal ->
            "Normal PIN confirmation does not match."
        !isValidPinFormat(duress) ->
            "Duress PIN must be $MIN_PIN_LENGTH–$MAX_PIN_LENGTH digits."
        normal == duress ->
            "Normal PIN and duress PIN must be different."
        else -> null
    }

    fun validateChangePins(
        newNormal: String,
        confirmNormal: String,
        newDuress: String,
        confirmDuress: String
    ): String? = when {
        !isValidPinFormat(newNormal) ->
            "New normal PIN must be $MIN_PIN_LENGTH–$MAX_PIN_LENGTH digits."
        newNormal != confirmNormal ->
            "New normal PIN confirmation does not match."
        !isValidPinFormat(newDuress) ->
            "New duress PIN must be $MIN_PIN_LENGTH–$MAX_PIN_LENGTH digits."
        newDuress != confirmDuress ->
            "New duress PIN confirmation does not match."
        newNormal == newDuress ->
            "Normal PIN and duress PIN must be different."
        else -> null
    }

    fun sanitizeDisplayName(rawName: String?, maxLength: Int = 100): String {
        val cleaned = rawName
            ?.replace(Regex("[\\p{Cntrl}/\\\\]+"), " ")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        return if (cleaned.isEmpty()) "Private file" else cleaned.take(maxLength).trim()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unitIndex = -1
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return if (value >= 100.0) {
            "%.0f %s".format(java.util.Locale.US, value, units[unitIndex])
        } else {
            "%.1f %s".format(java.util.Locale.US, value, units[unitIndex])
        }
    }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    fun String.hexToBytesOrNull(): ByteArray? {
        if (isEmpty() || length % 2 != 0) return null
        val out = ByteArray(length / 2)
        for (i in out.indices) {
            val high = Character.digit(this[i * 2], 16)
            val low = Character.digit(this[i * 2 + 1], 16)
            if (high < 0 || low < 0) return null
            out[i] = ((high shl 4) or low).toByte()
        }
        return out
    }
}
