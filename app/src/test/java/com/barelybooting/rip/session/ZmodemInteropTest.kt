package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.Wire
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.CleanupMode
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/**
 * #9: RIPley's ZMODEM, YMODEM and XMODEM against lrzsz, run as a separate process over pipes. Where `sz` and `rz` are missing (neither on
 * the PATH nor, on Windows, in WSL) these tests are reported as skipped: could not run, not passed.
 */
@Timeout(180)
class ZmodemInteropTest {

    // Not cleaned by JUnit: on Windows the WSL side can hold the folder for a moment after its process ends.
    @TempDir(cleanup = CleanupMode.NEVER)
    lateinit var dir: File

    @AfterEach
    fun tidy() {
        for (i in 1..50) if (dir.deleteRecursively()) return else Thread.sleep(100)
    }

    private val prefix: List<String>? by lazy {
        val windows = "win" in System.getProperty("os.name").lowercase()
        listOf(emptyList(), if (windows) listOf("wsl.exe", "-e") else null).filterNotNull().firstOrNull { p ->
            listOf("sz", "rz").all { tool ->
                try {
                    val r = ProcessBuilder(p + listOf(tool, "--version")).redirectErrorStream(true).start()
                    r.outputStream.close()
                    val said = r.inputStream.readBytes().decodeToString()
                    r.waitFor(60, TimeUnit.SECONDS) && r.exitValue() == 0 && "lrzsz" in said
                } catch (e: java.io.IOException) {
                    false
                }
            }
        }
    }

    private fun lrzsz(vararg args: String): Process {
        val p = prefix
        assumeTrue(p != null, "COULD NOT RUN: sz and rz (lrzsz) are not installed")
        return ProcessBuilder(p!! + args).directory(dir).redirectError(File(dir, "stderr.txt")).start()
    }

