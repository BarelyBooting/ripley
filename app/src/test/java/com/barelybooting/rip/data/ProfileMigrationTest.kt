package com.barelybooting.rip.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.Profile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * rc3 to schema 2. The rc3 record is written with the literal rc3 key names and types (not through ProfileStore), so
 * a rename in ProfileStore breaks this test instead of silently orphaning users' data.
 */
class ProfileMigrationTest {

    @TempDir
    lateinit var dir: File

    private fun <T> withStores(block: suspend (legacyFile: File, listFile: File, scope: CoroutineScope) -> T): T {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            return runBlocking { block(File(dir, "profile.preferences_pb"), File(dir, "bbs_profiles.preferences_pb"), scope) }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rc3Record_becomesTheFirstSavedBbs_andTheRc3FileIsLeftAsItWas() = withStores { legacyFile, listFile, scope ->
        val legacy = PreferenceDataStoreFactory.create(scope = scope, produceFile = { legacyFile })
        legacy.edit { p ->
            p[stringPreferencesKey("host")] = "bbs.example.org"
            p[stringPreferencesKey("port")] = "2222"
            p[stringPreferencesKey("user")] = "tony"
            p[intPreferencesKey("proto")] = 0
            p[intPreferencesKey("graphics")] = 1
        }
        val before = legacy.data.first()
        val store = BbsProfileStore(
            PreferenceDataStoreFactory.create(
                migrations = listOf(LegacyProfileMigration({ 1000L }, { "migrated-id" }) { ProfileStore.decode(legacy.data.first()) }),
                scope = scope,
                produceFile = { listFile },
            ),
        )
        val list = store.profiles.first()
        assertEquals(
            listOf(SavedBbs("migrated-id", "", "bbs.example.org", 2222, true, GraphicsMode.RIP_20, sshUser = "tony", lastConnectedMs = 1000L)),
            list,
        )
        assertEquals(before, legacy.data.first())
        // The migration runs once: with the list present it does not run again, so a later edit (even deleting the
        // migrated entry) is never undone. (A second write to the same file is not exercised here: DataStore's
        // rename-over-existing fails on a Windows JVM host, which is not the device's behaviour.)
        val m = LegacyProfileMigration({ 0L }, { "x" }) { error("must not read the legacy record again") }
        assertEquals(false, m.shouldMigrate(PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "probe.preferences_pb") }).data.first().toMutablePreferences().apply { this[BbsProfileStore.LIST] = "ripley-profiles 2\n" }.toPreferences()))
    }

    /**
     * RC5: the exact bytes the shipped rc3 APK (b566fab) wrote on an Android 17 emulator (API 37.1, 2026-12-13) after
     * a user filled in the form, connected and trusted the key: files/datastore/profile.preferences_pb, pulled with
     * run-as. rc1 (fe25955) wrote the same layout. Host 127.0.0.1:2290, users rc3user / rc1user, SSH, RIP 1.54.
     */
    @Test
    fun realRc3AndRc1WrittenFiles_migrate() {
        for ((name, user) in listOf("rc3-written-profile.preferences_pb" to "rc3user", "rc1-written-profile.preferences_pb" to "rc1user")) {
            val bytes = requireNotNull(javaClass.getResourceAsStream("/fixtures/$name")) { "fixture $name missing" }.readBytes()
            val sub = File(dir, name.substringBefore('-') + "-dir").apply { mkdirs() }
            val legacyFile = File(sub, "profile.preferences_pb").apply { writeBytes(bytes) }
            val listFile = File(sub, "bbs_profiles.preferences_pb")
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                runBlocking {
                    val legacy = PreferenceDataStoreFactory.create(scope = scope, produceFile = { legacyFile })
                    val store = BbsProfileStore(
                        PreferenceDataStoreFactory.create(
                            migrations = listOf(LegacyProfileMigration({ 5L }, { "m" }) { ProfileStore.decode(legacy.data.first()) }),
                            scope = scope,
                            produceFile = { listFile },
                        ),
                    )
                    assertEquals(
                        listOf(SavedBbs("m", "", "127.0.0.1", 2290, true, GraphicsMode.RIP_154, sshUser = user, lastConnectedMs = 5L)),
                        store.profiles.first(),
                        name,
                    )
                    assertTrue(bytes.contentEquals(legacyFile.readBytes()), "$name: the old file is left as it was")
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun rc3TelnetRecord_dropsTheUser_andAnOutOfRangeGraphicsOrdinalIsClamped() {
        val decoded = withStores { legacyFile, _, scope ->
            val legacy = PreferenceDataStoreFactory.create(scope = scope, produceFile = { legacyFile })
            legacy.edit { p ->
                p[stringPreferencesKey("host")] = "telnet.example.org"
                p[stringPreferencesKey("port")] = "23"
                p[stringPreferencesKey("user")] = "stale"
                p[intPreferencesKey("proto")] = 1
                p[intPreferencesKey("graphics")] = 7
            }
            ProfileStore.decode(legacy.data.first())
        }
        val list = ProfileMigration.fromLegacy(decoded, "id", 5L)
        assertEquals(1, list.size)
        val b = list.single()
        assertEquals(false, b.ssh)
        assertEquals("", b.sshUser)
        assertEquals(GraphicsMode.ANSI_ONLY, b.graphics)
        assertEquals(23, b.port)
    }

    @Test
    fun freshInstall_hasNoLegacyRecord_andGetsAnEmptyList() = withStores { legacyFile, listFile, scope ->
        val legacy = PreferenceDataStoreFactory.create(scope = scope, produceFile = { legacyFile })
        assertNull(ProfileStore.decode(legacy.data.first()))
        val store = BbsProfileStore(
            PreferenceDataStoreFactory.create(
                migrations = listOf(LegacyProfileMigration { ProfileStore.decode(legacy.data.first()) }),
                scope = scope,
                produceFile = { listFile },
            ),
        )
        assertTrue(store.profiles.first().isEmpty())
    }

    @Test
    fun badLegacyPort_fallsBackToTheProtocolDefault_andBlankHostMigratesNothing() {
        assertEquals(22, ProfileMigration.fromLegacy(Profile("h", "99999", "u", true, GraphicsMode.RIP_154), "i", 1).single().port)
        assertTrue(ProfileMigration.fromLegacy(Profile(" ", "22", "u", true, GraphicsMode.RIP_154), "i", 1).isEmpty())
        assertTrue(ProfileMigration.fromLegacy(null, "i", 1).isEmpty())
    }
}
