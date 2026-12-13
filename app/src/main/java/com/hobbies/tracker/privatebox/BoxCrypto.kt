package com.hobbies.tracker.privatebox

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * P4-12b (D159): the small crypto pieces of the private box. Pure JVM (javax.crypto, no new library), unit tested.
 * - AES-256-GCM with a fresh random 96-bit nonce for every encryption and caller-given additional data (AAD).
 * - HKDF-SHA256 (RFC 5869; written from HMAC because Android has no built-in HKDF; checked against the RFC vectors).
 * - The recovery code: 160 random bits in Crockford Base32 (8 groups of 4) plus a 4-character check group computed from
 *   the code itself (never from the box key), so a typing mistake is caught before anything is decrypted.
 */
object BoxCrypto {
    const val KEY_BYTES = 32
    const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private val rnd = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also { rnd.nextBytes(it) }

    /** nonce (12 bytes) followed by the ciphertext with its 16-byte tag. */
    fun seal(key: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray {
        require(key.size == KEY_BYTES) { "bad key size" }
        val nonce = random(NONCE_BYTES)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        c.updateAAD(aad)
        return nonce + c.doFinal(plain)
    }

    /** The plain bytes, or null when the key, the additional data or the bytes don't match (the tag fails). */
    fun open(key: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? {
        if (key.size != KEY_BYTES || sealed.size < NONCE_BYTES + TAG_BITS / 8) return null
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES))
            c.updateAAD(aad)
            c.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
        }.getOrNull()
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(if (key.isEmpty()) ByteArray(32) else key, "HmacSHA256")) }.doFinal(data)

    /** HKDF-SHA256 (RFC 5869): extract with [salt], expand with [info] to [length] bytes. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32)
        val prk = hmac(salt, ikm)
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < length) {
            t = hmac(prk, t + info + byteArrayOf(i.toByte()))
            out.write(t)
            i++
        }
        return out.toByteArray().copyOf(length)
    }

    fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
    fun sha256Hex(b: ByteArray): String = hex(sha256(b))

    /** A new random id: [bytes] random bytes as lower-case hex. */
    fun newId(bytes: Int = 16): String = hex(random(bytes))
}

/** The recovery code (option A of D159). Never stored: shown once, typed back, used, forgotten. */
object RecoveryCode {
    /** Crockford Base32: no I, L, O, U (look-alikes and accidental words). */
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val GROUPS = 8
    const val GROUP_LEN = 4
    const val BITS = GROUPS * GROUP_LEN * 5 // 160

    /** A fresh code: 20 random bytes. */
    fun newSecret(): ByteArray = BoxCrypto.random(BITS / 8)

    private fun encode(bytes: ByteArray): String {
        val sb = StringBuilder()
        var buffer = 0; var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff); bits += 8
            while (bits >= 5) { sb.append(ALPHABET[(buffer shr (bits - 5)) and 31]); bits -= 5 }
        }
        if (bits > 0) sb.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }

    private fun decode(chars: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0; var bits = 0
        for (ch in chars) {
            val v = ALPHABET.indexOf(ch).takeIf { it >= 0 } ?: return null
            buffer = (buffer shl 5) or v; bits += 5
            if (bits >= 8) { out.write((buffer shr (bits - 8)) and 0xff); bits -= 8 }
        }
        return out.toByteArray()
    }

    /** The 4-character check group: from the code's own bytes only (never from the box key). */
    private fun check(secret: ByteArray): String =
        encode(BoxCrypto.sha256("hobbies-box-code-check-v1".toByteArray() + secret)).take(GROUP_LEN)

    /** "ABCD-EFGH-…-WXYZ CHK1": the 8 groups, then the check group. */
    fun format(secret: ByteArray): String {
        require(secret.size == BITS / 8)
        val body = encode(secret)
        return body.chunked(GROUP_LEN).joinToString("-") + " " + check(secret)
    }

    /** The groups as the owner sees them (8 code groups, then the check group). */
    fun groups(secret: ByteArray): List<String> = encode(secret).chunked(GROUP_LEN) + check(secret)

    sealed interface Parsed {
        data class Ok(val secret: ByteArray) : Parsed
        /** Wrong length or characters, or the check group doesn't match: a typing mistake. */
        data object Mistyped : Parsed
    }

    /**
     * Reads a typed code: spaces, dashes and case don't matter; Crockford look-alikes are read as meant
     * (O → 0, I and L → 1). The last 4 characters are the check group.
     */
    fun parse(typed: String): Parsed {
        val clean = typed.uppercase().filter { it.isLetterOrDigit() }
            .map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }.joinToString("")
        if (clean.length != GROUPS * GROUP_LEN + GROUP_LEN) return Parsed.Mistyped
        val secret = decode(clean.take(GROUPS * GROUP_LEN))?.takeIf { it.size == BITS / 8 } ?: return Parsed.Mistyped
        return if (check(secret) == clean.takeLast(GROUP_LEN)) Parsed.Ok(secret) else Parsed.Mistyped
    }

    /** The recovery key R that wraps the box key: HKDF-SHA256(code, salt = box id, info = "hobbies-box-recovery-v1"). */
    fun recoveryKey(secret: ByteArray, boxId: String): ByteArray =
        BoxCrypto.hkdf(secret, boxId.toByteArray(), "hobbies-box-recovery-v1".toByteArray(), BoxCrypto.KEY_BYTES)
}
