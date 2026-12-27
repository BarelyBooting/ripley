package com.barelybooting.rip.audio

import com.barelybooting.rip.protocol.Note
import com.barelybooting.rip.protocol.Tune
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The queue, the bell's rate limit and the on/off rules, with a fake audio output. */
class SoundPlayerTest {
    private var now = 10_000L
    private val written = AtomicInteger()
    private val opened = AtomicInteger()
    private val released = AtomicInteger()
    private val firstWrite = Semaphore(0)
    private val gate = Semaphore(0)

    @Volatile private var blocking = false

    private val player = SoundPlayer({
        opened.incrementAndGet()
        object : PcmSink {
            override fun write(pcm: ShortArray, from: Int, count: Int) {
                written.addAndGet(count)
                firstWrite.release()
                if (blocking) gate.tryAcquire(5, TimeUnit.SECONDS)
            }
            override fun drain() {}
            override fun release() { released.incrementAndGet() }
        }
    }, { now }, idleMs = 50)

    @AfterEach
    fun stop() {
        blocking = false
        gate.release(1000)
        player.silence()
    }

    private fun tune(ms: Double) = Tune(listOf(Note(440.0, ms, 0.0)))

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!ok()) {
            assertTrue(System.nanoTime() < end, "timed out: $what")
            Thread.sleep(5)
        }
    }

    private fun on() {
        player.enabled = true
        player.foreground = true
    }

    @Test
    fun aTuneIsPlayedAndTheOutputReleasedWhenIdle() {
        on()
        player.play(tune(200.0))
        until("release") { released.get() == 1 }
        assertEquals(Synth.RATE / 5, written.get())
    }

    @Test
    fun nothingPlaysWhileOffOrInTheBackground() {
        for ((enabled, foreground) in listOf(false to true, true to false, false to false)) {
            player.enabled = enabled
            player.foreground = foreground
            player.bell()
            player.play(tune(100.0))
        }
        assertEquals(0, player.queued)
        Thread.sleep(50)
        assertEquals(0, opened.get())
    }

    @Test
    fun aHundredThousandBellsAreOneBeep() {
        on()
        blocking = true
        repeat(100_000) { player.bell() }
        assertTrue(player.queued <= 1, "queued ${player.queued}")
        blocking = false
        gate.release(1000)
        until("release") { released.get() == opened.get() && opened.get() > 0 }
        assertEquals(Synth.RATE * SoundPlayer.BELL_MS.toInt() / 1000, written.get())
    }

    @Test
    fun aBellRingsAgainOnlyAfterTheGap() {
        on()
        player.bell()
        until("first") { released.get() == 1 }
        val one = written.get()
        now += SoundPlayer.BELL_GAP_MS - 1
        player.bell()
        assertEquals(0, player.queued)
        now += 1
        player.bell()
        until("second") { written.get() == 2 * one }
    }

    @Test
    fun theQueueHoldsOnlySoMuch() {
        on()
        blocking = true
        player.play(tune(30_000.0))
        assertTrue(firstWrite.tryAcquire(5, TimeUnit.SECONDS))
        repeat(1000) { player.play(tune(30_000.0)) }
        assertEquals(1, player.queued, "60 s in all, including the one playing")
        player.silence()
        repeat(1000) { player.play(tune(1.0)) }
        assertEquals(SoundPlayer.MAX_TUNES, player.queued)
    }

    @Test
    fun turningOffStopsTheTunePlaying() {
        for (off in listOf<() -> Unit>({ player.enabled = false }, { player.foreground = false }, { player.silence() })) {
            on()
            blocking = true
            val before = released.get()
            player.play(tune(30_000.0))
            assertTrue(firstWrite.tryAcquire(5, TimeUnit.SECONDS))
            off()
            val soFar = written.get()
            blocking = false
            gate.release(1)
            until("release") { released.get() == before + 1 }
            assertTrue(written.get() - soFar < Synth.RATE / 10, "kept writing: ${written.get() - soFar}")
            firstWrite.drainPermits()
            gate.drainPermits()
        }
    }

    @Test
    fun aBrokenOutputIsNotFatalAndDoesNotBlockTheCaller() {
        val broken = SoundPlayer({ throw UnsupportedOperationException("no audio") }, { now }, idleMs = 50)
        broken.enabled = true
        broken.foreground = true
        broken.play(tune(100.0))
        until("dropped") { broken.queued == 0 }
        broken.play(tune(100.0))
        until("dropped again") { broken.queued == 0 }
    }
}
