package com.barelybooting.rip.data

import com.barelybooting.rip.transport.KnownHostsStore
import java.io.File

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
        // STUB (failing-test commit): the record is cleared in the next commit.
    }

    /**
     * "Clear connection data" in About: removes the last-connection record, and every trusted host key when
     * [hostKeys] is true. The saved-BBS list is not touched.
     */
    suspend fun clear(last: ProfileStore, knownHosts: File, hostKeys: Boolean) {
        // STUB (failing-test commit): implemented in the next commit.
    }
}
