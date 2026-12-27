package com.barelybooting.rip.sshkey

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.barelybooting.rip.transport.sshFingerprint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** #11: what is stored, and that it opens only as it was written. Android Keystore itself needs a device (SshKeyDeviceTest). */
class SshKeyVaultTest {
    @TempDir
    lateinit var dir: File

    private class MemoryKey : WrappingKey {
        var key: SecretKey? = null
        override fun get(): SecretKey = key ?: throw IllegalStateException("none")
        override fun create(): SecretKey = KeyGenerator.getInstance("AES").run { init(256); generateKey() }.also { key = it }
        override fun delete() { key = null }
    }

    /** DataStore's second write to one file fails on a Windows JVM (ProfileMigrationTest), so most tests use memory. */
    private class MemoryStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    }

    private val store = MemoryStore()
    private val wrapping = MemoryKey()
    private val vault = SshKeyVault(store, wrapping)
    private val seed = Ed25519Key.newSeed()

    @Test
    fun savedKey_signsAsTheSeedDoes_andShowsOnlyThePublicHalf() = runBlocking {
        assertNull(vault.info.first())
        assertNull(vault.loginKey())
        assertTrue(vault.save(seed))
        val info = vault.info.first()!!
        assertEquals(PublicKeyLine.of(Ed25519Key.publicBlob(seed)), info.line)
        assertEquals(sshFingerprint(Ed25519Key.publicBlob(seed)), info.fingerprint)
        val data = "data".toByteArray()
        assertTrue(Ed25519Key.sign(seed, data).contentEquals(vault.loginKey()!!.sign(data)))
        assertFalse(leaks(info.toString().toByteArray()))
        assertFalse(leaks(vault.loginKey().toString().toByteArray()))
    }

    /** The bytes on disk, read back raw: no seed in raw, base64 or hex form. The checker is driven on a planted leak. */
    @Test
    fun theFileOnDisk_holdsNoPrivateKey() = runBlocking {
        val f = File(dir, "ssh_key.preferences_pb")
        assertTrue(SshKeyVault(PreferenceDataStoreFactory.create(produceFile = { f }), wrapping).save(seed))
        val bytes = f.readBytes()
        assertTrue(bytes.size > 100, "population check")
        assertFalse(leaks(bytes))
        assertTrue(leaks(bytes + seed))
        assertTrue(leaks(bytes + Base64.getEncoder().encode(seed)))
    }

    private fun leaks(bytes: ByteArray): Boolean {
        val text = String(bytes, Charsets.ISO_8859_1)
        return listOf(
            String(seed, Charsets.ISO_8859_1), Base64.getEncoder().withoutPadding().encodeToString(seed),
            seed.joinToString("") { "%02x".format(it) },
        ).any { it in text }
    }

    @Test
    fun aSecondKey_isRefused_andTheFirstStays() = runBlocking {
        vault.save(seed)
        val before = vault.info.first()
        assertFalse(vault.save(Ed25519Key.newSeed()))
        assertEquals(before, vault.info.first())
        assertNotNull(vault.loginKey()!!.sign(ByteArray(1)))
        Unit
    }

    @Test
    fun delete_removesTheRecordAndTheWrappingKey_andAnEarlierSignerStopsWorking() = runBlocking {
        vault.save(seed)
        val inUse = vault.loginKey()!!
        vault.delete()
        assertNull(vault.info.first())
        assertNull(vault.loginKey())
        assertNull(wrapping.key)
        assertThrows(Exception::class.java) { inUse.sign(ByteArray(1)) }
        assertTrue(vault.save(Ed25519Key.newSeed()), "a new key can be stored afterwards")
    }

    @Test
    fun changedCiphertextOrPublicKey_doesNotSign() = runBlocking {
        vault.save(seed)
        val good = store.data.first()
        val other = Base64.getEncoder().encodeToString(Ed25519Key.publicBlob(Ed25519Key.newSeed()))
        store.edit { it[SshKeyVault.PUBLIC] = other }
        assertThrows(Exception::class.java) { runBlocking { vault.loginKey()!!.sign(ByteArray(1)) } }
        store.edit { p ->
            p[SshKeyVault.PUBLIC] = good[SshKeyVault.PUBLIC]!!
            val b = Base64.getDecoder().decode(good[SshKeyVault.SEALED]!!).also { it[0] = (it[0] + 1).toByte() }
            p[SshKeyVault.SEALED] = Base64.getEncoder().encodeToString(b)
        }
        assertThrows(Exception::class.java) { runBlocking { vault.loginKey()!!.sign(ByteArray(1)) } }
        store.edit { it[SshKeyVault.SEALED] = good[SshKeyVault.SEALED]!! }
        assertNotNull(vault.loginKey()!!.sign(ByteArray(1)), "control: the original record opens")
        store.edit { it[SshKeyVault.PUBLIC] = "not base64!" }
        assertNull(vault.loginKey())
    }

    @Test
    fun failedStore_keepsNothing() = runBlocking {
        val broken = object : WrappingKey {
            override fun get(): SecretKey = throw IllegalStateException("gone")
            override fun create(): SecretKey = MemoryKey().create()
            override fun delete() = Unit
        }
        assertThrows(IllegalStateException::class.java) { runBlocking { SshKeyVault(store, broken).save(seed) } }
        assertNull(vault.info.first())
    }
}
