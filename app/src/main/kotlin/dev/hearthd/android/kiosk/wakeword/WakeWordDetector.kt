package dev.hearthd.android.kiosk.wakeword

import dev.hearthd.android.kiosk.acoustic.*
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioRecord
import android.media.MediaRecorder
import ai.onnxruntime.OrtEnvironment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

enum class WakeWordStatus { DISABLED, NO_PERMISSION, STARTING, LISTENING, ERROR }

data class WakeWordUiState(
    val status: WakeWordStatus = WakeWordStatus.DISABLED,
    val model: WakeWordModel? = null,
    val lastScore: Float = 0f,
    val lastDetectionEpochMs: Long? = null,
    val message: String? = null,
)

/** A single wake-word detection, surfaced to the kiosk surface as a popup. */
data class WakeWordDetection(
    val model: WakeWordModel,
    val score: Float,
    val epochMs: Long,
)

/**
 * Owns the microphone and the inference pipeline. Mirrors UpdateController: it
 * holds the UI state and does nothing — never touching the mic — until [run] is
 * called. [run] listens until its coroutine is cancelled (a settings or
 * permission change), so the caller gates it behind the opt-in and the runtime
 * permission.
 */
class WakeWordDetector(private val appContext: Context) {

    val acousticStatus = MutableStateFlow("")
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()

    private val _state = MutableStateFlow(WakeWordUiState())
    val state: StateFlow<WakeWordUiState> = _state.asStateFlow()

    // A replayless event stream; the kiosk collects it to flash the popup. Extra
    // buffer so a detection is never dropped if the collector is momentarily busy.
    private val _events = MutableSharedFlow<WakeWordDetection>(extraBufferCapacity = 4)
    val events: SharedFlow<WakeWordDetection> = _events.asSharedFlow()

    // Every captured mic frame, published for the voice pipeline to stream after
    // a detection. Hot and lossy (drops oldest under backpressure) so wake-word
    // scoring is never held up by a slow consumer; nobody collects it unless a
    // voice turn is running.
    private val _audioFrames = MutableSharedFlow<ShortArray>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val audioFrames: SharedFlow<ShortArray> = _audioFrames.asSharedFlow()

    fun markDisabled() = _state.update { WakeWordUiState(status = WakeWordStatus.DISABLED) }

    fun markNoPermission() = _state.update { WakeWordUiState(status = WakeWordStatus.NO_PERMISSION) }

