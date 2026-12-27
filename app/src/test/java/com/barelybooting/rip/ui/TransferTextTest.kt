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
}
