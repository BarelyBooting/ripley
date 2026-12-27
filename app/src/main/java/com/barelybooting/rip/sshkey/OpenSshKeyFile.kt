package com.barelybooting.rip.sshkey

import com.barelybooting.rip.transport.LOGIN_KEY_TYPE
import com.jcraft.jsch.jbcrypt.BCrypt
import java.nio.ByteBuffer
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Why a key file was not imported. The words are in SshKeyText; none of them repeats file contents. */
enum class KeyFileProblem { TOO_LARGE, NOT_A_KEY, PUBLIC_KEY, OLD_FORMAT, NOT_ED25519, DAMAGED, UNSUPPORTED_ENCRYPTION, WRONG_PASSPHRASE }

/** The outcome of reading a key file. Plain classes, so a seed is never part of a generated toString(). */
internal sealed interface KeyFileResult {
    /** [seed] belongs to the caller, who wipes it. */
    class Key(val seed: ByteArray) : KeyFileResult
    data object NeedsPassphrase : KeyFileResult
    class Refused(val problem: KeyFileProblem) : KeyFileResult
}

/**
 * Reads an OpenSSH private key file ("BEGIN OPENSSH PRIVATE KEY", what ssh-keygen writes) holding one Ed25519 key.
 * The file is untrusted: its size, every length in it and the bcrypt work factor are bounded, and the public key in
 * it must be the one its private key produces. The key type is checked before a passphrase is asked for.
 *
 * Own parser rather than JSch's KeyPair.load: that one accepts many formats, does not bound the work factor, and
 * needs JSch's process-wide Ed25519 class, which Android below API 33 lacks. bcrypt comes from the JSch jar and AES
 * from the platform. It works on byte arrays, not strings, so what it decodes can be wiped.
 */
internal object OpenSshKeyFile {
    /** An Ed25519 key file is about 400 bytes, encrypted about 460. */
    const val MAX_FILE_BYTES = 16 * 1024

    /** ssh-keygen uses 16 or 24 by default. The cost is linear and 100 takes seconds on a phone; a hostile file could ask for billions. */
    const val MAX_ROUNDS = 256

    private const val MAX_SALT = 64

    // Built from parts, so this source file does not itself look like a private key to secret scanners.
    private const val NAME = "OPENSSH PRIVATE KEY-----"
    private val BEGIN = "-----BEGIN $NAME".toByteArray(Charsets.US_ASCII)
    private val END = "-----END $NAME".toByteArray(Charsets.US_ASCII)
    private val MAGIC = "openssh-key-v1\u0000".toByteArray(Charsets.US_ASCII)

    private class Refusal(val problem: KeyFileProblem) : Exception()

    fun read(file: ByteArray, passphrase: ByteArray? = null): KeyFileResult {
        if (file.size > MAX_FILE_BYTES) return KeyFileResult.Refused(KeyFileProblem.TOO_LARGE)
        var body: ByteArray? = null
        return try {
            body = decodeArmor(file)
            parse(body, passphrase)
        } catch (e: Refusal) {
            KeyFileResult.Refused(e.problem)
        } catch (e: Exception) {
            // Any other failure while reading untrusted bytes. The exception is dropped: it could quote the input.
            KeyFileResult.Refused(KeyFileProblem.DAMAGED)
        } finally {
            body?.fill(0)
        }
    }

    private fun decodeArmor(file: ByteArray): ByteArray {
        val start = indexOf(file, BEGIN, 0)
        if (start < 0) throw Refusal(otherKind(file))
        val from = start + BEGIN.size
        val end = indexOf(file, END, from)
        if (end < 0) throw Refusal(KeyFileProblem.DAMAGED)
        val text = file.copyOfRange(from, end)
        return try {
            // The MIME decoder skips line breaks.
            Base64.getMimeDecoder().decode(text)
        } finally {
            text.fill(0)
        }
    }

    /** Names the common wrong picks, so the message can say what to do. */
    private fun otherKind(file: ByteArray): KeyFileProblem {
        fun has(s: String) = indexOf(file, s.toByteArray(Charsets.US_ASCII), 0) >= 0
        return when {
            has("PRIVATE KEY-----") || has("PuTTY-User-Key-File") -> KeyFileProblem.OLD_FORMAT
            has("ssh-ed25519 ") || has("ssh-rsa ") || has("ecdsa-sha2-") || has("BEGIN SSH2 PUBLIC KEY") ||
                has("BEGIN PUBLIC KEY") -> KeyFileProblem.PUBLIC_KEY
            else -> KeyFileProblem.NOT_A_KEY
        }
    }

