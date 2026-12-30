package com.barelybooting.rip.audio

import com.barelybooting.rip.protocol.Note
import com.barelybooting.rip.protocol.Tune

/** Where samples go. [write] blocks while the output is full. All calls come from the player's own thread. */
interface PcmSink {
    fun write(pcm: ShortArray, from: Int, count: Int)

    /** Lets what was written be heard to the end. */
    fun drain()

    /** Stops at once and frees the output. */
    fun release()
}

/**
 * The bell and tunes of one session, on one background thread. Callers only add to a small bounded queue, so neither
 * the network nor the screen ever waits for sound.
 *
 * It is silent unless [enabled] (the app's sound setting; off until that has been read) and [foreground]. A bell is at
 * most one every [BELL_GAP_MS] and is dropped rather than queued behind other sound. At most [MAX_TUNES] tunes and
 * [MAX_QUEUED_MS] wait; more is dropped. The output is opened when there is something to play and released when the
 * queue has been empty for [idleMs].
 */
class SoundPlayer(
    private val open: () -> PcmSink,
    private val clock: () -> Long,
    private val idleMs: Long = 2000,
) {
    private val lock = Object()
    private val queue = ArrayDeque<Tune>()
    private var queuedMs = 0.0
    private var playingMs = 0.0
    private var worker: Thread? = null
    private var lastBell: Long? = null

    /** Changes when everything must stop; the thread checks it between chunks. */
    @Volatile private var epoch = 0

    var enabled = false
        set(value) = synchronized(lock) {
            field = value
            if (!value) silence()
        }

    var foreground = true
        set(value) = synchronized(lock) {
            field = value
            if (!value) silence()
        }

    /** Tunes waiting, not counting the one playing. */
    val queued: Int get() = synchronized(lock) { queue.size }

    fun bell() {
        synchronized(lock) {
            if (!enabled || !foreground || queue.isNotEmpty() || playingMs > 0) return
            val now = clock()
            val last = lastBell
            if (last != null && now - last < BELL_GAP_MS) return
            lastBell = now
            add(Tune(listOf(Note(BELL_HZ, BELL_MS, 0.0))))
        }
    }

    fun play(tune: Tune) {
        synchronized(lock) {
            if (!enabled || !foreground || tune.notes.isEmpty()) return
            if (queue.size >= MAX_TUNES || playingMs + queuedMs + tune.ms > MAX_QUEUED_MS) return
            add(tune)
        }
    }

    /** Plays [pcm], the dialing sound. False when it will not be heard, so nobody waits for it. */
    fun dial(pcm: ShortArray): Boolean {
        synchronized(lock) {
            if (!enabled || !foreground) return false
            val t = Tune(listOf(Note(0.0, 0.0, DialSound.ms(pcm).toDouble())))
            dial = t to pcm
            add(t)
            return true
        }
    }

    /** Drops what waits and stops what plays. */
    fun silence() {
        synchronized(lock) {
            epoch++
            queue.clear()
            queuedMs = 0.0
            lock.notifyAll()
        }
    }

    /** The dialing sound's place in the queue, and its samples. */
    @Volatile private var dial: Pair<Tune, ShortArray>? = null

    private fun add(tune: Tune) {
        queue.addLast(tune)
        queuedMs += tune.ms
        if (worker == null) {
            worker = Thread(::run, "bbs-sound").apply { isDaemon = true }.also { it.start() }
        }
        lock.notifyAll()
    }

    private fun run() {
        var sink: PcmSink? = null
        var opened = 0
        try {
            while (true) {
                var tune: Tune? = null
                var at = 0
                synchronized(lock) {
                    playingMs = 0.0
                    if (queue.isEmpty() && (sink == null || opened == epoch)) {
                        lock.wait(idleMs)
                    }
                    if (sink == null || opened == epoch) {
                        tune = queue.removeFirstOrNull()
                        tune?.let {
                            queuedMs -= it.ms
                            playingMs = it.ms
                        }
                    }
                    at = epoch
                    if (tune == null && sink == null) {
                        worker = null
                        return
                    }
                }
                val next = tune
                if (next == null) {
                    // Idle, or told to stop: give the output back.
                    sink?.release()
                    sink = null
                    continue
                }
                try {
                    val out = sink ?: open().also {
                        sink = it
                        opened = at
                    }
                    write(out, next, at)
                } catch (e: RuntimeException) {
                    // No sound is better than a crash; the next tune tries again.
                    runCatching { sink?.release() }
                    sink = null
                }
            }
        } catch (e: InterruptedException) {
            synchronized(lock) { worker = null }
            sink?.release()
        }
    }

    private fun write(out: PcmSink, tune: Tune, at: Int) {
        for (note in tune.notes) {
            val pcm = dial?.takeIf { it.first === tune }?.second ?: Synth.render(note)
            var from = 0
            while (from < pcm.size) {
                if (epoch != at) return
                val count = minOf(CHUNK, pcm.size - from)
                out.write(pcm, from, count)
                from += count
            }
        }
        if (epoch == at) out.drain()
    }

    companion object {
        const val BELL_HZ = 880.0
        const val BELL_MS = 120.0
        const val BELL_GAP_MS = 500L
        const val MAX_TUNES = 8
        const val MAX_QUEUED_MS = 60_000.0

        /** 40 ms: how soon a stop takes effect. */
        private const val CHUNK = Synth.RATE / 25
    }
}
