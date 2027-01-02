package com.barelybooting.rip.session

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.barelybooting.rip.data.BbsProfileStore
import com.barelybooting.rip.data.ConnectionData
import com.barelybooting.rip.data.ProfileStore
import com.barelybooting.rip.data.QuickTextStore
import com.barelybooting.rip.data.QuickTexts
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.data.SavedBbsList
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/** The saved-BBS list for the home screen. Holds no secret: passwords are passed straight to the session. */
class ProfilesViewModel(application: Application) : AndroidViewModel(application) {
    private val store = BbsProfileStore(application)
    private val lastConnection = ProfileStore(application)
    private val quickTexts = QuickTextStore(application)

    /** Null until the list (and, on first run after an upgrade, the rc3 migration) has been read. */
    val profiles: StateFlow<List<SavedBbs>?> = store.profiles.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun newId(): String = UUID.randomUUID().toString()

    fun save(entry: SavedBbs) = viewModelScope.launch { store.update { SavedBbsList.upsert(it, entry) } }

    /** Adds [entry] unless its host, port and protocol are saved already. */
    fun add(entry: SavedBbs) = viewModelScope.launch { store.update { SavedBbsList.add(it, entry) } }

    /** Deletes the entry, and the last-connection record too when it is for this board (#19), and its quick texts. */
    fun delete(id: String) = viewModelScope.launch {
        ConnectionData.deleteBoard(store, lastConnection, id)
        quickTexts.update { QuickTexts.boardDeleted(it, id) }
    }

    fun toggleFavourite(id: String) = viewModelScope.launch { store.update { SavedBbsList.toggleFavourite(it, id) } }

    /** The star of a board in the BBS list, given the ways to connect to it. */
    fun toggleFavourite(lines: List<SavedBbs>) = viewModelScope.launch { store.update { SavedBbsList.toggleFavourite(it, lines) } }

    /** Saves [entry] (reusing a saved entry with the same endpoint when [entry] is new) and stamps the connect time. */
    fun saveConnected(entry: SavedBbs, isNew: Boolean): SavedBbs {
        val list = profiles.value.orEmpty()
        val resolved = if (isNew) SavedBbsList.resolveNew(list, entry) else entry
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            store.update { SavedBbsList.markConnected(SavedBbsList.upsert(it, resolved), resolved.id, now) }
        }
        return resolved
    }
}
