package com.barelybooting.rip.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.barelybooting.rip.data.RipFiles.Result
import com.barelybooting.rip.ui.AboutText
import com.barelybooting.rip.ui.RipFilesText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** #6: names, limits, the store and the words. The parser itself is native: tests/native-host/check_user_files.py. */
class RipFilesTest {
    /** DataStore's second write to one file fails on a Windows JVM (ProfileMigrationTest), so this one is in memory. */
    private class MemoryStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        var writes = 0
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = transform(state.value).also { state.value = it; writes++ }
    }

    private val memory = MemoryStore()
    private var asked = 0
    private val store = RipFilesStore(memory) { name, bytes -> asked++; if (name == "OTHER.CHR") 2 else if (bytes[0] == 0.toByte()) 4 else 0 }

    private fun add(vararg files: Pair<String?, ByteArray?>) = runBlocking {
        store.add(files.asSequence().map { PickedRipFile(it.first, it.second) }).map { it.result }
    }

    private fun stored() = runBlocking { store.files.first() }

    @Test
    fun onlyDosNamesOfTheFourKindsAreTaken() {
        assertEquals("TRIP.CHR", RipFiles.cleanName("trip.chr"))
        assertEquals("A1$-~.ICN", RipFiles.cleanName("A1$-~.Icn"))
        for (bad in listOf(
            null, "", "TRIP", ".ICN", "TRIP.CHR.txt", "TOOLONGNAME.ICN", "../A.ICN", "A/B.ICN", "A\\B.ICN", "A B.ICN", "A.B.ICN", "A.EXE",
            "A.ICN\n", "\u0000.ICN", "\u0131.ICN", "\u017F.ICN", "A.\u0131CN", "\u202EA.ICN",
        )) assertNull(RipFiles.cleanName(bad), "$bad")
    }

    @Test
    fun goodFilesAreStoredUnderTheirCleanNameAndTheRestIsExplained() {
        val font = byteArrayOf(1, 2)
        val icon = byteArrayOf(3)
        assertEquals(
            listOf(Result.ADDED, Result.ADDED, Result.BAD_NAME, Result.UNKNOWN_FONT, Result.DAMAGED, Result.UNREADABLE, Result.BAD_SIZE, Result.BAD_SIZE),
            add(
                "trip.chr" to font, "OWN.ICN" to icon, "photo.jpg" to icon, "OTHER.CHR" to font, "BAD.ICN" to byteArrayOf(0),
                "GONE.ICN" to null, "EMPTY.ICN" to ByteArray(0), "BIG.ICN" to ByteArray(RipFiles.MAX_FILE + 1) { 1 },
            ),
        )
        assertEquals(4, asked, "only files with a good name and size reach the parser")
        assertEquals(listOf("OWN.ICN", "TRIP.CHR"), stored().keys.toList())
        assertArrayEquals(font, stored().getValue("TRIP.CHR"))
        assertEquals(1, memory.writes, "one write for all")
    }

    @Test
    fun aRefusedFileChangesNothingAndAGoodOneReplaces() {
        add("OWN.ICN" to byteArrayOf(1))
        assertEquals(listOf(Result.DAMAGED), add("OWN.ICN" to byteArrayOf(0)))
        assertEquals(1, memory.writes)
        assertArrayEquals(byteArrayOf(1), stored().getValue("OWN.ICN"))
        assertEquals(listOf(Result.ADDED), add("own.icn" to byteArrayOf(9)))
        assertArrayEquals(byteArrayOf(9), stored().getValue("OWN.ICN"))
        runBlocking { store.remove("OWN.ICN") }
        assertTrue(stored().isEmpty())
        add("A.ICN" to byteArrayOf(1), "B.ICN" to byteArrayOf(1))
        runBlocking { store.clear() }
        assertTrue(stored().isEmpty())
    }

    @Test
    fun theLimitsHoldOverAllFiles() {
        val one = byteArrayOf(1)
        val many = (0..RipFiles.MAX_ICONS).map { "I$it.ICN" to one }.toTypedArray()
        val results = add(*many)
        assertEquals(RipFiles.MAX_ICONS, results.count { it == Result.ADDED })
        assertEquals(Result.FULL, results.last())
        assertEquals(listOf(Result.ADDED, Result.ADDED), add("I0.ICN" to one, "TRIP.CHR" to one), "replacing one, and a font, still fit")
        runBlocking { store.clear() }
        val full = ByteArray(RipFiles.MAX_FILE) { 1 }
        val big = add(*(0..RipFiles.MAX_TOTAL / RipFiles.MAX_FILE).map { "B$it.ICN" to full }.toTypedArray())
        assertEquals(listOf(Result.FULL), big.filter { it != Result.ADDED })
        assertEquals(RipFiles.MAX_TOTAL, stored().values.sumOf { it.size })
    }

    @Test
    fun kotlinAndTheNativeHeaderAgree() {
        var root = File(System.getProperty("user.dir")).absoluteFile
        while (!File(root, "app/src/main/cpp").exists()) root = root.parentFile
        val header = File(root, "app/src/main/cpp/standin/ripley_user_files.h").readText()
        fun define(name: String) = Regex("""#define $name\s+(.+?)\s*(?:/\*|\n)""").find(header)!!.groupValues[1]
        assertEquals("${RipFiles.MAX_FILE}", define("RIPLEY_UF_MAX_FILE"))
        assertEquals("(3 * 1024 * 1024)", define("RIPLEY_UF_MAX_TOTAL"))
        assertEquals(3 * 1024 * 1024, RipFiles.MAX_TOTAL)
        assertEquals("${RipFiles.MAX_ICONS}", define("RIPLEY_UF_MAX_ICONS"))
        val codes = Regex("""RIPLEY_UF_(\w+) = (\d)""").findAll(header).associate { it.groupValues[1] to it.groupValues[2].toInt() }
        assertEquals(mapOf("OK" to 0, "NAME" to 1, "FONT" to 2, "SIZE" to 3, "DAMAGED" to 4, "FULL" to 5), codes)
        assertEquals(codes.values.toList(), Result.entries.mapNotNull { it.code })
        assertEquals(Result.DAMAGED, Result.of(99), "an unknown answer is never a success")
        val impl = File(root, "app/src/main/cpp/standin/ripley_user_files_impl.h").readText()
        RipFiles.FONTS.forEach { assertTrue(impl.contains("\"${it.removeSuffix(".CHR")}\""), it) }
    }

    @Test
    fun aboutSaysWhenUserFilesAreInUse() {
        assertNull(RipFilesText.inUse(0, 0))
        assertEquals("RIP screens are drawn with files you added: 1 font.", RipFilesText.inUse(1, 0))
        assertEquals("RIP screens are drawn with files you added: 10 fonts and 1 icon.", RipFilesText.inUse(10, 1))
        assertTrue(AboutText.fullText().contains("Historical BGI fonts and TeleGrafix icons are not included."))
    }

    @Test
    fun theOutcomeNamesTheFirstFewAndCleansNames() {
        val bad = (1..7).map { RipFileOutcome("F$it.ICN", Result.DAMAGED) }
        val text = RipFilesText.outcome(listOf(RipFileOutcome("A.ICN", Result.ADDED)) + bad)
        assertTrue(text.startsWith("Added 1 file.\nF1.ICN: damaged"), text)
        assertTrue(text.endsWith("2 more files not added."), text)
        assertFalse(text.contains("F6.ICN"))
        val hostile = RipFilesText.outcome(listOf(RipFileOutcome("a\u001B[2Jb\n" + "x".repeat(500), Result.BAD_NAME), RipFileOutcome(null, Result.UNREADABLE)))
        assertFalse(hostile.contains('\u001B'))
        assertTrue(hostile.lines().size == 3 && hostile.lines()[1].length < 200, hostile)
        assertTrue(hostile.endsWith("A file: could not be read."), hostile)
        Result.entries.forEach { assertTrue(RipFilesText.reason(it).isNotEmpty()) }
    }
}
