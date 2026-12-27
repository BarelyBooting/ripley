package com.barelybooting.rip.session

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Where broken downloads wait: who finds them again, how long, how much, and what their names give away. */
class PartialFilesTest {

    @TempDir
    lateinit var top: File
    private val dir get() = File(top, PartialFiles.DIR)
    private var now = System.currentTimeMillis()
    private fun store(max: Long = 1000, usable: Long = Long.MAX_VALUE) = PartialFiles(dir, { now }, max) { usable }
    private fun key(name: String = "a.zip", size: Long = 100, stamp: String = "0") = PartialKey(name.toByteArray(), size, stamp)
    private fun names() = dir.list().orEmpty().toList()

    private fun keep(p: Partials, k: PartialKey, bytes: ByteArray) =
        p.start(k)!!.let { it.write(bytes, bytes.size); assertTrue(it.keep()) }

    @Test
    fun aKeptPartIsFoundOnlyForTheSameBoardNameSizeAndDate() {
        val p = store().forBoard("bbs.example")
        keep(p, key(), byteArrayOf(1, 2, 3))
        assertEquals(3L, p.find(key()))
        assertEquals(3L, store().forBoard(" BBS.example").find(key()))
        assertNull(p.find(key(name = "b.zip")))
        assertNull(p.find(key(size = 101)))
        assertNull(p.find(key(stamp = "1")))
        assertNull(store().forBoard("other.example").find(key()))
        // Going on adds to it, and a second break keeps both parts.
        val r = p.resume(key())!!
        assertArrayEquals(byteArrayOf(1, 2, 3), r.input().use { it.readBytes() })
        r.truncate(2)
        r.write(byteArrayOf(9, 9), 1)
        assertEquals(3L, r.length)
        assertTrue(r.keep())
        assertArrayEquals(byteArrayOf(1, 2, 9), p.resume(key())!!.let { c -> c.input().use { it.readBytes() }.also { c.abandon() } })
    }

    @Test
    fun nothingTheBoardSentIsPartOfAPath() {
        val p = store().forBoard("bbs.example")
        for (evil in listOf("../../databases/x", "/etc/passwd", "C:\\x", "", "a\u0000b", "x".repeat(5000))) {
            keep(p, key(name = evil), byteArrayOf(1))
        }
        assertEquals(6, names().size)
        assertTrue(names().all { Regex("[0-9a-f]{64}\\.part").matches(it) }, names().toString())
        assertEquals(listOf(PartialFiles.DIR), top.list()!!.toList())
        // Fields cannot run into each other.
        assertFalse(PartialFiles.nameOf("ab", key("c")) == PartialFiles.nameOf("a", key("bc")))
    }

    @Test
    fun withoutAWordFromThePersonNothingStays() {
        val s = store()
        val p = s.forBoard("h")
        p.start(key())!!.also { it.write(byteArrayOf(1), 1) }.abandon()
        assertEquals(emptyList<String>(), names())
        // The app was closed in the middle.
        val c = p.start(key())!!
        c.write(byteArrayOf(1), 1)
        assertNull(p.find(key()))
        assertEquals(1, names().size)
        c.input().close()
        c.truncate(1)
        c.abandon()
        File(dir, "new123.tmp").writeBytes(byteArrayOf(1))
        s.tidy()
        assertEquals(emptyList<String>(), names())
        // One kept earlier survives a second break that nobody answered.
        keep(p, key(), byteArrayOf(1))
        p.resume(key())!!.also { it.write(byteArrayOf(2), 1) }.abandon()
        s.tidy()
        assertEquals(2L, p.find(key()))
        p.resume(key())!!.delete()
        assertNull(p.find(key()))
    }

    @Test
    fun theyAgeOutAndTheOldestMakeRoom() {
        val s = store(max = 250)
        val p = s.forBoard("h")
        for (n in 1..3) {
            keep(p, key("f$n"), ByteArray(100))
            now += 60_000
        }
        assertNull(p.find(key("f1")))
        assertEquals(100L, p.find(key("f2")))
        assertEquals(100L, p.find(key("f3")))
        now += PartialFiles.MAX_AGE_MS
        assertNull(p.find(key("f3")), "too old is as good as gone, tidied or not")
        s.tidy()
        assertEquals(emptyList<String>(), names())
        keep(p, key("f4"), ByteArray(10))
        now -= 10 * PartialFiles.DAY_MS
        s.tidy()
        assertEquals(emptyList<String>(), names(), "a date in the future says nothing about the age")
    }

    @Test
    fun noRoomMeansNoCopyAndClearRemovesAll() {
        val k = key(size = 200)
        assertNull(store(usable = 400).forBoard("h").start(k), "room for the document alone is not enough")
        assertNull(store(max = 199).forBoard("h").start(k))
        val s = store()
        keep(s.forBoard("h"), k, ByteArray(5))
        // Starting again drops the old part at once.
        assertNotNull(s.forBoard("h").start(k)?.also { it.abandon() })
        assertNull(s.forBoard("h").find(k))
        keep(s.forBoard("h"), k, ByteArray(5))
        File(dir, "new1.tmp").writeBytes(ByteArray(3))
        assertTrue(s.clear())
        assertEquals(emptyList<String>(), names())
    }
}
