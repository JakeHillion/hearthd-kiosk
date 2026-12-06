package dev.hearthd.android.kiosk.acoustic

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log

internal class ChirpPlayer(private val settings: AcousticSettings) : AutoCloseable {
    private val pulse = chirpSamples(settings.band)
    private var track: AudioTrack? = null
    private var closed = false

    @Synchronized fun play(beforeNanos: Long): Boolean {
        if (closed || System.nanoTime() >= beforeNanos) return false
        return try {
            val player = track ?: AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(CAPTURE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(pulse.size * 2).setTransferMode(AudioTrack.MODE_STATIC)
                .build().also { track = it; check(it.write(pulse, 0, pulse.size) == pulse.size) }
            if (player.playState != AudioTrack.PLAYSTATE_STOPPED) player.stop()
            check(player.reloadStaticData() == AudioTrack.SUCCESS)
            player.setVolume(settings.volumePercent / 100f)
            if (System.nanoTime() >= beforeNanos) return false
            player.play()
            true
        } catch (e: RuntimeException) {
            track?.release()
            track = null
            Log.w("KioskAcoustic", "Chirp playback failed", e)
            false
        }
    }

    @Synchronized override fun close() {
        closed = true
        track?.release()
        track = null
    }
}
