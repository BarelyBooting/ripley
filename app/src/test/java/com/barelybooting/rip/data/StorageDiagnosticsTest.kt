package com.barelybooting.rip.data

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class StorageDiagnosticsTest {
    @TempDir lateinit var tmp: File

    private fun dir(name: String) = File(tmp, name).apply { mkdirs() }

    @Test fun reportsCountsFilesAndTimes_withoutHostsOrKeys() {
        val files = dir("files")
        File(files, "datastore").mkdirs()
        File(files, "datastore/bbs_profiles.preferences_pb").writeBytes(ByteArray(124))
        File(files, "known_hosts").writeText("[secret.example]:2290 ssh-ed25519 AAAAC3NzaSECRETKEY\n\n")
        val text = StorageDiagnostics.lines(files, 1, 1_765_000_000_000L, 0L, "com.google.android.packageinstaller", 90006L, "c8d1c8af", 0)
            .joinToString("\n")
        assertTrue(text.contains("Saved BBSes: 1"), text)
        assertTrue(text.contains("List file: 124 bytes"), text)
        assertTrue(text.contains("rc3 file: none"), text)
        assertTrue(text.contains("Trusted host keys: 1"), text)
        assertTrue(text.contains("Installed first: 2025-12-06"), text)
        assertTrue(text.contains("Last updated: unknown"), text)
        assertTrue(text.contains("Installed by: com.google.android.packageinstaller"), text)
        assertTrue(text.contains("signer c8d1c8af"), text)
        assertFalse(text.contains("secret.example"), "no host names")
        assertFalse(text.contains("SECRETKEY"), "no keys")
    }

    @Test fun emptyDataFolder_saysNone() {
        val text = StorageDiagnostics.lines(dir("f"), 0, 0L, 0L, null, 1L).joinToString("\n")
        assertTrue(text.contains("List file: none"), text)
        assertTrue(text.contains("Trusted host keys: 0 (none)"), text)
        assertTrue(text.contains("Installed by: unknown"), text)
    }
}
