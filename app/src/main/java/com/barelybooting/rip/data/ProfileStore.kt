package com.barelybooting.rip.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.Profile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * DataStore for the saved connection profile. The key names match the alpha's SharedPreferences
 * file ("profile"), so the migration below carries an existing profile across. Schema version 1.
 *
 * Since schema 2 (the saved-BBS list, [BbsProfileStore]) this store is the rc3 record that the list migrates from.
 * It is still written on every connect, so an rc3 build installed over a newer one keeps its last connection.
 * Since 0.9.1 (#19) it is cleared when its board is deleted ([forget]) and by "Clear connection data" in About ([clear]).
 */
private val Context.profileDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "profile",
    produceMigrations = { context -> listOf(SharedPreferencesMigration(context, "profile")) },
)

class ProfileStore(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.profileDataStore)

    /** Null until a profile has been saved. */
    val profile: Flow<Profile?> = store.data.map(::decode)

    suspend fun save(profile: Profile) {
        store.edit { p ->
            p[HOST] = profile.host
            p[PORT] = profile.port
            p[USER] = profile.user
            p[PROTO] = if (profile.ssh) 0 else 1
            p[GRAPHICS] = profile.graphics.ordinal
        }
    }

    /** Removes the last-connection record (#19). Afterwards [profile] is null. */
    suspend fun clear() {
        store.edit { it.clear() }
    }

    /**
     * Removes the last-connection record when it is for [bbs] (#19): called when that board is deleted, so the
     * board's host and SSH username do not stay on the phone. Returns true when a record was removed.
     */
    suspend fun forget(bbs: SavedBbs): Boolean {
        var removed = false
        store.edit { p ->
            if (refersTo(decode(p), bbs)) {
                p.clear()
                removed = true
            }
        }
        return removed
    }

    companion object {
        // rc3 (schema 1) key names. They are a stored format: never rename them (ProfileMigrationTest pins them).
        internal val HOST = stringPreferencesKey("host")
        internal val PORT = stringPreferencesKey("port")
        internal val USER = stringPreferencesKey("user")
        internal val PROTO = intPreferencesKey("proto")
        internal val GRAPHICS = intPreferencesKey("graphics")

        /**
         * True when [record] is the last connection to [bbs]: same host (any case), port and protocol, and for SSH
         * the same username. The graphics setting does not matter.
         */
        fun refersTo(record: Profile?, bbs: SavedBbs): Boolean =
            record != null &&
                record.host.equals(bbs.host, ignoreCase = true) &&
                record.port.trim().toIntOrNull() == bbs.port &&
                record.ssh == bbs.ssh &&
                (!bbs.ssh || record.user == bbs.sshUser)

        /** The rc3 profile held in [p], or null when none was ever saved. */
        fun decode(p: Preferences): Profile? =
            if (!p.contains(HOST)) {
                null
            } else {
                Profile(
                    host = p[HOST].orEmpty(),
                    port = p[PORT] ?: "22",
                    user = p[USER].orEmpty(),
                    ssh = (p[PROTO] ?: 0) == 0,
                    // A number no version wrote means ANSI only, as it did before there was a fourth mode.
                    graphics = GraphicsMode.entries.getOrElse((p[GRAPHICS] ?: 0).coerceAtLeast(0)) { GraphicsMode.ANSI_ONLY },
                )
            }
    }
}
