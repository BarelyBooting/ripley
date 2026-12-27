package com.barelybooting.rip.sshkey

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.barelybooting.rip.transport.LoginKey
import com.barelybooting.rip.transport.sshFingerprint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * #11: the one SSH login key, in its own DataStore file under files/datastore/ (no backup, no transfer). A damaged
 * file reads as "no key", so the user can make or import another; it can never read as a different key.
 */
private val Context.sshKeyDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ssh_key",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** The key that encrypts the SSH key. On a phone it lives in Android Keystore; the JVM tests use one in memory. */
internal interface WrappingKey {
    /** Throws when there is none. */
    fun get(): SecretKey
    fun create(): SecretKey
    fun delete()
}

/**
 * An AES-256 key that Android Keystore generates and never hands out: other apps, a copied data folder and a backup
 * cannot use it. It asks for no fingerprint or PIN, so an unlocked phone can use it, like the rest of the app.
 */
internal object AndroidKeystoreKey : WrappingKey {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "ripley_ssh_key_wrap"

    private fun store() = KeyStore.getInstance(STORE).apply { load(null) }

    override fun get(): SecretKey = store().getKey(ALIAS, null) as? SecretKey ?: throw IllegalStateException("no wrapping key")

    override fun create(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
        init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }

    override fun delete() = store().run { if (containsAlias(ALIAS)) deleteEntry(ALIAS) }
}

/** What the screens may show about the stored key: public data only. */
data class PublicKeyInfo(val line: String, val fingerprint: String)

/**
 * Stores, uses and deletes the SSH login key. The private key is on disk only as AES-256-GCM ciphertext, bound to its
 * public key, and there is no function that returns it: [loginKey] gives a signer that opens it for one signature.
 */
class SshKeyVault internal constructor(private val store: DataStore<Preferences>, private val wrapping: WrappingKey) {
    constructor(context: Context) : this(context.sshKeyDataStore, AndroidKeystoreKey)

    /** The stored key's public half, or null when there is no key. */
    val info: Flow<PublicKeyInfo?> = store.data.map { p -> record(p)?.let { PublicKeyInfo(PublicKeyLine.of(it.blob), sshFingerprint(it.blob)) } }

    /**
     * Encrypts and stores [seed], reads it back and proves it opens. False, with nothing changed, when a key is
     * already stored: replacing one takes a deliberate delete first. The caller wipes [seed].
     */
    internal suspend fun save(seed: ByteArray): Boolean = lock.withLock {
        if (record(store.data.first()) != null) return false
        val blob = Ed25519Key.publicBlob(seed)
        try {
            val aes = Cipher.getInstance(GCM)
            // The provider picks the IV; Android Keystore insists on it.
            aes.init(Cipher.ENCRYPT_MODE, wrapping.create())
            aes.updateAAD(blob)
            val sealed = aes.doFinal(seed)
            store.edit { p ->
                p[PUBLIC] = enc(blob)
                p[IV] = enc(aes.iv)
                p[SEALED] = enc(sealed)
            }
            val back = open(checkNotNull(record(store.data.first())))
            val same = back.contentEquals(seed)
            back.fill(0)
            check(same) { "stored key does not match" }
            true
        } catch (e: Exception) {
            // A key that cannot be opened again is worse than none: the board would only ever refuse it.
            runCatching { wipe() }
            throw e
        }
    }

    /**
     * Deletes the wrapping key first: whatever is left of the file after that cannot be opened. Throws when the
     * encrypted key is still stored. A wrapping key that Android would not delete protects nothing any more, and the
     * next [save] replaces it.
     */
    suspend fun delete() = lock.withLock { wipe() }

    private suspend fun wipe() {
        runCatching { wrapping.delete() }
        store.edit { it.clear() }
    }

    /** The key for one connection, or null when there is none. The private key stays encrypted until it signs. */
    suspend fun loginKey(): LoginKey? {
        val r = record(store.data.first()) ?: return null
        return LoginKey(r.blob) { data ->
            val seed = open(r)
            try {
                Ed25519Key.sign(seed, data)
            } finally {
                seed.fill(0)
            }
        }
    }

    private fun open(r: Record): ByteArray {
        val aes = Cipher.getInstance(GCM)
        aes.init(Cipher.DECRYPT_MODE, wrapping.get(), GCMParameterSpec(TAG_BITS, r.iv))
        aes.updateAAD(r.blob)
        return aes.doFinal(r.sealed)
    }

    private class Record(val blob: ByteArray, val iv: ByteArray, val sealed: ByteArray)

    private fun record(p: Preferences): Record? = try {
        val r = Record(dec(p[PUBLIC]), dec(p[IV]), dec(p[SEALED]))
        r.takeIf { PublicKeyLine.isPublicKeyLine(PublicKeyLine.of(it.blob)) }
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun enc(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun dec(s: String?) = Base64.getDecoder().decode(requireNotNull(s))

    internal companion object {
        /** One lock for the process, because each view model makes its own vault over the same file. */
        private val lock = Mutex()
        private const val GCM = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128

        // Stored format: never rename these keys.
        val PUBLIC = stringPreferencesKey("public")
        val IV = stringPreferencesKey("iv")
        val SEALED = stringPreferencesKey("sealed")
    }
}
