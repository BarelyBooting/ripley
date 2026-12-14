package com.barelybooting.rip.data

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * rc6: the "Storage check" lines in About, so a tester can tell whether saved data survived an update and how the
 * app was installed. Counts, sizes, times and paths only: no host names, users, keys or fingerprints.
 * Pure (files and numbers in, lines out); StorageDiagnosticsTest.
 */
object StorageDiagnostics {
    fun lines(
        filesDir: File,
        savedCount: Int?,
        firstInstallMs: Long,
        lastUpdateMs: Long,
        installer: String?,
        versionCode: Long,
        signer: String? = null,
        androidUser: Int? = null,
    ): List<String> {
        val ds = File(filesDir, "datastore")
        val list = File(ds, "bbs_profiles.preferences_pb")
        val legacy = File(ds, "profile.preferences_pb")
        val known = File(filesDir, "known_hosts")
        val knownCount = if (known.isFile) known.readLines().count { it.isNotBlank() && !it.startsWith("#") } else 0
        return listOf(
            "Saved BBSes: ${savedCount?.toString() ?: "reading…"}",
            "List file: ${state(list)}",
            "rc3 file: ${state(legacy)}",
            "Trusted host keys: $knownCount (${state(known)})",
            "Installed first: ${time(firstInstallMs)}",
            "Last updated: ${time(lastUpdateMs)}",
            "Installed by: ${installer ?: "unknown"}",
            "Build: $versionCode, signer ${signer ?: "unknown"}",
            "Android user: ${androidUser?.toString() ?: "unknown"} (0 is the main profile; a work profile or private space has its own copy and its own data)",
            "Data folder: ${filesDir.absolutePath}",
        )
    }

    private fun state(f: File): String =
        if (f.isFile) "${f.length()} bytes, written ${time(f.lastModified())}" else "none"

    internal fun time(ms: Long): String =
        if (ms <= 0L) "unknown" else SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(ms))
}
