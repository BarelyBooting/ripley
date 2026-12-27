package com.barelybooting.rip.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.barelybooting.rip.NativeRip
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * #6: imported fonts and icons, in a DataStore file of their own under files/datastore/ (app-private, no backup, no
 * transfer). A damaged file reads as "nothing imported", which means the stand-ins.
 */
private val Context.ripFilesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "rip_files",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** [check] is the native parser: 0 for a good file. The JVM tests, which have no native library, use their own. */
class RipFilesStore internal constructor(
    private val store: DataStore<Preferences>,
    private val check: (String, ByteArray) -> Int,
) {
    constructor(context: Context) : this(context.ripFilesDataStore, NativeRip::checkUserFile)

    /** File name to contents, in name order. The native side checks each file again when it is put to use. */
    val files: Flow<Map<String, ByteArray>> = store.data.map(::read)

    /** Stores the good files of [picked] in one write and says what became of each one. */
    suspend fun add(picked: Sequence<PickedRipFile>): List<RipFileOutcome> = lock.withLock {
        val before = files.first()
        val now = before.toMutableMap()
        val outcomes = picked.map { p ->
            val name = RipFiles.cleanName(p.name)
            val bytes = p.bytes
            val result = when {
                name == null -> RipFiles.Result.BAD_NAME
                bytes == null -> RipFiles.Result.UNREADABLE
                bytes.isEmpty() || bytes.size > RipFiles.MAX_FILE -> RipFiles.Result.BAD_SIZE
                else -> RipFiles.Result.of(check(name, bytes)).let {
                    if (it == RipFiles.Result.ADDED && !RipFiles.fits(now, name, bytes.size)) RipFiles.Result.FULL else it
                }
            }
            if (result == RipFiles.Result.ADDED) now[name!!] = bytes!!
            RipFileOutcome(p.name, result)
        }.toList()
        if (outcomes.any { it.result == RipFiles.Result.ADDED }) {
            store.edit { p -> now.forEach { (name, bytes) -> if (before[name] !== bytes) p[byteArrayPreferencesKey(name)] = bytes } }
        }
        outcomes
    }

    suspend fun remove(name: String): Unit = lock.withLock { store.edit { it.remove(byteArrayPreferencesKey(name)) } }

    suspend fun clear(): Unit = lock.withLock { store.edit { it.clear() } }

    private fun read(p: Preferences): Map<String, ByteArray> = p.asMap()
        .mapNotNull { (k, v) -> (v as? ByteArray)?.takeIf { RipFiles.cleanName(k.name) == k.name }?.let { k.name to it } }
        .sortedBy { it.first }.toMap()

    private companion object {
        /** One lock for the process, as each view model makes its own store over the same file. */
        val lock = Mutex()
    }
}
