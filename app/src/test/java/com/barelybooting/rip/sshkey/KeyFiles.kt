package com.barelybooting.rip.sshkey

import com.barelybooting.rip.transport.sshStrings
import com.jcraft.jsch.jbcrypt.BCrypt
import java.nio.ByteBuffer
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Writes OpenSSH private key files for the tests from keys made at run time, so no private key is ever committed.
 * Every part can be spoiled, for the refusal tests.
 */
internal object KeyFiles {
    private const val NAME = "OPENSSH PRIVATE KEY-----"

    fun file(
        seed: ByteArray,
        passphrase: String? = null,
        cipher: String = "aes256-ctr",
        rounds: Int = 2,
        claimedRounds: Int = rounds,
        type: String = "ssh-ed25519",
        outerPublic: ByteArray = Ed25519Key.publicBytes(seed),
        innerPublic: ByteArray = Ed25519Key.publicBytes(seed),
        keys: Int = 1,
    ): ByteArray {
        val t = type.toByteArray()
        var inner = int(7) + int(7) + sshStrings(t, innerPublic, seed + innerPublic, "someone@somewhere".toByteArray())
        var pad = 1
        while (inner.size % 16 != 0) inner += (pad++).toByte()
        val salt = ByteArray(16) { it.toByte() }
        val options = if (passphrase == null) ByteArray(0) else sshStrings(salt) + int(claimedRounds)
        if (passphrase != null) {
            val k = ByteArray(48)
            BCrypt().pbkdf(passphrase.toByteArray(), salt, rounds, k)
            val aes = Cipher.getInstance(if (cipher == "aes256-cbc") "AES/CBC/NoPadding" else "AES/CTR/NoPadding")
            aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, 0, 32, "AES"), IvParameterSpec(k, 32, 16))
            inner = aes.doFinal(inner)
        }
        val body = "openssh-key-v1\u0000".toByteArray() +
            sshStrings((if (passphrase == null) "none" else cipher).toByteArray(), (if (passphrase == null) "none" else "bcrypt").toByteArray(), options) +
            int(keys) + sshStrings(sshStrings(t, outerPublic), inner)
        return armor(body)
    }

    fun armor(body: ByteArray): ByteArray =
        ("-----BEGIN $NAME\n" + Base64.getMimeEncoder(70, "\n".toByteArray()).encodeToString(body) + "\n-----END $NAME\n").toByteArray()

    /** The decoded body of [file], for tests that cut or change bytes. */
    fun body(file: ByteArray): ByteArray = Base64.getMimeDecoder().decode(String(file).lines().drop(1).dropLast(2).joinToString("\n"))

    fun int(n: Int): ByteArray = ByteBuffer.allocate(4).putInt(n).array()
}
