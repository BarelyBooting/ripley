package com.barelybooting.rip

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/**
 * JNI renderer on a device: the synthetic boundary and shape fixtures (tests/native-host/synthetic,
 * copied into the test assets by app/build.gradle.kts) must render to the same frame as the host harness.
 *
 * Expected values are the host harness renders, one process per file: FNV-1a over the RGB bytes of the
 * dumped frame (harness --dump, then the FNV in docs/M3-QUALIFICATION.md). The device side hashes the same
 * bytes from NativeRip.snapshot(), which expands palette entries the same way the host dump does.
 */
@RunWith(AndroidJUnit4::class)
class NativeRipBoundaryTest {
    // Expected values are the PATCHED host harness (RIPlib at the pin plus the patch layer, built from the
    // Android build's own riplib-src checkout), 2026-12-06. They replace the values of the unpatched renderer,
    // which are kept in the trailing comments. Checked: for each file the same pixels are lit and only colours
    // change, by at most 3 levels per channel, because the palette now follows the RIPterm-measured formula
    // (170, not RGB565's 172; docs/FONT-METRICS.md). pixels-0/1 are blank frames and are unchanged.
    // 2026-12-12 (lane RI-G): the render rounds since (source-row pixels/lines/fill, Bezier segments, stroke-font
    // labels: b4b6148, fe25955 and RI-E's 19aae3d) changed five frames. The new values come from the host harness
    // (tests/native-host build_harness.sh, built against this build's own patched riplib-src under app/.cxx, then
    // rip_harness --dump and FNV-1a over the PPM RGB bytes), not from the device. The device run is the comparison.
    private val expected = mapOf(
        "pixels-0.rip" to 0xb928f2d0e7a08325UL,
        "pixels-1.rip" to 0xb928f2d0e7a08325UL,
        "pixels-4095.rip" to 0xa3ad53c1a5510542UL, // was 0xd853a599c11bfd36
        "pixels-4096.rip" to 0xa3ad53c1a5510542UL,
        "pixels-4097.rip" to 0xa3ad53c1a5510542UL,
        "pixels-8191.rip" to 0x0b4757afacf07959UL, // 2026-12-12; was 0x950b27541ae69742, before that 0xfc944313b55fe600
        "pixels-8192.rip" to 0xeca16e728f9a2939UL, // 2026-12-12; was 0x01ed404a7a2c1834, before that 0x7e9791131a06b0fe
        "pixels-8193.rip" to 0xeca16e728f9a2939UL,
        "pixels-16384.rip" to 0xecf211ebe20c4adfUL, // 2026-12-12; was 0x59bafb63fd37ff3f, before that 0xc3b6a6d64ca158c1
        "mixed-ansi.rip" to 0xa496b80ae9147385UL, // was 0x2d23ce02a9db4b09
        "shapes.rip" to 0x150d439327ed4e17UL, // 2026-12-27 (bar ends with its source row); was 0x61468d1b713537fd, before that 0xcc747e5f65d3d4f7, before that 0xa599d97b8684b1e1
        // Issue #4 leak scenes, 2026-12-27: with the fill outside the outline these hashes change.
        "fill-bezier.rip" to 0x9aae7bdd485ffeb1UL,
        "fill-edge.rip" to 0xe619edcb0ea62226UL,
        // Text paths (font 0 sizes 1 and 2, stroke fonts 1, 4 and 6): host harness built from the Android build's own
        // patched checkout, 2026-12-06. No earlier value exists; the fixture is new.
        "text.rip" to 0x7df918598dd700c5UL, // 2026-12-27 (earlier letters restored in six faces); was 0x3a8830f3b5bd811f, before that 0xfc806acc147726df, before that 0x7301e01364f8017d, before that 0x0864afd6c22cc260
    )

    private val context get() = InstrumentationRegistry.getInstrumentation().context

    private fun fixture(name: String): ByteArray = context.assets.open(name).use { it.readBytes() }

    private fun fnvRgb(px: IntArray): ULong {
        var h = 0xcbf29ce484222325UL
        for (p in px) {
            for (c in intArrayOf((p shr 16) and 255, (p shr 8) and 255, p and 255)) {
                h = h xor c.toULong()
                h *= 0x100000001b3UL
            }
        }
        return h
    }

    /** Renders the stream in pieces of [step] bytes (0 = one call), returns the frame hash and drained tx. */
    private fun render(stream: ByteArray, step: Int): Pair<ULong, ByteArray> {
        NativeRip.reset()
        if (step == 0) {
            NativeRip.feed(stream)
        } else {
            var off = 0
            while (off < stream.size) {
                val m = minOf(step, stream.size - off)
                NativeRip.feed(stream.copyOfRange(off, off + m))
                off += m
            }
        }
        assertFalse("coordinate mode unsupported", NativeRip.unsupported())
        val px = IntArray(640 * 400)
        NativeRip.snapshot(px)
        return fnvRgb(px) to (NativeRip.drain() ?: ByteArray(0))
    }

    @Test
    fun wholeAndSplitRendersMatchHost() {
        for ((name, want) in expected) {
            val stream = fixture(name)
            for (step in intArrayOf(0, 1, 4096, 8192)) {
                val (hash, tx) = render(stream, step)
                assertEquals("$name step=$step frame hash", want, hash)
                assertArrayEquals("$name step=$step tx", ByteArray(0), tx)
            }
        }
    }

    /** Guard in both directions: a planted wrong expectation must be reported as a mismatch. */
    @Test
    fun plantedWrongExpectationIsDetected() {
        val stream = fixture("shapes.rip")
        val (hash, _) = render(stream, 0)
        assertThrows(AssertionError::class.java) {
            assertEquals("planted", expected.getValue("shapes.rip") xor 1UL, hash)
        }
    }
}
