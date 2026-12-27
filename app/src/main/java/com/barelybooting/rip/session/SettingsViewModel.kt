package com.barelybooting.rip.session

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.barelybooting.rip.data.AppSettings
import com.barelybooting.rip.data.AppSettingsStore
import com.barelybooting.rip.data.QuickText
import com.barelybooting.rip.data.QuickTextStore
import com.barelybooting.rip.data.QuickTexts
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/** The app-wide choices and the quick texts, for the UI. */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val store = AppSettingsStore(application)
    private val texts = QuickTextStore(application)

    /** The defaults until the stored choices have been read. */
    val settings: StateFlow<AppSettings> = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val quickTexts: StateFlow<List<QuickText>> = texts.texts.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun change(change: (AppSettings) -> AppSettings) = viewModelScope.launch { store.update(change) }

    /** Saves a new text ([id] null) or an edited one. The caller has checked it with [QuickTexts.make]. */
    fun saveQuickText(id: String?, q: QuickText) =
        viewModelScope.launch { texts.update { QuickTexts.upsert(it, q.copy(id = id ?: UUID.randomUUID().toString())) } }

    fun deleteQuickText(id: String) = viewModelScope.launch { texts.update { QuickTexts.delete(it, id) } }
}
