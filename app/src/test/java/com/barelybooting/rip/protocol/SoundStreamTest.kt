package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** ANSI music and the bell: what reaches the grid, what reaches the speaker. JVM tests. */
class SoundStreamTest {
    private val so = "\u000e"
    private val grid = ByteArrayOutputStream()
    private var bells = 0
    private val tunes = ArrayList<Tune>()
    private var stream = SoundStream({ grid.write(it) }, { bells++ }, { tunes.add(it) })

    private fun feed(s: String) = s.forEach { stream.accept(it.code) }
    private fun shown() = grid.toByteArray().toString(Charsets.ISO_8859_1)
    private fun fresh() {
        grid.reset(); bells = 0; tunes.clear()
        stream = SoundStream({ grid.write(it) }, { bells++ }, { tunes.add(it) })
    }

    private fun hz(s: String): List<Double> {
        fresh()
        feed("\u001b[|$s$so")
        return tunes.single().notes.map { it.hz }
    }

    // ---- music ----

    @Test
    fun theThreeIntroducersPlayAndShowNothing() {
        for (intro in listOf("\u001b[MF", "\u001b[MB", "\u001b[MMF", "\u001b[NMF", "\u001b[|MF", "\u001b[M", "\u001b[N", "\u001b[|")) {
            for (end in listOf("\u000e", "\u001e")) {
                fresh()
                feed("a${intro}T120 O3 C$end" + "b")
                assertEquals("ab", shown(), intro)
                assertEquals(1, tunes.size, intro)
                assertEquals(261.63, tunes[0].notes.single().hz, 0.01)
            }
        }
    }

    @Test
    fun pitchesFollowGwBasic() {
        // Octave 3 starts with middle C; the default octave is 4.
        assertEquals(440.0, hz("O3A")[0], 0.01)
        assertEquals(880.0, hz("A")[0], 0.01)
        assertEquals(listOf(hz("O3C#")[0]), hz("O3D-"))
        assertEquals(hz("O3C#"), hz("O3C+"))
        assertEquals(261.63, hz("N37")[0], 0.01)
        assertEquals(32.70, hz("N1")[0], 0.01)
        assertEquals(0.0, hz("N0")[0])
        assertEquals(hz("O3B")[0] * 2, hz("O3>B")[0], 0.01)
        assertEquals(hz("O3B")[0] / 2, hz("O3<B")[0], 0.01)
        assertEquals(hz("O0C"), hz("O0<<<C"))
        assertEquals(hz("O6C"), hz("O6>>>C"))
        assertEquals(hz("O6C"), hz("O999999999999C"))
        assertEquals(0.0, hz("N85")[0])
        assertEquals(0.0, hz("N99999999999999")[0])
    }

    @Test
    fun lengthsTempoDotsAndArticulation() {
        fun note(s: String): Note {
            fresh(); feed("\u001b[|$s$so"); return tunes.single().notes.single()
        }
        // T120 L4: a quarter note is 500 ms; MN sounds 7/8 of it.
        assertEquals(437.5, note("C").soundMs, 0.01)
        assertEquals(62.5, note("C").restMs, 0.01)
        assertEquals(500.0, note("MLC").soundMs, 0.01)
        assertEquals(375.0, note("MSC").soundMs, 0.01)
        assertEquals(1000.0, note("MLC2").soundMs, 0.01)
        assertEquals(125.0, note("MLL16C").soundMs, 0.01)
        assertEquals(750.0, note("MLC.").soundMs, 0.01)
        assertEquals(750.0, note("MLC...").soundMs, 0.01, "dots do not stack")
        assertEquals(250.0, note("MLT240C").soundMs, 0.01)
        assertEquals(500.0, note("P").restMs, 0.01)
        assertEquals(1000.0, note("R2").restMs, 0.01)
        // Clamps: tempo 32..255, length 1..64.
        assertEquals(240000.0 / 255 / 4, note("MLT99999999999C").soundMs, 0.01)
        assertEquals(240000.0 / 32 / 4, note("MLT0C").soundMs, 0.01)
        assertEquals(2000.0 / 64, note("MLL99999999999C").soundMs, 0.01)
        assertEquals(2000.0, note("MLL0C").soundMs, 0.01)
    }

    @Test
    fun settingsCarryOverToTheNextString() {
        feed("\u001b[|T240L8O2$so\u001b[|MLC$so")
        val n = tunes.last().notes.single()
        assertEquals(130.81, n.hz, 0.01)
        assertEquals(125.0, n.soundMs, 0.01)
    }

    @Test
    fun aTuneIsCappedInLength() {
        feed("\u001b[|T32L1" + "C".repeat(400) + so)
        assertEquals(SoundLimits.MAX_TUNE_MS, tunes.single().ms, 0.01)
    }

    // ---- everything else reaches the grid unchanged ----

    @Test
    fun ordinaryScreensAreByteIdentical() {
        val screens = listOf(
            "\u001b[2J\u001b[1;37;44mMAIN MENU\u001b[0m\r\nYour choice: ",
            "\u001b[M", "\u001b[M\r\n", "\u001b[2M text", "\u001b[MHello there!", "\u001b[MTHE END.", "\u001b[MDO NOT\r\n",
            "\u001b[N?", "\u001b[|x", "\u001b\u001b[MC$so", "\u001b]0;title\u001b[MFC$so\u0007more",
            "\u001b[M$so", "\u001b[M  \u001e", "plain \u000e shift out \u001e", "\u001b[\u001b[1m", "\u001b",
            "\u001b[MCDE\u001b[K", "\u001b[MFT\r", "\u001b[MC#+!",
        )
        for (s in screens) {
            fresh()
            feed(s)
            stream.release()
            assertEquals(s, shown(), s.replace("\u001b", "ESC"))
            assertEquals(0, tunes.size)
        }
    }