    private fun parse(body: ByteArray, passphrase: ByteArray?): KeyFileResult {
        val r = Reader(body)
        if (!r.bytes(MAGIC.size).contentEquals(MAGIC)) throw Refusal(KeyFileProblem.DAMAGED)
        val cipher = r.text()
        val kdf = r.text()
        val kdfOptions = r.string()
        if (r.int() != 1) throw Refusal(KeyFileProblem.DAMAGED)
        val outer = Reader(r.string())
        if (outer.text() != LOGIN_KEY_TYPE) throw Refusal(KeyFileProblem.NOT_ED25519)
        val outerPublic = outer.string()
        val sealed = r.string()
        if (cipher == "none" && kdf == "none") return privatePart(sealed, outerPublic, encrypted = false)

        val transformation = when (cipher) {
            "aes256-ctr" -> "AES/CTR/NoPadding"
            "aes256-cbc" -> "AES/CBC/NoPadding"
            else -> throw Refusal(KeyFileProblem.UNSUPPORTED_ENCRYPTION)
        }
        if (kdf != "bcrypt") throw Refusal(KeyFileProblem.UNSUPPORTED_ENCRYPTION)
        val options = Reader(kdfOptions)
        val salt = options.string()
        val rounds = options.int()
        if (salt.isEmpty() || salt.size > MAX_SALT) throw Refusal(KeyFileProblem.DAMAGED)
        if (rounds !in 1..MAX_ROUNDS) throw Refusal(KeyFileProblem.UNSUPPORTED_ENCRYPTION)
        if (passphrase == null || passphrase.isEmpty()) return KeyFileResult.NeedsPassphrase

        val keyAndIv = ByteArray(32 + 16)
        var plain: ByteArray? = null
        try {
            BCrypt().pbkdf(passphrase, salt, rounds, keyAndIv)
            val aes = Cipher.getInstance(transformation)
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyAndIv, 0, 32, "AES"), IvParameterSpec(keyAndIv, 32, 16))
            plain = aes.doFinal(sealed)
            return privatePart(plain, outerPublic, encrypted = true)
        } finally {
            keyAndIv.fill(0)
            plain?.fill(0)
        }
    }

    /** The two equal check numbers in front are how the format tells a wrong passphrase from a right one. */
    private fun privatePart(plain: ByteArray, outerPublic: ByteArray, encrypted: Boolean): KeyFileResult {
        val r = Reader(plain)
        if (r.int() != r.int()) throw Refusal(if (encrypted) KeyFileProblem.WRONG_PASSPHRASE else KeyFileProblem.DAMAGED)
        if (r.text() != LOGIN_KEY_TYPE) throw Refusal(KeyFileProblem.NOT_ED25519)
        val innerPublic = r.string()
        val seedAndPublic = r.string()
        try {
            if (seedAndPublic.size != 2 * Ed25519Key.SEED_BYTES) throw Refusal(KeyFileProblem.DAMAGED)
            val seed = seedAndPublic.copyOf(Ed25519Key.SEED_BYTES)
            // A file whose public key is not its private key's would show one key and log in with another.
            if (!Ed25519Key.publicBytes(seed).let { it.contentEquals(innerPublic) && it.contentEquals(outerPublic) }) {
                seed.fill(0)
                throw Refusal(KeyFileProblem.DAMAGED)
            }
            return KeyFileResult.Key(seed)
        } finally {
            seedAndPublic.fill(0)
        }
    }

    private fun indexOf(data: ByteArray, find: ByteArray, from: Int): Int =
        (from..data.size - find.size).firstOrNull { i -> find.indices.all { data[i + it] == find[it] } } ?: -1

    /** Length-checked reads. A length outside what is left is damage, never an allocation. */
    private class Reader(data: ByteArray) {
        private val b = ByteBuffer.wrap(data)

        fun int(): Int = b.int

        fun bytes(n: Int): ByteArray {
            if (n < 0 || n > b.remaining()) throw Refusal(KeyFileProblem.DAMAGED)
            return ByteArray(n).also { b.get(it) }
        }

        fun string(): ByteArray = bytes(int())
        fun text(): String = String(string(), Charsets.US_ASCII)
    }
}
