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
 * #9: RIPley's ZMODEM against lrzsz, run as a separate process over pipes. Where `sz` and `rz` are missing (neither on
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
        val act: Session.(TransferState?) -> Unit,
    ) {
        private val rnd = Random(damage)
        private val decoded = ByteArrayOutputStream()
        private val telnet = if (clean) null else Wire(ByteArrayOutputStream()) { decoded.write(it) }

        /** Returns [b] with one bit changed, now and then, once the file itself is under way. */
        private fun hurt(b: ByteArray): ByteArray {
            if (damage == 0 || b.size < 1000 || rnd.nextInt(8) != 0) return b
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
        val t = FileTransfer({ quietly { wire.write(it); wire.flush() } }, {}, { terminal.write(it) }, { clean }, { states += it }, { System.nanoTime() / 1_000_000 })
        private var acted = 0

        private fun quietly(f: () -> Unit) = try { f() } catch (ignored: java.io.IOException) { }

        fun run(): TransferState? {
            val lock = Any()
            val reader = Thread {
                val buf = ByteArray(4096)
                while (true) {
                    val n = try { p.inputStream.read(buf) } catch (e: java.io.IOException) { -1 }
                    if (n < 0) break
                    synchronized(lock) { t.receive(arrived(buf.copyOf(n))) }
                }
            }.apply { start() }
            while (reader.isAlive || acted < states.size) {
                val block = synchronized(lock) {
                    while (acted < states.size) act(states[acted++])
                    if (t.wantsSink) act(states.last())
                    t.tick()
                    t.nextBlock()
                }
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
}
