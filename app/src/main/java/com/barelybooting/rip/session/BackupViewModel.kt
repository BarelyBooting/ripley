package com.barelybooting.rip.session

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.barelybooting.rip.data.AppSettings
import com.barelybooting.rip.data.AppSettingsStore
import com.barelybooting.rip.data.BbsProfileStore
import com.barelybooting.rip.data.BoardBackup
import com.barelybooting.rip.data.QuickTextStore
import com.barelybooting.rip.ui.readCapped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** Where a backup or a restore stands. */
sealed interface BackupState {
    data object Idle : BackupState
    data object Working : BackupState
    data class Exported(val boards: Int, val quickTexts: Int, val leftOut: Int) : BackupState

    /** Nothing has been changed yet: this is what [BackupViewModel.apply] would do. */
    class Preview(
        val file: BoardBackup.Content,
        val plan: BoardBackup.Plan,
        val quick: BoardBackup.QuickPlan,
        /** The settings in use now. */
        val settings: AppSettings,
    ) : BackupState

    data class Imported(val added: Int, val updated: Int, val quickTexts: Int) : BackupState
    data class Failed(val why: Why) : BackupState
    enum class Why { CANNOT_WRITE, CANNOT_READ, TOO_LARGE, NOT_A_BACKUP, TOO_MANY_BOARDS, NOT_STORED }
}

/**
 * Board-list backup and restore, on documents the user picks (TransferFiles, the same narrow access file transfers
 * use). A file is read into memory once, checked, shown as a preview, and applied only when the user says so.
 */
class BackupViewModel(application: Application) : AndroidViewModel(application) {
    private val boards = BbsProfileStore(application)
    private val texts = QuickTextStore(application)
    private val settings = AppSettingsStore(application)
    private val files = TransferFiles(application)

    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state.asStateFlow()

    private fun newId() = UUID.randomUUID().toString()

    fun dismiss() {
        if (_state.value != BackupState.Working) _state.value = BackupState.Idle
    }

    private fun run(onError: BackupState.Why, work: suspend () -> BackupState) {
        if (_state.value == BackupState.Working) return
        _state.value = BackupState.Working
        viewModelScope.launch {
            _state.value = try {
                withContext(Dispatchers.IO) { work() }
            } catch (e: IOException) {
                BackupState.Failed(onError)
            }
        }
    }

    fun exportTo(uri: Uri) = run(BackupState.Why.CANNOT_WRITE) {
        val e = BoardBackup.export(boards.profiles.first(), texts.texts.first(), settings.settings.first())
        val bytes = e.text.toByteArray()
        val sink = files.sink(uri)
        try {
            sink.open()
            sink.write(bytes, bytes.size)
            sink.commit()
        } catch (x: IOException) {
            sink.discard() // half a backup is no backup
            throw x
        }
        BackupState.Exported(e.boards, e.quickTexts, e.leftOut)
    }

    fun readFrom(uri: Uri) = run(BackupState.Why.CANNOT_READ) {
        val bytes = try {
            files.source(uri).open().use { readCapped(it, BoardBackup.MAX_BYTES + 1) }
        } catch (e: RuntimeException) {
            // Another app serves the document and may fail in its own way.
            throw IOException(e.javaClass.simpleName)
        }
        if (bytes.size > BoardBackup.MAX_BYTES) return@run BackupState.Failed(BackupState.Why.TOO_LARGE)
        val file = BoardBackup.read(bytes) ?: return@run BackupState.Failed(BackupState.Why.NOT_A_BACKUP)
        val plan = BoardBackup.plan(boards.profiles.first(), file, ::newId)
            ?: return@run BackupState.Failed(BackupState.Why.TOO_MANY_BOARDS)
        BackupState.Preview(file, plan, BoardBackup.planQuick(texts.texts.first(), file, plan.ids, ::newId), settings.settings.first())
    }

    /** Applies what the preview showed. Worked out again on the stored lists, so a change since then is not lost. */
    fun apply(preview: BackupState.Preview) = run(BackupState.Why.NOT_STORED) {
        var plan: BoardBackup.Plan? = null
        boards.update { now ->
            plan = BoardBackup.plan(now, preview.file, ::newId)
            plan?.boards ?: now
        }
        val done = plan ?: return@run BackupState.Failed(BackupState.Why.TOO_MANY_BOARDS)
        var quick = 0
        texts.update { now ->
            BoardBackup.planQuick(now, preview.file, done.ids, ::newId).also { quick = it.added.size }.texts
        }
        settings.update { preview.file.settings.copy(rotateHintShown = it.rotateHintShown) }
        BackupState.Imported(done.added.size, done.updated.size, quick)
    }
}
