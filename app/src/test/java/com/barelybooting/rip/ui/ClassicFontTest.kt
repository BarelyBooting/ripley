package com.barelybooting.rip.ui

import com.barelybooting.rip.protocol.Ansi
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** The classic terminal font: the packaged file is the recorded third-party one, and covers CP437. */
class ClassicFontTest {
    private val root: File by lazy {
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "app/src/main/AndroidManifest.xml").exists() }
    }
    private val file get() = File(root, "app/src/main/assets/${PcGlyphs.ASSET}")
    private val glyphs by lazy { PcGlyphs(file.readBytes()) }

    private fun rows(i: Int) = (0 until PcGlyphs.H).map { y -> (0 until PcGlyphs.W).joinToString("") { x -> if (glyphs.pixel(i, x, y)) "#" else "." } }
    private fun blank(i: Int) = rows(i).none { '#' in it }

    @Test
    fun theFile_isTheRecordedDominusFont_andItsLicenceShips() {
        assertArrayEquals(File(root, "third_party/dominus/d16cp437.fnt").readBytes(), file.readBytes())
        assertArrayEquals(
            File(root, "third_party/dominus/LICENSE-OFL-1.1.txt").readBytes(),
            File(root, "app/src/main/assets/licences/DOMINUS-SIL-OFL-1.1.txt").readBytes(),
        )
    }

    @Test
    fun everyCp437Character_hasItsOwnGlyph() {
        for (b in 32..255) {
            if (b == 127) continue
            assertEquals(b, PcGlyphs.index(Ansi.CP[b]), "byte $b")
            // Only the space and the hard space are empty.
            assertEquals(b == 32 || b == 255, blank(b), "byte $b")
        }
        // The pictures a PC showed for bytes 1 to 31 and 127, as Unicode.
        val low = (0..0xFFFF).map { it.toChar() }.filter { PcGlyphs.index(it) in (1..31) + 127 }
        assertEquals((1..31).toList() + 127, low.map { PcGlyphs.index(it) }.sorted())
        assertTrue(((1..31) + 127).none(::blank))
        assertEquals(1, PcGlyphs.index('\u263A'))
        assertEquals(16, PcGlyphs.index('\u25BA'))
        assertEquals(31, PcGlyphs.index('\u25BC'))
    }

    @Test
    fun orientation_isRight() {
        // The left half block, the lower half block and a capital L, which has its foot at the bottom right.
        assertEquals(setOf("####...."), rows(0xDD).toSet())
        assertEquals(setOf("........"), rows(0xDC).take(8).toSet())
        assertEquals(setOf("########"), rows(0xDC).takeLast(8).toSet())
        assertTrue(rows('L'.code).last { '#' in it }.count { it == '#' } > rows('L'.code).first { '#' in it }.count { it == '#' })
    }

    @Test
    fun otherCharacters_areLeftToThePhonesFont() {
        for (c in listOf('\u0416', '\u4E2D', '\u20AC', '\uFFFD', '\uD83D', '\u0000', '\u001B')) assertEquals(-1, PcGlyphs.index(c), "U+%04X".format(c.code))
    }

    @Test
    fun aDamagedFile_isRefused() {
        assertThrows(IllegalArgumentException::class.java) { PcGlyphs(ByteArray(4095)) }
        assertFalse(PcGlyphs(ByteArray(4096)).pixel(255, 7, 15))
    }
}