    private fun zip(name: String): File = File(dir, name).also { f ->
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("random.bin"))
            z.write(Random(name.hashCode()).nextBytes(1_000_000))
            z.closeEntry()
        }
        assertTrue(f.length() > 1_000_000)
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Runs one process against one FileTransfer until the process ends. [act] is called on every state change. */
    private inner class Session(
        val p: Process,
        /** False: what sz writes comes through a Telnet board that never agreed to binary and does not add NUL after CR. */
        clean: Boolean,
        /** Flips a bit in up to this many places of the file's bytes. */
        var damage: Int = 0,
        private val partials: Partials? = null,
        /** Cut the line once this many bytes came from the process. */
        private val cutAfter: Int = Int.MAX_VALUE,
        /** Smaller pieces are the protocol's own answers, or its start, and stay as they are. */
        private val hurtFrom: Int = 1000,
        val act: Session.(TransferState?) -> Unit,
    ) {
        private val rnd = Random(damage)
        private val decoded = ByteArrayOutputStream()
        private val telnet = if (clean) null else Wire(ByteArrayOutputStream()) { decoded.write(it) }

        /** Returns [b] with one bit changed, now and then, once the file itself is under way. */
        private fun hurt(b: ByteArray): ByteArray {
            if (damage == 0 || b.size < hurtFrom || rnd.nextInt(8) != 0) return b
            damage--
            return b.copyOf().also { val i = rnd.nextInt(it.size); it[i] = (it[i].toInt() xor 4).toByte() }
        }

        private fun arrived(b: ByteArray): ByteArray {
            val w = telnet ?: return hurt(b)
            for (x in b) { w.accept(x.toInt()); if (x.toInt() == -1) w.accept(255) }
            return decoded.toByteArray().also { decoded.reset() }
        }

        val terminal = ByteArrayOutputStream()
        val states = ArrayList<TransferState?>()
        val wire = p.outputStream
        val t = FileTransfer({ quietly { wire.write(it); wire.flush() } }, {}, { terminal.write(it) }, { clean }, { states += it }, { System.nanoTime() / 1_000_000 }, partials = partials, frame = { telnet?.framing = it })
        private var acted = 0
        var blockBytes = 0L
            private set

        private fun quietly(f: () -> Unit) = try { f() } catch (ignored: java.io.IOException) { }

        /** [begin] starts a transfer that does not announce itself. */
        fun run(begin: Session.() -> Unit = {}): TransferState? {
            val lock = Any()
            begin()
            val reader = Thread {
                val buf = ByteArray(4096)
                var seen = 0
                while (true) {
                    val n = try { p.inputStream.read(buf) } catch (e: java.io.IOException) { -1 }
                    if (n < 0) break
                    synchronized(lock) { t.receive(arrived(buf.copyOf(n))) }
                    seen += n
                    if (seen >= cutAfter) { p.destroyForcibly(); quietly { wire.close() }; break }
                }
            }.apply { start() }
            while (reader.isAlive || acted < states.size) {
                val block = synchronized(lock) {
                    while (acted < states.size) act(states[acted++])
                    if (t.wantsSink) act(states.last())
                    t.tick()
                    t.nextBlock()
                }
                if (block != null) blockBytes += block.size
                if (block == null) Thread.sleep(2) else quietly { wire.write(hurt(block)); wire.flush() }
            }
            synchronized(lock) { t.connectionEnded() }
            assertTrue(p.waitFor(30, TimeUnit.SECONDS))
            return states.last { it != null }
        }
    }

    private fun download(args: List<String>, clean: Boolean, file: File, damage: Int = 0, thinkMs: Long = 0) {
        val sink = MemorySink()
        var thinkUntil = 0L
        val s = Session(lrzsz(*(listOf("sz", "-q") + args + file.name).toTypedArray()), clean, damage) {
            if (it is TransferState.Offer) t.acceptDownload()
            if (it is TransferState.File) {
                assertEquals(file.name, it.name)
                assertEquals(file.length(), it.size)
                if (thinkUntil == 0L) thinkUntil = System.currentTimeMillis() + thinkMs
            }
            if (t.wantsSink && System.currentTimeMillis() >= thinkUntil) {
                t.saveTo(sink)
            }
        }
        val end = s.run() as TransferState.Ended
        assertEquals(TransferState.Ended(false, file.name, 1, null, TransferState.Partial.NONE), end)
        assertTrue(sink.committed)
        assertTrue(damage == 0 || s.damage < damage, "the damage this test is about never happened")
        assertEquals(sha(file.readBytes()), sha(sink.bytes.toByteArray()))
        assertEquals(0, s.p.exitValue(), File(dir, "stderr.txt").readText())
        // Nothing of the protocol reached the screen.
        assertEquals("rz\r", s.terminal.toByteArray().decodeToString())
    }

    @Test
    fun downloadFromSz() = download(emptyList(), true, zip("down.zip"))

    @Test
    fun downloadFromSzOverTelnetWithoutBinary() = download(emptyList(), false, zip("down.zip"))

    @Test
    fun damagedDownloadFromSzIsRepaired() {
        val f = zip("down.zip")
        for (n in 1..12) download(emptyList(), true, f, damage = n)
    }

    @Test
    fun downloadFromSzWithCrc16AndLargeBlocks() {
        val f = zip("down.zip")
        download(listOf("-o"), true, f)
        download(listOf("-8"), true, f)
    }

    /** Off by default because it takes 80 s: sz gives up after a minute unless RIPley keeps it waiting. */
    @Test
    fun szWaitsWhileThePersonChooses() {
        assumeTrue(System.getenv("RIPLEY_SLOW_INTEROP") != null, "NOT RUN: set RIPLEY_SLOW_INTEROP to run it")
        download(emptyList(), true, zip("down.zip"), thinkMs = 80_000)
    }

    @Test
    fun batchFromSzTakingOneAndSkippingOne() {
        val a = zip("a.zip")
        val b = zip("b.zip")
        val sink = MemorySink()
        val end = Session(lrzsz("sz", "-q", a.name, b.name), true) {
            if (it is TransferState.Offer) t.acceptDownload()
            if (it is TransferState.File) { if (it.name == "a.zip") t.skipFile() else t.saveTo(sink) }
        }.run() as TransferState.Ended
        assertEquals(TransferState.Ended(false, "b.zip", 1, null, TransferState.Partial.NONE), end)
        assertEquals(sha(b.readBytes()), sha(sink.bytes.toByteArray()))
    }

    @Test
    fun cancellingADownloadStopsSz() {
        val f = File(dir, "big.bin").also { it.writeBytes(Random(1).nextBytes(8_000_000)) }
        val sink = object : TransferSink {
            var n = 0
            var gone = false
            override val free: Long? = null
            override fun open() {}
            override fun write(buf: ByteArray, len: Int) { n += len }
            override fun commit() {}
            override fun discard(): Boolean { gone = true; return true }
        }
        var asked = false
        val s = Session(lrzsz("sh", "-c", "sz -q big.bin; printf 'Menu: '"), true) {
            if (it is TransferState.Offer) t.acceptDownload()
            if (it is TransferState.File) t.saveTo(sink)
            if (it is TransferState.Running && !asked) { asked = true; Thread { Thread.sleep(300) }.apply { start(); join() }; t.cancel() }
        }
        val end = s.run() as TransferState.Ended
        assertEquals(com.barelybooting.rip.protocol.TransferFault.CANCELLED_HERE, end.fault)
        assertTrue(sink.gone)
        val shown = s.terminal.toByteArray().decodeToString()
        assertTrue(shown.endsWith("Menu: "), "the prompt after the cancel was lost: $shown")
        assertTrue(shown.length < 40, "transfer noise reached the terminal: ${shown.length} bytes")
    }

    @Test
    fun refusingStopsSz() {
        val f = zip("down.zip")
        val s = Session(lrzsz("sh", "-c", "sz -q ${f.name}; printf 'Menu: '"), true) { if (it is TransferState.Offer) t.refuse() }
        s.run()
        assertEquals("rz\rMenu: ", s.terminal.toByteArray().decodeToString())
        assertFalse(s.states.any { it is TransferState.Running })
    }

    private fun upload(vararg args: String, size: Int? = null, damage: Int = 0) {
        val bytes = if (size == null) zip("source.zip").readBytes() else Random(size).nextBytes(size)
        val s = Session(lrzsz("sh", "-c", "rz -q ${args.joinToString(" ")}; printf 'Menu: '"), true, damage) {
            if (it is TransferState.Offer) { assertTrue(it.upload); t.upload(MemorySource(bytes, "up.zip")) }
        }
        val end = s.run() as TransferState.Ended
        assertEquals(TransferState.Ended(true, "up.zip", 1, null, TransferState.Partial.NONE), end, File(dir, "stderr.txt").readText())
        assertTrue(damage == 0 || s.damage < damage, "the damage this test is about never happened")
        assertEquals(sha(bytes), sha(File(dir, "up.zip").readBytes()))
        assertEquals("Menu: ", s.terminal.toByteArray().decodeToString().substringAfter("receive."))
    }

    @Test
    fun uploadToRz() = upload("-b")

    @Test
    fun damagedUploadToRzIsRepaired() = (1..12).forEach { upload("-b", "-y", damage = it) }

    @Test
    fun uploadToRzWithEscapedControlsAndSmallFiles() {
        upload("-b", "-e", "-y")
        for (n in listOf(0, 1, 1024, 8192)) upload("-b", "-y", size = n)
    }

    @Test
    fun rzThatAlreadyHasTheFileSaysNo() {
        File(dir, "up.zip").writeText("old")
        val end = Session(lrzsz("rz", "-q", "-b", "-p"), true) {
            if (it is TransferState.Offer) t.upload(MemorySource(ByteArray(5000), "up.zip"))
        }.run() as TransferState.Ended
        assertEquals(com.barelybooting.rip.protocol.TransferFault.REFUSED_BY_BOARD, end.fault)
        assertEquals("old", File(dir, "up.zip").readText())
    }

    // ---- several files, and going on with a broken transfer ----

    @Test
    fun aBatchToRzArrivesInOneSessionAndSkippedFilesAreCounted() {
        val files = listOf(zip("one.zip").readBytes(), ByteArray(0), Random(4).nextBytes(70_000))
        File(dir, "up1.bin").writeText("old")
        val end = Session(lrzsz("rz", "-q", "-b", "-p"), true) {
            if (it is TransferState.Offer) t.upload(files.mapIndexed { i, b -> MemorySource(b, "up$i.bin") } + MemorySource(files[2], "last.bin"))
        }.run() as TransferState.Ended
        assertEquals(TransferState.Ended(true, "last.bin", 3, null, TransferState.Partial.NONE, skipped = 1), end)
        assertEquals("old", File(dir, "up1.bin").readText())
        assertEquals(sha(files[0]), sha(File(dir, "up0.bin").readBytes()))
        assertEquals(sha(files[2]), sha(File(dir, "up2.bin").readBytes()))
        assertEquals(sha(files[2]), sha(File(dir, "last.bin").readBytes()))
    }

    private class Folder : TransferFolder {
        val made = LinkedHashMap<String, MemorySink>()
        override fun create(name: String): TransferSink = MemorySink().also { made[name] = it }
    }

    @Test
    fun aBatchFromSzNeedsOneAnswer() {
        val files = (1..4).map { n -> File(dir, "f$n.bin").also { it.writeBytes(Random(n).nextBytes(n * 40_000)) } }
        val folder = Folder()
        var asked = 0
        val s = Session(lrzsz(*(listOf("sz", "-q") + files.map { it.name }).toTypedArray()), true) {
            if (it is TransferState.Offer) t.acceptDownload()
            if (it is TransferState.File && t.wantsSink) { asked++; assertTrue(t.saveAllIn(folder)) }
        }
        val end = s.run() as TransferState.Ended
        assertEquals(4, end.files)
        assertEquals(1, asked)
        for (f in files) assertEquals(sha(f.readBytes()), sha(folder.made[f.name]!!.bytes.toByteArray()))
        val batches = s.states.filterIsInstance<TransferState.Running>().map { it.batch!! }
        assertEquals(listOf(1, 2, 3, 4), batches.map { it.index }.distinct())
        assertTrue(batches.all { it.count == 4 && it.total == 400_000L }, batches.toString())
    }

    /** Cuts sz off in the middle, keeps the part, and lets a second sz finish it. */
    private fun brokenThenResumed(between: (File) -> Unit): Pair<List<TransferNote?>, MemorySink> {
        val f = zip("big.zip")
        val store = PartialFiles(File(dir, "kept"))
        val first = Session(lrzsz("sz", "-q", f.name), true, partials = store.forBoard("h"), cutAfter = 400_000) {
            if (it is TransferState.Offer) t.acceptDownload()
            if (it is TransferState.File) t.saveTo(MemorySink())
        }
        val cut = first.run() as TransferState.Ended
        assertEquals(com.barelybooting.rip.protocol.TransferFault.CONNECTION_LOST, cut.fault)
        assertTrue(cut.keep!! in 100_000..500_000, "kept ${cut.keep}")
        first.t.keepPartial()
        between(f)
        val sink = MemorySink()
        val second = Session(lrzsz("sz", "-q", f.name), true, partials = store.forBoard("h")) {
            if (it is TransferState.Offer) t.acceptDownload()
            if (it is TransferState.File && t.wantsSink) { assertEquals(cut.keep, it.keptBytes); t.saveTo(sink, resume = true) }
        }
        val end = second.run() as TransferState.Ended
        assertEquals(null, end.fault)
        assertEquals(sha(f.readBytes()), sha(sink.bytes.toByteArray()))
        assertEquals(emptyList<String>(), File(dir, "kept").list()!!.toList())
        return second.states.filterIsInstance<TransferState.Running>().map { it.note } to sink
    }

    @Test
    fun aBrokenDownloadFromSzGoesOnWhereItStopped() {
        val (notes, _) = brokenThenResumed {}
        assertTrue(TransferNote.CONTINUED in notes, "$notes")
        assertFalse(TransferNote.RESTARTED in notes, "$notes")
    }

    @Test
    fun aFileThatChangedOnTheBoardIsFetchedWhole() {
        val (notes, _) = brokenThenResumed { f ->
            // Same name, size and date, one other byte in the part that was kept.
            val date = f.lastModified()
            f.writeBytes(f.readBytes().also { it[50_000] = (it[50_000] + 1).toByte() })
            assertTrue(f.setLastModified(date))
        }
        assertTrue(TransferNote.RESTARTED in notes, "$notes")
        assertFalse(TransferNote.CONTINUED in notes, "$notes")
    }

    @Test
    fun anUploadGoesOnWhereRzStopped() {
        val bytes = zip("source.zip").readBytes()
        File(dir, "up.zip").writeBytes(bytes.copyOf(600_000))
        val s = Session(lrzsz("rz", "-q", "-b", "-r"), true) {
            if (it is TransferState.Offer) t.upload(MemorySource(bytes, "up.zip"))
        }
        val end = s.run() as TransferState.Ended
        assertEquals(null, end.fault, File(dir, "stderr.txt").readText())
        assertEquals(sha(bytes), sha(File(dir, "up.zip").readBytes()))
        // 400,000 bytes were missing. With escapes that is well below the million of the whole file.
        assertTrue(s.blockBytes in 400_000L..700_000L, "sent ${s.blockBytes} bytes, not just what rz was missing")
    }

    // ---- XMODEM and YMODEM ----

    private fun manualDownload(args: List<String>, batch: Boolean, files: List<File>, clean: Boolean = true, damage: Int = 0): TransferState.Ended {
        val folder = Folder()
        val one = MemorySink()
        val s = Session(lrzsz(*(args + files.map { it.name }).toTypedArray()), clean, damage, hurtFrom = 130) {
            if (it is TransferState.File && t.wantsSink) assertTrue(if (files.size > 1) t.saveAllIn(folder) else t.saveTo(one))
        }
        val end = s.run { if (batch) t.receiveYmodem() else t.receiveXmodem(one) } as TransferState.Ended
        assertEquals(null, end.fault, "$args " + File(dir, "stderr.txt").readText())
        assertTrue(damage == 0 || s.damage < damage, "the damage this test is about never happened")
        for (f in files) {
            val got = (if (files.size > 1) folder.made[f.name]!! else one).bytes.toByteArray()
            assertEquals(sha(f.readBytes()), sha(got.copyOf(f.length().toInt())), "$args ${f.name}")
            if (batch) assertEquals(f.length(), got.size.toLong()) else assertTrue(got.size - f.length() in 0..1023)
        }
        return end
    }

    private fun bin(name: String, n: Int) = File(dir, name).also { it.writeBytes(Random(n).nextBytes(n)) }

    @Test
    fun ymodemDownloadsFromSb() {
        manualDownload(listOf("sb", "-q", "-b"), true, listOf(bin("y.bin", 200_001)))
        val end = manualDownload(listOf("sb", "-q", "-b"), true, listOf(bin("a.bin", 1), bin("b.bin", 1024), bin("c.bin", 70_000)))
        assertEquals(3, end.files)
        manualDownload(listOf("sb", "-q", "-b"), true, listOf(bin("t.bin", 60_000)), clean = false)
        for (n in 1..4) manualDownload(listOf("sb", "-q", "-b"), true, listOf(bin("d.bin", 200_001)), damage = n)
    }

    @Test
    fun xmodemDownloadsFromSx() {
        for (large in listOf(emptyList(), listOf("-k"))) {
            manualDownload(listOf("sx", "-q", "-b") + large, false, listOf(bin("x.bin", 50_001)))
            manualDownload(listOf("sx", "-q", "-b") + large, false, listOf(bin("t.bin", 20_000)), clean = false)
        }
        manualDownload(listOf("sx", "-q", "-b", "-k"), false, listOf(bin("d.bin", 200_001)), damage = 3)
    }

    private fun manualUpload(protocol: com.barelybooting.rip.protocol.ManualProtocol, args: List<String>, files: List<Pair<String, ByteArray>>, damage: Int = 0) {
        val s = Session(lrzsz(*args.toTypedArray()), true, damage) {}
        val end = s.run { t.uploadWith(protocol, files.map { MemorySource(it.second, it.first) }) } as TransferState.Ended
        assertEquals(null, end.fault, "$args " + File(dir, "stderr.txt").readText())
        assertEquals(files.size, end.files)
        assertTrue(damage == 0 || s.damage < damage, "the damage this test is about never happened")
        for ((name, bytes) in files) {
            val got = File(dir, name).readBytes()
            assertEquals(sha(bytes), sha(got.copyOf(bytes.size)), "$args $name")
            assertEquals(bytes.size + end.filler, got.size, "$args $name")
        }
    }

    @Test
    fun ymodemUploadsToRb() {
        val y = com.barelybooting.rip.protocol.ManualProtocol.YMODEM
        val rb = listOf("rb", "-q", "-b", "-y")
        manualUpload(y, rb, listOf("one.bin" to Random(1).nextBytes(200_001)))
        manualUpload(y, rb, listOf("a.bin" to ByteArray(0), "b.bin" to Random(2).nextBytes(1024), "c.bin" to Random(3).nextBytes(70_000)))
        for (n in 1..4) manualUpload(y, rb, listOf("one.bin" to Random(1).nextBytes(200_001)), damage = n)
    }

    @Test
    fun xmodemUploadsToRx() {
        for (p in listOf(com.barelybooting.rip.protocol.ManualProtocol.XMODEM, com.barelybooting.rip.protocol.ManualProtocol.XMODEM_1K)) {
            manualUpload(p, listOf("rx", "-q", "-b", "-y", "-c", "crc.bin"), listOf("crc.bin" to Random(1).nextBytes(50_001)))
            manualUpload(p, listOf("rx", "-q", "-b", "-y", "sum.bin"), listOf("sum.bin" to Random(2).nextBytes(20_000)))
        }
        manualUpload(com.barelybooting.rip.protocol.ManualProtocol.XMODEM_1K, listOf("rx", "-q", "-b", "-y", "-c", "d.bin"), listOf("d.bin" to Random(3).nextBytes(200_001)), damage = 3)
    }

    @Test
    fun cancellingYmodemStopsBothEndsOfLrzsz() {
        // Large: progress is reported a few times a second, and a fast PC moves 3 MB between two reports.
        val f = bin("big.bin", 40_000_000)
        var asked = false
        val sink = MemorySink()
        val down = Session(lrzsz("sh", "-c", "sb -q -b ${f.name}; printf 'Main menu: '"), true) {
            if (it is TransferState.File) t.saveTo(sink)
            if (it is TransferState.Running && it.done > 0 && !asked) { asked = true; t.cancel() }
        }
        val e = down.run { t.receiveYmodem() } as TransferState.Ended
        assertTrue(asked, "the file was over before it could be cancelled")
        assertEquals(com.barelybooting.rip.protocol.TransferFault.CANCELLED_HERE, e.fault)
        assertTrue(sink.discarded)
        assertTrue(down.terminal.toByteArray().decodeToString().endsWith("Main menu: "), down.terminal.toByteArray().decodeToString())
    }
}
