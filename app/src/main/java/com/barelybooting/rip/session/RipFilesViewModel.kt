package com.barelybooting.rip.session

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.barelybooting.rip.NativeRip
import com.barelybooting.rip.data.PickedRipFile
import com.barelybooting.rip.data.RipFileOutcome
import com.barelybooting.rip.data.RipFiles
import com.barelybooting.rip.data.RipFilesStore
import com.barelybooting.rip.data.RipIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The imported files as a screen sees them. [loaded] is false until the store has been read. */
data class RipFilesState(val loaded: Boolean, val fonts: List<String> = emptyList(), val icons: List<String> = emptyList())

/** What the last action came to. */
sealed interface RipFilesNotice {
    data class Picked(val outcomes: List<RipFileOutcome>) : RipFilesNotice
    data object Removed : RipFilesNotice
    data object StoreFailed : RipFilesNotice
}

/**
 * #6: keeps the renderer's set of user files equal to the stored set. RipleyApp creates it at the start, so the files
 * are in use before a board draws. The native side has its own lock and swaps the set in one step.
 */
class RipFilesViewModel(application: Application) : AndroidViewModel(application) {
    private val store = RipFilesStore(application)

    private val _state = MutableStateFlow(RipFilesState(false))
    val state: StateFlow<RipFilesState> = _state.asStateFlow()

    private val _notice = MutableStateFlow<RipFilesNotice?>(null)
    val notice: StateFlow<RipFilesNotice?> = _notice.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            store.files.collect { files ->
                val used = RipIcons.withStandIns(files)
                NativeRip.setUserFiles(used.keys.toTypedArray(), used.values.toTypedArray())
                RipIcons.current = used.filterKeys { !RipFiles.isFont(it) }
                val (fonts, icons) = files.keys.partition(RipFiles::isFont)
                _state.value = RipFilesState(true, fonts, icons)
            }
        }
    }

    /** The screen was opened again: the last visit's message is stale. */
    fun forgetNotice() {
        _notice.value = null
    }

    /** Each of [reads] reads one picked file. They run one after another, off the main thread. */
    fun import(reads: List<() -> PickedRipFile>) = work {
        RipFilesNotice.Picked(store.add(reads.asSequence().map { it() }))
    }

    fun remove(name: String) = work { store.remove(name); RipFilesNotice.Removed }

    fun removeAll() = work { store.clear(); RipFilesNotice.Removed }

    private fun work(action: suspend () -> RipFilesNotice) {
        if (!_busy.compareAndSet(expect = false, update = true)) return
        _notice.value = null
        viewModelScope.launch {
            try {
                _notice.value = withContext(Dispatchers.IO) { action() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notice.value = RipFilesNotice.StoreFailed
            } finally {
                _busy.value = false
            }
        }
    }
}