    @Test
    fun aDeleteLineFollowedByTextIsHandedBackAtOnce() {
        feed("\u001b[MHi")
        assertEquals("\u001b[MHi", shown())
    }

    @Test
    fun anEndlessStringIsHandedBack() {
        val s = "\u001b[M" + "C".repeat(100_000)
        feed(s)
        assertTrue(shown().length >= s.length - SoundLimits.MAX_STRING, "held ${s.length - shown().length} bytes")
        stream.release()
        assertEquals(s, shown())
        assertEquals(0, tunes.size)
    }

    @Test
    fun releaseShowsAHeldStringAndTheStreamGoesOn() {
        feed("\u001b[MADD ")
        assertTrue(stream.holding)
        assertEquals("", shown())
        stream.release()
        assertEquals("\u001b[MADD ", shown())
        feed("x\u001b[|C$so")
        assertEquals("\u001b[MADD x", shown())
        assertEquals(1, tunes.size)
    }

    // ---- bell ----

    @Test
    fun belRingsAndStillReachesTheGrid() {
        feed("a\u0007b")
        assertEquals("a\u0007b", shown())
        assertEquals(1, bells)
    }

    @Test
    fun aBelThatEndsAnOscStringDoesNotRing() {
        feed("\u001b]0;title\u0007")
        assertEquals(0, bells)
        feed("\u0007")
        assertEquals(1, bells)
        fresh()
        feed("\u001bPx\u001b\\\u0007")
        assertEquals(1, bells)
    }

    // ---- Sixel pictures that do not end in ESC \ ----

    private fun sixel(s: String) {
        fresh()
        stream = SoundStream({ grid.write(it) }, { bells++ }, { tunes.add(it) }, sixel = true)
        feed(s)
        stream.release()
    }

    @Test
    fun aSixelPictureEndsAsOnTheGrid() {
        for (end in listOf("\u0018", "\u001a", "\u001b[0m", "\u001b\\", "\u001b\u001b\\")) {
            val s = "\u001bP0;1q~~~${end}a\u0007"
            sixel(s)
            assertEquals(s, shown(), "every byte once")
            assertEquals(1, bells, s)
        }
        sixel("\u001bPq~\u0007~")
        assertEquals(0, bells, "BEL does not end a picture")
        sixel("\u001bPq~\u001b[|C$so")
        assertEquals("\u001bPq~", shown())
        assertEquals(1, tunes.size)
    }

    @Test
    fun otherStringsAndOtherModesEndAsBefore() {
        for (s in listOf("\u001b]0;t\u0018\u0007\u0007", "\u001bPx\u0018\u0007\u0007", "\u001bP1\u0018\u0007\u0007")) {
            sixel(s)
            assertEquals(s, shown())
            assertEquals(1, bells, s)
        }
        fresh()
        feed("\u001bPq~\u0018\u0007\u0007")
        assertEquals(1, bells, "without Sixel, CAN ends nothing")
        fresh()
        feed("\u001bPq~\u001b[0m\u0007\u0007")
        assertEquals(1, bells, "without Sixel, another sequence ends nothing")
    }

    // ---- packets ----

    @Test
    fun splittingAtEveryByteChangesNothing() {
        val input = "Hi\u0007\u001b[MFT150O3CDE.P8>F#-$so ok\u001b[MNEXT\r\n\u001b[1;31mred\u001b[|L8ABC\u001e\u0007end"
        val whole = run(listOf(input))
        for (i in 0..input.length) assertEquals(whole, run(listOf(input.substring(0, i), input.substring(i))), "cut at $i")
        assertEquals(whole, run(input.map { it.toString() }))
        assertEquals(2, whole.third)
        assertEquals("Hi\u0007 ok\u001b[MNEXT\r\n\u001b[1;31mred\u0007end", whole.first)
    }

    /** Through RipMux, as the app does it: flush() after every packet. */
    private fun run(packets: List<String>): Triple<String, List<Tune>, Int> {
        fresh()
        val mux = RipMux("RIPSCRIP015410", { stream.accept(it) }, {}, {})
        for (p in packets) {
            p.forEach { mux.accept(it.code) }
            mux.flush()
        }
        mux.finish()
        stream.release()
        return Triple(shown(), tunes.toList(), bells)
    }

    @Test
    fun randomHostileBytesAreOnlyEverDelayedOrPlayed() {
        val rnd = Random(20261227)
        val alphabet = "\u001b\u001b[[MMN|]CDEFTOL0123456789#.<> \u000e\u0007\\x\r"
        repeat(2_000) {
            val s = String(CharArray(rnd.nextInt(60)) { alphabet[rnd.nextInt(alphabet.length)] })
            fresh()
            feed(s)
            stream.release()
            if (tunes.isEmpty()) assertArrayEquals(s.toByteArray(Charsets.ISO_8859_1), grid.toByteArray(), s)
        }
    }
}
