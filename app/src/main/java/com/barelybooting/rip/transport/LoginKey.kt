package com.barelybooting.rip.transport

import com.jcraft.jsch.Identity
import java.nio.ByteBuffer

/**
 * What a connection may know about the user's SSH key (#11): the public half, and a way to ask for a signature. The
 * private key itself never reaches the transport. [sign] opens the stored key for one signature and wipes it again;
 * it throws when the stored key cannot be opened. Not a data class, so nothing prints its contents by accident.
 */
class LoginKey(val publicBlob: ByteArray, private val signer: (ByteArray) -> ByteArray) {
    /** The raw 64-byte Ed25519 signature of [data]. */
    fun sign(data: ByteArray): ByteArray = signer(data)
}

/** The only key type RIPley logs in with. */
internal const val LOGIN_KEY_TYPE = "ssh-ed25519"

/** Status reasons for key login. StatusText explains them; they carry no key, user or path. */
internal const val NO_LOGIN_KEY = "no usable SSH key on this phone"
internal const val LOGIN_KEY_REFUSED = "SSH key not accepted"

/**
 * [LoginKey] in the form JSch asks for. JSch's own key classes are not used: they look their Ed25519 class up in
 * JSch's process-wide settings, and the default one does not exist on Android below API 33 (see
 * [ED25519_SIGNATURE_CLASS]). This signs with BouncyCastle's lightweight API behind [LoginKey] on every version.
 */
internal class JschLoginKey(private val key: LoginKey) : Identity {
    override fun getPublicKeyBlob(): ByteArray = key.publicBlob.copyOf()

    /** RFC 8709: the signature is the algorithm name and the 64 raw bytes, each with its length in front. */
    override fun getSignature(data: ByteArray): ByteArray {
        // The cause is dropped: a Keystore error means nothing to the user, and the status line must not quote it.
        val signature = try { key.sign(data) } catch (e: Exception) { throw IllegalStateException(NO_LOGIN_KEY) }
        return sshStrings(LOGIN_KEY_TYPE.toByteArray(Charsets.US_ASCII), signature)
    }

    override fun getSignature(data: ByteArray, alg: String?): ByteArray = getSignature(data)
    override fun getAlgName(): String = LOGIN_KEY_TYPE
    override fun getName(): String = "ripley"
    override fun isEncrypted(): Boolean = false
    override fun setPassphrase(passphrase: ByteArray?): Boolean = true
    override fun clear() {}
}

/** Each part with its 32-bit length in front: the SSH "string" encoding. */
internal fun sshStrings(vararg parts: ByteArray): ByteArray {
    val out = ByteBuffer.allocate(parts.sumOf { it.size + 4 })
    for (p in parts) out.putInt(p.size).put(p)
    return out.array()
}

/**
 * The login methods for one SSH connection. Without a key it is what RIPley has always used. With a key, a password
 * method is offered only if the user typed a password, so an empty one is never sent in place of a refused key.
 */
internal fun authMethods(withKey: Boolean, password: String): String = when {
    !withKey -> "password,keyboard-interactive"
    password.isEmpty() -> "publickey"
    else -> "publickey,password,keyboard-interactive"
}
