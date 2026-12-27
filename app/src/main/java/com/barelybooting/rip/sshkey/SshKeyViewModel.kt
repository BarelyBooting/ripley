package com.barelybooting.rip.sshkey

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The stored key as a screen sees it. [loaded] is false until the store has been read. */
data class SshKeyState(val loaded: Boolean, val key: PublicKeyInfo?)

/** What the last action came to, for the message under the buttons. */
sealed interface SshKeyNotice {
    data object Created : SshKeyNotice
    data object Imported : SshKeyNotice
    data object Deleted : SshKeyNotice
    data object StoreFailed : SshKeyNotice
    data object DeleteFailed : SshKeyNotice
    data object AlreadyStored : SshKeyNotice
    data object Unreadable : SshKeyNotice
    data class Refused(val problem: KeyFileProblem) : SshKeyNotice
}

/** Creates, imports and deletes the SSH key. Its flows hold public data and outcomes, never key bytes. */
class SshKeyViewModel(application: Application) : AndroidViewModel(application) {
    private val vault = SshKeyVault(application)

    val state: StateFlow<SshKeyState> = vault.info.map { SshKeyState(true, it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SshKeyState(false, null))

    private val _notice = MutableStateFlow<SshKeyNotice?>(null)
    val notice: StateFlow<SshKeyNotice?> = _notice.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** An encrypted key file waits, still encrypted, for its passphrase. */
    private val _asksPassphrase = MutableStateFlow(false)
    val asksPassphrase: StateFlow<Boolean> = _asksPassphrase.asStateFlow()
    private var waiting: ByteArray? = null

    /** The screen was opened again: the last visit's message is stale. */
    fun forgetNotice() {
        _notice.value = null
    }

    fun create() = work(SshKeyNotice.StoreFailed) { store(Ed25519Key.newSeed(), SshKeyNotice.Created) }

    /**
     * [read] returns the picked file, or null when it could not be read. It returns at most one byte more than
     * [OpenSshKeyFile.MAX_FILE_BYTES], which is how a file over the limit is recognised.
     */
    fun importFile(read: () -> ByteArray?) = work(SshKeyNotice.StoreFailed) {
        val file = read()
        if (file == null) SshKeyNotice.Unreadable else take(file, null)
    }

    fun passphrase(text: String) {
        val file = waiting ?: return
        waiting = null
        _asksPassphrase.value = false
        work(SshKeyNotice.StoreFailed) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            try {
                take(file, bytes)
            } finally {
                bytes.fill(0)
            }
        }
    }

    fun cancelPassphrase() {
        waiting?.fill(0)
        waiting = null
        _asksPassphrase.value = false
    }

    fun delete() = work(SshKeyNotice.DeleteFailed) {
        vault.delete()
        SshKeyNotice.Deleted
    }

    override fun onCleared() = cancelPassphrase()

    /** Reads [file] and stores its key. Wipes [file] unless it now waits for a passphrase. */
    private suspend fun take(file: ByteArray, passphrase: ByteArray?): SshKeyNotice? {
        val result = OpenSshKeyFile.read(file, passphrase)
        if (result is KeyFileResult.NeedsPassphrase) {
            withContext(Dispatchers.Main) {
                waiting = file
                _asksPassphrase.value = true
            }
            return null
        }
        file.fill(0)
        return when (result) {
            is KeyFileResult.Key -> store(result.seed, SshKeyNotice.Imported)
            is KeyFileResult.Refused -> SshKeyNotice.Refused(result.problem)
            KeyFileResult.NeedsPassphrase -> null
        }
    }

    private suspend fun store(seed: ByteArray, done: SshKeyNotice): SshKeyNotice = try {
        if (vault.save(seed)) done else SshKeyNotice.AlreadyStored
    } finally {
        seed.fill(0)
    }

    /** One action at a time, off the main thread. The exception is dropped, not shown: it says nothing a user can use. */
    private fun work(failed: SshKeyNotice, action: suspend () -> SshKeyNotice?) {
        if (!_busy.compareAndSet(expect = false, update = true)) return
        _notice.value = null
        viewModelScope.launch {
            try {
                _notice.value = withContext(Dispatchers.IO) { action() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notice.value = failed
            } finally {
                _busy.value = false
            }
        }
    }
}
