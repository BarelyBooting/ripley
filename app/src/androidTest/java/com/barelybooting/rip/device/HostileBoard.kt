package com.barelybooting.rip.device

import android.os.Handler
import android.os.Looper
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicLong

/** An in-process Telnet BBS that pushes filled shapes, floods, scaled text and fuzz-found slow input without pause. */
internal class HostileBoard {
    val port: Int get() = server.localPort
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    @Volatile private var closed = false

    private fun mega(n: Int): String { val d = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"; return "" + d[(n / 36) % 36] + d[n % 36] }
    private fun xy(vararg v: Int) = v.joinToString("") { mega(it) }
    private fun rip(vararg c: String) = "!|" + c.joinToString("|") + "\r\n"

    /** One block of expensive-to-render commands, different every time (colours and positions vary). */
    private fun block(k: Int): ByteArray {
        val sb = StringBuilder()
        sb.append(rip("c" + mega(k % 16), "S" + mega(1 + k % 11) + mega(k % 16)))
        sb.append(rip("B" + xy(0, 0, 639, 349)))                       // full-screen bar
        sb.append(rip("o" + xy(320, 175, 300, 170)))                   // filled ellipse
        sb.append(rip("F" + xy(5 + k % 300, 5 + k % 150) + mega((k + 3) % 16)))   // flood fill
        sb.append(rip("Z" + xy(0, 0, 600, 40, 40, 300, 639, 349) + mega(30)))     // bezier
        sb.append(rip("@" + xy(10, 10) + "HOSTILE-" + k))                // text
        sb.append(rip("1C" + xy(0, 0, 639, 349) + "00" + "00" + "00"))   // clipboard-ish copy; invalid on purpose
        // fuzz-found slowest input (tests/fuzz), verbatim
        sb.append("!|*\r\n!|1\u001b00000\$APP3\$\r\n!|1\u001b00000\$APP4\$\r\n!|1\u001b00000\$MYVAR\$\r\n")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    fun start() {
        Thread {
            val c = try { server.accept() } catch (e: Exception) { return@Thread }
            val out = c.getOutputStream()
            try {
                out.write(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 0xFF.toByte(), 0xFB.toByte(), 3)); out.flush()
                Thread.sleep(500)
                var k = 0
                while (!closed) {
                    val big = java.io.ByteArrayOutputStream()
                    repeat(40) { big.write(block(k++)) }
                    out.write(big.toByteArray()); out.flush()
                }
            } catch (e: Exception) { /* app closed the socket */ }
        }.apply { isDaemon = true }.start()
    }

    fun stop() { closed = true; server.close() }
}

/** Main-thread watchdog: posts a ping every 20 ms and records how late each one runs. */
internal class StallWatch {
    private val handler = Handler(Looper.getMainLooper())
    val worst = AtomicLong(0)
    private val running = java.util.concurrent.atomic.AtomicBoolean(true)
    private val watcher = Thread {
        while (running.get()) {
            val t0 = System.nanoTime()
            val ran = java.util.concurrent.CountDownLatch(1)
            handler.post { ran.countDown() }
            ran.await()
            val late = (System.nanoTime() - t0) / 1_000_000
            if (late > worst.get()) worst.set(late)
            Thread.sleep(20)
        }
    }.apply { isDaemon = true; start() }
    fun stop() { running.set(false); watcher.join(6000) }
}
