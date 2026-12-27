package com.barelybooting.rip.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * The phone's output, on the media volume. It asks for no audio focus, so the user's music or call keeps playing, and
 * needs no permission.
 */
class AudioTrackSink : PcmSink {
    private val bufferBytes = maxOf(
        AudioTrack.getMinBufferSize(Synth.RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT),
        Synth.RATE / 5,
    )

    private val track = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setSampleRate(Synth.RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build(),
        )
        .setBufferSizeInBytes(bufferBytes)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()

    override fun write(pcm: ShortArray, from: Int, count: Int) {
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
        check(track.write(pcm, from, count) >= 0) { "audio write failed" }
    }

    /**
     * A stream starts only once its buffer has filled, so a short beep needs silence behind it. After stop() the
     * track plays out what was written; the next write starts it again.
     */
    override fun drain() {
        val silence = ShortArray(bufferBytes / 2)
        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
            track.write(silence, 0, silence.size)
            track.stop()
        }
    }

    override fun release() {
        runCatching {
            // After drain() the track is stopped and release lets the tail be; a track still playing is cut off.
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
                track.flush()
            }
        }
        track.release()
    }
}
