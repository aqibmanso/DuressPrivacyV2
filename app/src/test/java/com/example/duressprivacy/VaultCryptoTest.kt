package com.example.duressprivacy

import com.example.duressprivacy.VaultCrypto.hexToBytesOrNull
import com.example.duressprivacy.VaultCrypto.toHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class VaultCryptoTest {

    @Test
    fun pinDerivationAndVerificationSucceedsForMatchingPin() {
        val salt = VaultCrypto.generateSalt(SecureRandom())
        val hash = VaultCrypto.deriveKey("123456".toCharArray(), salt, iterations = 1_000)

        assertEquals(32, hash.size)
        assertTrue(VaultCrypto.verifyPin("123456".toCharArray(), salt.toHex(), hash.toHex(), iterations = 1_000))
        assertFalse(VaultCrypto.verifyPin("123457".toCharArray(), salt.toHex(), hash.toHex(), iterations = 1_000))
    }

    @Test
    fun verifyPinRejectsMalformedInputsSafely() {
        assertFalse(VaultCrypto.verifyPin("123456".toCharArray(), null, null, iterations = 1_000))
        assertFalse(VaultCrypto.verifyPin("123456".toCharArray(), "", "abcd", iterations = 1_000))
        assertFalse(VaultCrypto.verifyPin("123456".toCharArray(), "zz", "abcd", iterations = 1_000))
        assertFalse(VaultCrypto.verifyPin("123456".toCharArray(), "abc", "abcd", iterations = 1_000))
    }

    @Test
    fun hexRoundTripAndInvalidHandling() {
        val original = byteArrayOf(0x00, 0x0f, 0x7f, 0x80.toByte(), 0xff.toByte())
        val hex = original.toHex()
        assertEquals("000f7f80ff", hex)
        assertArrayEquals(original, hex.hexToBytesOrNull())
        assertNull("".hexToBytesOrNull())
        assertNull("abc".hexToBytesOrNull())
        assertNull("gg".hexToBytesOrNull())
    }

    @Test
    fun validateSetupPinsEnforcesRules() {
        assertNull(VaultCrypto.validateSetupPins("123456", "123456", "654321"))
        assertNotNull(VaultCrypto.validateSetupPins("12345", "12345", "654321"))
        assertNotNull(VaultCrypto.validateSetupPins("123456", "123457", "654321"))
        assertNotNull(VaultCrypto.validateSetupPins("123456", "123456", "123456"))
        assertNotNull(VaultCrypto.validateSetupPins("12345a", "12345a", "654321"))
        assertNotNull(VaultCrypto.validateSetupPins("123456", "123456", "999"))
    }

    @Test
    fun validateChangePinsRequiresMatchingConfirmations() {
        assertNull(VaultCrypto.validateChangePins("111111", "111111", "222222", "222222"))
        assertNotNull(VaultCrypto.validateChangePins("111111", "111112", "222222", "222222"))
        assertNotNull(VaultCrypto.validateChangePins("111111", "111111", "222222", "222223"))
        assertNotNull(VaultCrypto.validateChangePins("111111", "111111", "111111", "111111"))
    }

    @Test
    fun sanitizeDisplayNameStripsUnsafeCharsAndFallsBack() {
        assertEquals("Private file", VaultCrypto.sanitizeDisplayName(null))
        assertEquals("Private file", VaultCrypto.sanitizeDisplayName("   \n\t  "))
        assertEquals("tax return.pdf", VaultCrypto.sanitizeDisplayName("  tax\nreturn.pdf  "))
        assertEquals(".. dir secret.jpg", VaultCrypto.sanitizeDisplayName("../dir/secret.jpg"))
        val longName = "a".repeat(150)
        assertEquals(100, VaultCrypto.sanitizeDisplayName(longName).length)
    }

    @Test
    fun formatBytesProducesHumanReadableSizes() {
        assertEquals("0 B", VaultCrypto.formatBytes(0))
        assertEquals("0 B", VaultCrypto.formatBytes(-5))
        assertEquals("512 B", VaultCrypto.formatBytes(512))
        assertEquals("1.0 KB", VaultCrypto.formatBytes(1024))
        assertEquals("1.5 MB", VaultCrypto.formatBytes((1.5 * 1024 * 1024).toLong()))
        assertEquals("250 KB", VaultCrypto.formatBytes(250L * 1024))
    }
}
