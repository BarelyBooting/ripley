package com.barelybooting.rip.session

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.barelybooting.rip.data.BbsList
import com.barelybooting.rip.data.BbsListFile
import com.barelybooting.rip.data.BbsListFilter
import com.barelybooting.rip.data.BbsListIndex
import com.barelybooting.rip.data.BbsListOrder
import com.barelybooting.rip.data.BbsListStore
import com.barelybooting.rip.data.ListedBbs
import com.barelybooting.rip.data.QuickTexts
import com.barelybooting.rip.ui.readCapped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

/** Where a list comes from. The one there is: a file the user picked. */
interface BbsListSource {
    val name: String

    @Throws(IOException::class)
    fun open(): InputStream
}

/** [index] is null while no list is open, and [loaded] is false until the store has been read. */
data class BbsListState(val loaded: Boolean, val index: BbsListIndex? = null)

enum class BbsListFault { CANNOT_READ, TOO_LARGE, NOT_A_LIST, NOT_STORED }

/** The BBS list and where the user is in it: this outlives the screen, which goes away while an entry is edited. */
class BbsListViewModel(application: Application) : AndroidViewModel(application) {
    private val store = BbsListStore(application)
    private val files = TransferFiles(application)

    private val _state = MutableStateFlow(BbsListState(false))
    val state: StateFlow<BbsListState> = _state.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _fault = MutableStateFlow<BbsListFault?>(null)
    val fault: StateFlow<BbsListFault?> = _fault.asStateFlow()

    var filter by mutableStateOf(BbsListFilter())
    var order by mutableStateOf(BbsListOrder())
    /** What was found last, and in which list. Kept here so that the screen has its rows, and its place in them, when it comes back. */
    var found by mutableStateOf<Pair<BbsListIndex, List<ListedBbs>>?>(null)
    /** The entry whose details are open. */
    var shown by mutableStateOf<ListedBbs?>(null)

    init {
        viewModelScope.launch(Dispatchers.Default) {
            store.list.collect { _state.value = BbsListState(true, it?.let(::BbsListIndex)) }
        }
    }

    fun openFile(uri: Uri) = open {
        val file = files.source(uri)
        object : BbsListSource {
            override val name = file.name
            override fun open() = file.open()
        }
    }

    /** A source that cannot be read, or has no board in it, leaves the list that is open as it is. */
    private fun open(source: () -> BbsListSource) = work {
        val from: BbsListSource
        val bytes = try {
            from = source()
            from.open().use { readCapped(it, BbsListFile.MAX_BYTES + 1) }
        } catch (e: IOException) {
            return@work BbsListFault.CANNOT_READ
        } catch (e: RuntimeException) {
            // Another app serves the document and may fail in its own way.
            return@work BbsListFault.CANNOT_READ
        }
        when (val r = BbsListFile.read(bytes)) {
            BbsListFile.Result.TooLarge -> BbsListFault.TOO_LARGE
            BbsListFile.Result.NotAList -> BbsListFault.NOT_A_LIST
            is BbsListFile.Result.Read -> {
                store.replace(BbsList(QuickTexts.clean(from.name, 80), System.currentTimeMillis(), r.content.skipped, r.content.boards))
                null
            }
        }
    }

    fun remove() = work { store.remove(); null }

    fun forgetFault() { _fault.value = null }

    private fun work(action: suspend () -> BbsListFault?) {
        if (!_busy.compareAndSet(expect = false, update = true)) return
        _fault.value = null
        viewModelScope.launch {
            try {
                _fault.value = withContext(Dispatchers.IO) { action() }
                if (_fault.value == null) {
                    filter = BbsListFilter()
                    order = BbsListOrder()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _fault.value = BbsListFault.NOT_STORED
            } finally {
                _busy.value = false
            }
        }
    }
}
