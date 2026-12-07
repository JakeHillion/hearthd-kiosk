package dev.hearthd.android.kiosk.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The quiet signal hearthd listens for to relate the kiosks' recordings to one
 * another in time, and so tell which kiosk is closest to the speaker. Each
 * kiosk loops one of 64 spread-spectrum codes (the small Kasami set of length
 * 4095) on a 12 kHz carrier, filling 8.25–15.75 kHz, which every microphone
 * path still passes; the codes barely interfere, so all the kiosks play at
 * once. hearthd builds the same codes, so they must not change on one side
 * alone.
 */
internal object SyncCode {
    const val CODES = 64
    const val CHIPS = 4_095
    const val SAMPLE_RATE = 48_000

    // 6000 chips/s.
    private const val SAMPLES_PER_CHIP = 8
    const val PERIOD_SAMPLES = CHIPS * SAMPLES_PER_CHIP
    private const val CARRIER_HZ = 12_000.0
    private const val ROLL_OFF = 0.25
    private const val PULSE_CHIPS = 6

    /** Code [index]'s chips, each 0 or 1. */
    fun chips(index: Int): ByteArray {
        require(index in 0 until CODES) { "No sync code $index" }
        // Bit j of each shift register holds its output j chips from now.
        var long = 1
        var short = index
        return ByteArray(CHIPS) {
            val chip = (long xor short) and 1
            long = (long ushr 1) or (((long xor (long ushr 1) xor (long ushr 4) xor (long ushr 6)) and 1) shl 11)
            short = (short ushr 1) or (((short xor (short ushr 5)) and 1) shl 5)
            chip.toByte()
        }
    }

    /** One period of code [index] at [SAMPLE_RATE], its peak at full scale. */
    fun period(index: Int): ShortArray {
        val chips = chips(index)
        val half = PULSE_CHIPS * SAMPLES_PER_CHIP
        val pulse = DoubleArray(2 * half + 1) { rootRaisedCosine((it - half).toDouble() / SAMPLES_PER_CHIP) }
        val baseband = DoubleArray(PERIOD_SAMPLES)
        for (k in 0 until CHIPS) {
            val sign = 1 - 2 * chips[k]
            for (j in pulse.indices) {
                // The pulse tails wrap round the period so that the loop is seamless.
                val n = (k * SAMPLES_PER_CHIP + j - half + PERIOD_SAMPLES) % PERIOD_SAMPLES
                baseband[n] += sign * pulse[j]
            }
        }
        val signal = DoubleArray(PERIOD_SAMPLES) { n -> baseband[n] * cos(2 * PI * CARRIER_HZ * n / SAMPLE_RATE) }
        val scale = Short.MAX_VALUE / signal.maxOf { abs(it) }
        return ShortArray(PERIOD_SAMPLES) { (signal[it] * scale).roundToInt().toShort() }
    }

    /** The root-raised-cosine pulse at [t] chips from its centre. */
    private fun rootRaisedCosine(t: Double): Double {
        val b = ROLL_OFF
        return when {
            t == 0.0 -> 1 - b + 4 * b / PI
            // The general form is 0/0 here, and a chip rate of 8 samples lands on it.
            abs(t) == 1 / (4 * b) ->
                b / sqrt(2.0) * ((1 + 2 / PI) * sin(PI / (4 * b)) + (1 - 2 / PI) * cos(PI / (4 * b)))
            else -> (sin(PI * t * (1 - b)) + 4 * b * t * cos(PI * t * (1 + b))) /
                (PI * t * (1 - (4 * b * t) * (4 * b * t)))
        }
    }
}

/**
 * Loops one [SyncCode] at a time until told to stop. How loud a code must be
 * depends on the room, not on how loud anyone has the music, so it plays on
 * the alarm stream held at full volume while it loops, and [play]'s
 * percentage is of the device's full output.
 */
class SyncCodePlayer(context: Context) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var track: AudioTrack? = null
    private var alarmVolume: Int? = null

    /** Loop code [index] at [levelDb] relative to full output, in place of any code already playing. */
    @Synchronized
    fun play(index: Int, levelDb: Int) {
        stop()
        alarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        val samples = SyncCode.period(index)
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SyncCode.SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * Short.SIZE_BYTES)
            .build()
            .apply {
                write(samples, 0, samples.size)
                setLoopPoints(0, samples.size, -1)
                setVolume(10f.pow(levelDb / 20f))
                play()
            }
    }

    @Synchronized
    fun stop() {
        track?.run {
            stop()
            release()
        }
        track = null
        alarmVolume?.let { audio.setStreamVolume(AudioManager.STREAM_ALARM, it, 0) }
        alarmVolume = null
    }
}
