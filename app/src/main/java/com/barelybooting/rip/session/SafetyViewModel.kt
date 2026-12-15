package com.barelybooting.rip.session

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.barelybooting.rip.data.SafetyState
import com.barelybooting.rip.data.SafetyStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** #22: the terms answer and the block list for the UI. Null until read from the phone. */
class SafetyViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SafetyStore(application)

    val state: StateFlow<SafetyState?> = store.state.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun acceptTerms() = viewModelScope.launch { store.acceptTerms() }

    fun block(host: String) = viewModelScope.launch { store.block(host) }

    fun unblock(host: String) = viewModelScope.launch { store.unblock(host) }
}
