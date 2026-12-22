package dev.hearthd.android.kiosk.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * The one microphone stream, captured at 48 kHz so that it carries hearthd's
 * sync codes. [capture] hands a 16 kHz copy to the wake-word model;
 * [stream] hands the full-rate audio to a voice turn, starting two seconds
 * before the wake word was detected so that the turn includes it.
 */
class Microphone {
    private val lock = Any()
    private val history = ShortArray(HISTORY_SAMPLES)
    private var captured = 0L
    private var wake = 0L
    private var capturing = false
    private var tap: SendChannel<ShortArray>? = null
    /** Where the current [stream] starts in the recording. */
    private var streamStart = 0L
    /** The latest frame of the recording whose capture time is known, and that time. */
    private var stampFrame = 0L
    private var stampNanos: Long? = null

    /**
     * Record until cancelled, calling [onFrame] with each 80 ms of audio at
     * 16 kHz. The frame is reused between calls. Caller must hold RECORD_AUDIO.
     */
    @SuppressLint("MissingPermission")
    suspend fun capture(onFrame: (ShortArray) -> Unit) = withContext(Dispatchers.Default) {
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            CHANNEL,
            ENCODING,
            maxOf(AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING), BLOCK_SAMPLES * 8),
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            error("Microphone unavailable")
        }

        val decimator = Decimator()
        val block = ShortArray(BLOCK_SAMPLES)
        val frame = ShortArray(BLOCK_SAMPLES / Decimator.FACTOR)
        val stamp = AudioTimestamp()
        try {
            record.startRecording()
            synchronized(lock) {
                history.fill(0)
                captured = 0
                wake = 0
                stampNanos = null
                capturing = true
            }
            while (isActive && readFully(record, block)) {
                if (record.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                    synchronized(lock) {
                        stampFrame = stamp.framePosition
                        stampNanos = stamp.nanoTime
                    }
                }
                publish(block)
                decimator.process(block, frame)
                onFrame(frame)
            }
        } finally {
            // Runs on cancellation too, so the mic is always released.
            runCatching { record.stop() }
            record.release()
            synchronized(lock) {
                capturing = false
                tap?.close()
                tap = null
            }
        }
    }

    /**
     * Mark the audio captured so far as ending at the wake word. Called from
     * [capture]'s callback when the detector fires, so the mark is exact however
     * long the turn then takes to start reading.
     */
    fun markWake() = synchronized(lock) { wake = captured }

    /**
     * When sample [sample] of the current [stream] was captured, by
     * [System.nanoTime], as Android's audio timestamps say; null on a device
     * that gives none.
     */
    fun capturedAt(sample: Long): Long? = synchronized(lock) {
        val nanos = stampNanos ?: return null
        nanos + (streamStart + sample - stampFrame) * 1_000_000_000L / SAMPLE_RATE
    }

    /**
     * The two seconds before the last [markWake] as one block, then everything
     * since with no gap, at [SAMPLE_RATE]. Silence stands in for any of those
     * two seconds that predate the recording. Completes when the recording
     * stops. One collector at a time.
     */
    fun stream(): Flow<ShortArray> = flow {
        val blocks = Channel<ShortArray>(Channel.UNLIMITED)
        synchronized(lock) {
            if (capturing) {
                val start = wake - PRE_ROLL_SAMPLES
                check(captured - start <= HISTORY_SAMPLES) { "The wake word is no longer buffered" }
                streamStart = start
                blocks.trySend(held(start, wake))
                if (captured > wake) blocks.trySend(held(wake, captured))
                tap = blocks
            } else {
                blocks.close()
            }
        }
        try {
            for (block in blocks) emit(block)
        } finally {
            synchronized(lock) { if (tap === blocks) tap = null }
        }
    }

    private fun publish(block: ShortArray) = synchronized(lock) {
        // BLOCK_SAMPLES divides HISTORY_SAMPLES, so a block never straddles the wrap.
        block.copyInto(history, destinationOffset = (captured % HISTORY_SAMPLES).toInt())
        captured += block.size
        tap?.trySend(block.copyOf())
    }

    /** Samples [from, until) of the recording; those before its start are silence. */
    private fun held(from: Long, until: Long) = ShortArray((until - from).toInt()) {
        val sample = from + it
        if (sample < 0) 0 else history[(sample % HISTORY_SAMPLES).toInt()]
    }

    /** Fill [out] completely; false if the record stopped or errored. */
    private fun readFully(record: AudioRecord, out: ShortArray): Boolean {
        var offset = 0
        while (offset < out.size) {
            val n = record.read(out, offset, out.size - offset)
            if (n <= 0) return false
            offset += n
        }
        return true
    }

    companion object {
        const val SAMPLE_RATE = 48_000

        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT

        /** 80 ms: the frame the wake-word model consumes, at capture rate. */
        const val BLOCK_SAMPLES = 3_840

        private const val PRE_ROLL_SAMPLES = 2 * SAMPLE_RATE

        // The pre-roll, plus two seconds for a turn to start reading after the
        // wake word.
        private const val HISTORY_SAMPLES = 4 * SAMPLE_RATE
    }
}