    /**
     * Capture audio and detect [model] until cancelled. Suspends for the whole
     * listening session. Caller must hold RECORD_AUDIO.
     */
    suspend fun run(model: WakeWordModel, threshold: Float, acoustic: AcousticSettings, hearthdUrl: String) {
        _state.update { WakeWordUiState(status = WakeWordStatus.STARTING, model = model) }
        try {
            val pipeline = OnnxWakeWordPipeline(
                env = env,
                melspecModel = readAsset(MELSPEC_ASSET),
                embeddingModel = readAsset(EMBEDDING_ASSET),
                wakeWordModel = readAsset(model.asset),
            )
            pipeline.use { listen(it, model, threshold, acoustic, hearthdUrl) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update {
                WakeWordUiState(status = WakeWordStatus.ERROR, model = model, message = e.message)
            }
        }
    }

    @SuppressLint("MissingPermission") // Caller gates on the runtime grant; see KioskService.
    private suspend fun listen(
        pipeline: OnnxWakeWordPipeline,
        model: WakeWordModel,
        threshold: Float,
        acoustic: AcousticSettings,
        hearthdUrl: String,
    ) = withContext(Dispatchers.Default) {
        fun startMicrophone(rate: Int, source: Int): AudioRecord? {
            val minimum = AudioRecord.getMinBufferSize(rate, CHANNEL, ENCODING)
            if (minimum <= 0) return null
            val microphone = try {
                AudioRecord(source, rate, CHANNEL, ENCODING,
                    maxOf(minimum, CHUNK * 8 * (rate / SAMPLE_RATE)))
            } catch (_: IllegalArgumentException) {
                return null
            }
            if (microphone.state == AudioRecord.STATE_INITIALIZED) {
                try {
                    microphone.startRecording()
                    if (microphone.recordingState == AudioRecord.RECORDSTATE_RECORDING) return microphone
                } catch (_: IllegalStateException) {
                    // Some devices accept the format, then refuse to start it.
                }
            }
            microphone.release()
            return null
        }
        val rate = if (acoustic.enabled) CAPTURE_RATE else SAMPLE_RATE
        val unprocessed = acoustic.enabled && appContext.getSystemService(AudioManager::class.java)
            .getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val wide = if (unprocessed) startMicrophone(rate, MediaRecorder.AudioSource.UNPROCESSED) else null
        val record = wide ?: startMicrophone(rate, MediaRecorder.AudioSource.VOICE_RECOGNITION)
        if (record == null) {
            val message = "Microphone unavailable at ${rate / 1000} kHz"
            acousticStatus.value = message
            _state.value = WakeWordUiState(status = WakeWordStatus.ERROR, model = model, message = message)
            return@withContext
        }

        val recording = if (acoustic.enabled) ChirpRecording(acoustic.band) else null
        val player = recording?.let { ChirpPlayer(acoustic) }
        val coordinator = recording?.let { VoiceCoordination(hearthdUrl) }
        var alignment: Job? = null
        val decimator = recording?.let { VoiceDecimator() }
        val stamp = AudioTimestamp()
        val raw = recording?.let { ShortArray(CHUNK * 3) }
        acousticStatus.value = if (recording == null) "" else "Listening for wake words"
        try {
            _state.update { WakeWordUiState(status = WakeWordStatus.LISTENING, model = model) }

            val chunk = ShortArray(CHUNK)
            var lastFiredMs = 0L
            while (currentCoroutineContext().isActive) {
                if (!readFully(record, raw ?: chunk)) error("Microphone stream ended")
                if (raw != null) {
                    val readAt = System.nanoTime()
                    val stamped = record.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                    decimator!!.process(raw, chunk)
                    if (stamped) recording.feed(raw, stamp.framePosition, stamp.nanoTime)
                    else recording.feed(raw, recording.cursor + raw.size, readAt)
                }

                // Publish a copy for the voice pipeline (chunk is reused below).
                _audioFrames.tryEmit(chunk.copyOf())

                val score = pipeline.process(chunk)
                val now = System.currentTimeMillis()
                val fired = score >= threshold && now - lastFiredMs >= REFRACTORY_MS
                if (fired) {
                    lastFiredMs = now
                    _events.tryEmit(WakeWordDetection(model, score, now))
                    if (recording != null && player != null && coordinator != null && alignment?.isActive != true) {
                        alignment = launch {
                            acousticStatus.value = "Aligning microphone clock"
                            try {
                                val timeline = coordinator.align(recording, player::play)
                                acousticStatus.value = "Timeline ${timeline.id} · offset ${timeline.offsetSamples} samples"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                acousticStatus.value = "Alignment failed · ${e.message}"
                            }
                        }
                    }
                }
                _state.update {
                    it.copy(
                        status = WakeWordStatus.LISTENING,
                        model = model,
                        lastScore = score,
                        lastDetectionEpochMs = if (fired) now else it.lastDetectionEpochMs,
                    )
                }
            }
        } finally {
            alignment?.cancel()
            player?.close()
            // Runs on cancellation too, so the mic is always released.
            runCatching { record.stop() }
            record.release()
        }
    }

    /** Fill [out] with a full frame; false if the record stopped or errored. */
    private fun readFully(record: AudioRecord, out: ShortArray): Boolean {
        var offset = 0
        while (offset < out.size) {
            val n = record.read(out, offset, out.size - offset)
            if (n <= 0) return false
            offset += n
        }
        return true
    }

    private fun readAsset(name: String): ByteArray =
        appContext.assets.open(name).use { it.readBytes() }

    private companion object {
        const val SAMPLE_RATE = 16000
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        const val CHUNK = 1280
        // One popup per utterance: ignore further hits for a beat after firing.
        const val REFRACTORY_MS = 2000L
    }
}
