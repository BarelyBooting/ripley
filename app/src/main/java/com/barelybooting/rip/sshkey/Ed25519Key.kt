package com.barelybooting.rip.sshkey

import com.barelybooting.rip.transport.LOGIN_KEY_TYPE
import com.barelybooting.rip.transport.sshStrings
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom
import java.util.Base64

/**
 * Ed25519 on every supported Android version, through BouncyCastle's lightweight API: the platform has no Ed25519
 * key generator below API 33, and no JCA provider is registered (same reasoning as ED25519_SIGNATURE_CLASS).
 *
 * A private key is its 32-byte seed. Callers own the array and wipe it with fill(0) when done.
 */
internal object Ed25519Key {
    const val SEED_BYTES = 32

    fun newSeed(random: SecureRandom = SecureRandom()): ByteArray = Ed25519PrivateKeyParameters(random).encoded

    /** The 32 raw public key bytes that belong to [seed]. */
    fun publicBytes(seed: ByteArray): ByteArray = Ed25519PrivateKeyParameters(seed).generatePublicKey().encoded

    /** The SSH public key blob: the key type and the raw public key. */
    fun publicBlob(seed: ByteArray): ByteArray = sshStrings(LOGIN_KEY_TYPE.toByteArray(Charsets.US_ASCII), publicBytes(seed))

    fun sign(seed: ByteArray, data: ByteArray): ByteArray = Ed25519Signer().run {
        init(true, Ed25519PrivateKeyParameters(seed))
        update(data, 0, data.size)
        generateSignature()
    }
}

/** The one-line OpenSSH form of the public key, the only text about the key that may leave the app. */
internal object PublicKeyLine {
    /** Fixed, so the line never carries a user name, a phone name or a comment from an imported file. */
    private const val COMMENT = "RIPley"

    // 51 bytes of blob are 68 base64 characters, and the type and its lengths fix how they start.
    private val LINE = Regex("^ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAI[A-Za-z0-9+/]{43} $COMMENT$")

    fun of(publicBlob: ByteArray): String = "$LOGIN_KEY_TYPE ${Base64.getEncoder().encodeToString(publicBlob)} $COMMENT"

    /** True only for a complete line made by [of]. The share action refuses anything else. */
    fun isPublicKeyLine(text: String): Boolean = LINE.matches(text)
}
