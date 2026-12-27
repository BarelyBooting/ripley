package com.barelybooting.rip.ui

import com.barelybooting.rip.protocol.TransferFault
import com.barelybooting.rip.session.TransferState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TransferTextTest {
    private fun ended(fault: TransferFault?, partial: TransferState.Partial = TransferState.Partial.NONE, files: Int = 0, upload: Boolean = false) =
        TransferState.Ended(upload, "a.zip", files, fault, partial)

    @Test
    fun aStoppedDownloadIsNeverCalledSaved() {
        for (f in TransferFault.entries) for (p in TransferState.Partial.entries) {
            val e = ended(f, p)
            assertEquals("Transfer not finished", TransferText.endedTitle(e))
            val body = TransferText.endedBody(e)
            assertTrue(TransferText.reason(f) in body)
            assertEquals(p != TransferState.Partial.NONE, "incomplete file" in body)
            assertTrue('\u2014' !in body)
        }
        assertTrue("1 earlier file is complete." in TransferText.endedBody(ended(TransferFault.CANCELLED_HERE, files = 1)))
        assertEquals("File saved", TransferText.endedTitle(ended(null, files = 1)))
        assertEquals("No file transferred", TransferText.endedTitle(ended(null)))
        assertEquals("File sent", TransferText.endedTitle(ended(null, files = 1, upload = true)))
    }

    @Test
    fun progressAndSizesReadPlainly() {
        val r = TransferState.Running("a", false, 1536 * 1024, 3L * 1024 * 1024, 1024)
        assertEquals("1.5 MB of 3.0 MB (50%)", TransferText.progress(r))
        assertEquals("1.0 KB per second, about 25 min 36 s left", TransferText.rate(r))
        assertEquals("500 bytes", TransferText.progress(r.copy(done = 500, total = null)))
        assertEquals("0 bytes", TransferText.progress(r.copy(done = 0, total = 0)))
        assertEquals("", TransferText.rate(r.copy(bytesPerSecond = 0)))
        assertEquals("1 h 1 min", TransferText.duration(3660))
        assertEquals("1.0 GB", TransferText.bytes(1L shl 30))
        assertEquals(null, TransferText.more(0))
    }

    @Test
    fun batchesFillerAndKeptPartsAreSaidPlainly() {
        val r = TransferState.Running("b", false, 1024, 2048, 0, TransferState.Batch(2, 5, 1024, 10_240))
        assertEquals("File 2 of 5, 2.0 KB of 10.0 KB in all", TransferText.batch(r))
        assertEquals("File 2 of 5", TransferText.batch(r.copy(batch = r.batch!!.copy(total = null))))
        assertEquals(0.2f, TransferText.batchFraction(r))
        assertEquals(null, TransferText.batch(r.copy(batch = null)))
        // What the board claims cannot push the bar past its end.
        assertEquals(1f, TransferText.batchFraction(r.copy(batch = TransferState.Batch(1, 2, 1 shl 20, 10))))
        val some = ended(null, files = 3, upload = true).copy(skipped = 2)
        assertEquals("Files sent", TransferText.endedTitle(some))
        assertEquals("The board has all of 3 files. The board did not take 2 files. It may already have files with those names.", TransferText.endedBody(some))
        assertTrue("left them in the file" in TransferText.endedBody(ended(null, files = 1).copy(filler = 40)))
        assertTrue("40 bytes of filler" in TransferText.endedBody(ended(null, files = 1, upload = true).copy(filler = 40)))
        val kept = ended(TransferFault.CONNECTION_LOST, TransferState.Partial.REMOVED).copy(keep = 2048)
        assertTrue("RIPley can keep the 2.0 KB that arrived, for up to 14 days" in TransferText.endedBody(kept))
        assertTrue("It stopped at a.zip." in TransferText.endedBody(ended(TransferFault.NO_ANSWER, files = 1)))
    }

    @Test
    fun noTransferTextHasALongDash() {
        val all = TransferText::class.java.declaredFields.filter { it.type == String::class.java }.map { it.isAccessible = true; it.get(null) as String } +
            com.barelybooting.rip.protocol.ManualProtocol.entries.flatMap { listOf(TransferText.protocol(it), TransferText.aboutProtocol(it)) } +
            com.barelybooting.rip.session.TransferNote.entries.map(TransferText::note)
        assertTrue(all.size > 30, "population too small: ${all.size}")
        for (t in all) assertTrue('\u2014' !in t && '\u2013' !in t, t)
    }
}
