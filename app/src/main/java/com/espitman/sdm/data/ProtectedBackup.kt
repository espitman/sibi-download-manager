package com.espitman.sdm.data

import com.espitman.sdm.domain.LinkArchive
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** A version fixes the encoding, PBKDF2 cost, salt, nonce and tag sizes. */
internal object ProtectedBackup {
    private const val PREFIX = "{\"sdmEncryptedV1\":\""
    private const val END = "\"}"
    private val random = SecureRandom()
    fun encrypted(text: String) = text.startsWith(PREFIX)

    fun validate(password: String, confirmation: String) {
        require(password.length >= 8) { "Use at least 8 characters" }
        require(password == confirmation) { "Passwords don’t match" }
    }

    private fun cipher(password: String, header: ByteArray, mode: Int): Cipher {
        val spec = PBEKeySpec(password.toCharArray(), header.copyOf(16), 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, header, 16, 12))
                updateAAD(PREFIX.toByteArray())
            }
        } finally { key.fill(0) }
    }

    fun seal(text: String, password: String): String {
        validate(password, password)
        val header = ByteArray(28).also(random::nextBytes)
        val bytes = cipher(password, header, Cipher.ENCRYPT_MODE).doFinal(text.toByteArray())
        val result = PREFIX + Base64.getEncoder().encodeToString(header + bytes) + END
        require(result.length <= LinkArchive.MAX_FILE_BYTES) { "Encrypted backup exceeds 5 MB" }
        return result
    }

    fun open(text: String, password: String): String {
        try {
            require(text.length <= LinkArchive.MAX_FILE_BYTES && encrypted(text) && text.endsWith(END))
            val payload = text.substring(PREFIX.length, text.length - END.length)
            val bytes = Base64.getDecoder().decode(payload)
            require(bytes.size >= 44 && Base64.getEncoder().encodeToString(bytes) == payload)
            return cipher(password, bytes.copyOf(28), Cipher.DECRYPT_MODE)
                .doFinal(bytes, 28, bytes.size - 28).decodeToString(throwOnInvalidSequence = true)
        } catch (_: Exception) {
            throw IllegalArgumentException("Incorrect password or damaged backup")
        }
    }
}
