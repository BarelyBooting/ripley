package com.barelybooting.rip.data

import com.barelybooting.rip.session.PartialFiles
import com.barelybooting.rip.transport.KnownHostsStore
import java.io.File
import java.io.IOException

/**
 * What RIPley keeps about past connections apart from the saved-BBS list (#19): the last-connection record
 * ([ProfileStore], written on every connect) and the trusted SSH host keys (known_hosts). No passwords exist to clear.
 * Plain suspend functions over the stores, so the JVM tests drive them on real DataStore files.
 */
object ConnectionData {
    /** Deletes saved BBS [id] and, when the last-connection record is for that board, the record too. */
    suspend fun deleteBoard(list: BbsProfileStore, last: ProfileStore, id: String) {
        var removed: SavedBbs? = null
        list.update { current ->
            removed = current.firstOrNull { it.id == id }
            SavedBbsList.delete(current, id)
        }
        removed?.let { last.forget(it) }
    }

    /**
     * "Clear connection data" in About: removes the last-connection record, and every trusted host key when
     * [hostKeys] is true. The saved-BBS list is not touched. [partials]: broken downloads kept to go on with later.
     */
    suspend fun clear(last: ProfileStore, knownHosts: File, hostKeys: Boolean, partials: PartialFiles? = null) {
        last.clear()
        if (partials?.clear() == false) throw IOException("a partial download could not be deleted")
        if (hostKeys) KnownHostsStore.clear(knownHosts)
    }
}
