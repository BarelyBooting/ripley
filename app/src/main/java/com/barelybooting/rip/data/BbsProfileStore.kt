package com.barelybooting.rip.data

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.barelybooting.rip.session.Profile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * The saved-BBS list (schema 2) in its own DataStore file, "bbs_profiles", next to the rc3 "profile" file, which is
 * left as it was. Both live under files/datastore/, already excluded from cloud backup and device transfer.
 */
private val Context.bbsProfilesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bbs_profiles",
    produceMigrations = { context -> listOf(LegacyProfileMigration { ProfileStore(context).profile.first() }) },
)

/**
 * Runs once, the first time the list is read on a device that has no list yet: the rc3 single connection becomes
 * the first saved BBS. The rc3 file is read, never changed, so a downgrade still finds it.
 */
class LegacyProfileMigration(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val legacy: suspend () -> Profile?,
) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean = !currentData.contains(BbsProfileStore.LIST)

    override suspend fun migrate(currentData: Preferences): Preferences {
        val list = ProfileMigration.fromLegacy(legacy(), newId(), nowMs())
        val out = currentData.toMutablePreferences()
        out[BbsProfileStore.LIST] = SavedBbsCodec.encode(list)
        return out.toPreferences()
    }

    override suspend fun cleanUp() = Unit
}

class BbsProfileStore(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.bbsProfilesDataStore)

    val profiles: Flow<List<SavedBbs>> = store.data.map { SavedBbsCodec.decode(it[LIST]) }

    /** Applies [change] to the stored list atomically. */
    suspend fun update(change: (List<SavedBbs>) -> List<SavedBbs>) {
        store.edit { p -> p[LIST] = SavedBbsCodec.encode(change(SavedBbsCodec.decode(p[LIST]))) }
    }

    companion object {
        internal val LIST = stringPreferencesKey("profiles_v2")
    }
}
