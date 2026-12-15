package com.barelybooting.rip.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** #22: the terms answer and the block list, in their own DataStore file under files/datastore/ (no backup). */
private val Context.safetyDataStore: DataStore<Preferences> by preferencesDataStore(name = "safety")

/** [termsAccepted] is the accepted terms version, 0 when never accepted. [blocked] holds normalized hosts. */
data class SafetyState(val termsAccepted: Int, val blocked: Set<String>)

class SafetyStore(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.safetyDataStore)

    val state: Flow<SafetyState> = store.data.map { SafetyState(it[TERMS] ?: 0, it[BLOCKED].orEmpty()) }

    suspend fun acceptTerms() {
        store.edit { it[TERMS] = Safety.TERMS_VERSION }
    }

    suspend fun block(host: String) {
        store.edit { it[BLOCKED] = Safety.block(it[BLOCKED].orEmpty(), host) }
    }

    suspend fun unblock(host: String) {
        store.edit { it[BLOCKED] = Safety.unblock(it[BLOCKED].orEmpty(), host) }
    }

    /** Forgets the terms answer and the block list. Only the device tests call this. */
    suspend fun clear() {
        store.edit { it.clear() }
    }

    companion object {
        // Stored format: never rename these keys.
        internal val TERMS = intPreferencesKey("terms_accepted_version")
        internal val BLOCKED = stringSetPreferencesKey("blocked_hosts")
    }
}
