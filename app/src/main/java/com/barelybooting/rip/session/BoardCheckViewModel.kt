package com.barelybooting.rip.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface CheckState {
    data object Idle : CheckState
    data object Working : CheckState
    data class Done(val report: CheckReport) : CheckState
}

/** "Check this board" in the board's form: one call at a time, and never one the user did not ask for. */
class BoardCheckViewModel : ViewModel() {
    private val _state = MutableStateFlow<CheckState>(CheckState.Idle)
    val state: StateFlow<CheckState> = _state.asStateFlow()
    private var running: BoardCheck? = null
    private var fresh = false

    fun start(host: String, port: Int, ssh: Boolean) {
        if (running != null) return
        val check = BoardCheck(host, port, ssh)
        running = check
        _state.value = CheckState.Working
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) { check.run() }
            if (running !== check) return@launch
            running = null
            fresh = true
            _state.value = CheckState.Done(report)
        }
    }

    /** True once for each result, so it sets the form's choice once and not again over the user's own. */
    fun takeFresh(): Boolean = fresh.also { fresh = false }

    /** Ends a call and forgets a result: the user canceled, left, or changed the address. */
    fun cancel() {
        running?.cancel()
        running = null
        _state.value = CheckState.Idle
    }

    override fun onCleared() = cancel()
}
