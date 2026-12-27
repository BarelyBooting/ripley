package com.barelybooting.rip.device

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.barelybooting.rip.audio.AudioTrackSink
import com.barelybooting.rip.audio.PcmSink
import com.barelybooting.rip.audio.SoundPlayer
import com.barelybooting.rip.protocol.Note
import com.barelybooting.rip.protocol.Tune
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The real audio output takes a bell-length beep and a second tune after it, and is given back afterwards. Whether it
 * can be heard needs a person and a phone.
 */
@RunWith(AndroidJUnit4::class)
class SoundDeviceTest {
    @Test
    fun theAudioTrackPlaysAndIsReleased() {
        val released = CountDownLatch(1)
        var written = 0
        var failure: RuntimeException? = null
        val player = SoundPlayer({
            val real = AudioTrackSink()
            object : PcmSink {
                override fun write(pcm: ShortArray, from: Int, count: Int) = keep { real.write(pcm, from, count); written += count }
                override fun drain() = keep { real.drain() }
                override fun release() {
                    real.release()
                    released.countDown()
                }

                private fun keep(action: () -> Unit) = try {
                    action()
                } catch (e: RuntimeException) {
                    failure = e
                    throw e
                }
            }
        }, SystemClock::elapsedRealtime, idleMs = 500)
        player.enabled = true
        player.foreground = true
        player.bell()
        player.play(Tune(listOf(Note(440.0, 200.0, 50.0))))
        assertTrue("output not released", released.await(10, TimeUnit.SECONDS))
        assertEquals(null, failure)
        // The bell (120 ms) and the tune (250 ms) at 22050 Hz.
        assertEquals(2646 + 5513, written)
    }
}
