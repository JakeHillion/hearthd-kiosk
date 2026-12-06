package dev.hearthd.android.kiosk.wakeword

import android.content.Context
import ai.onnxruntime.OrtEnvironment
import dev.hearthd.android.kiosk.audio.Microphone
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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
 * Owns the inference pipeline and drives the [Microphone]. Mirrors
 * UpdateController: it holds the UI state and does nothing — never touching the
 * mic — until [run] is called. [run] listens until its coroutine is cancelled (a
 * settings or permission change), so the caller gates it behind the opt-in and
 * the runtime permission.
 */
class WakeWordDetector(
    private val appContext: Context,
    private val microphone: Microphone,
) {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()

    private val _state = MutableStateFlow(WakeWordUiState())
    val state: StateFlow<WakeWordUiState> = _state.asStateFlow()

    // A replayless event stream; the kiosk collects it to flash the popup. Extra
    // buffer so a detection is never dropped if the collector is momentarily busy.
    private val _events = MutableSharedFlow<WakeWordDetection>(extraBufferCapacity = 4)
    val events: SharedFlow<WakeWordDetection> = _events.asSharedFlow()

    fun markDisabled() = _state.update { WakeWordUiState(status = WakeWordStatus.DISABLED) }

    fun markNoPermission() = _state.update { WakeWordUiState(status = WakeWordStatus.NO_PERMISSION) }

    /**
     * Capture audio and detect [model] until cancelled. Suspends for the whole
     * listening session. Caller must hold RECORD_AUDIO.
     */
    suspend fun run(model: WakeWordModel, threshold: Float) {
        _state.update { WakeWordUiState(status = WakeWordStatus.STARTING, model = model) }
        try {
            val pipeline = OnnxWakeWordPipeline(
                env = env,
                melspecModel = readAsset(MELSPEC_ASSET),
                embeddingModel = readAsset(EMBEDDING_ASSET),
                wakeWordModel = readAsset(model.asset),
            )
            pipeline.use { listen(it, model, threshold) }
        } catch (e: Exception) {
            _state.update {
                WakeWordUiState(status = WakeWordStatus.ERROR, model = model, message = e.message)
            }
        }
    }

    private suspend fun listen(
        pipeline: OnnxWakeWordPipeline,
        model: WakeWordModel,
        threshold: Float,
    ) {
        var lastFiredMs = 0L
        microphone.capture { frame ->
            val score = pipeline.process(frame)
            val now = System.currentTimeMillis()
            val fired = score >= threshold && now - lastFiredMs >= REFRACTORY_MS
            if (fired) {
                lastFiredMs = now
                microphone.markWake()
                _events.tryEmit(WakeWordDetection(model, score, now))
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
    }

    private fun readAsset(name: String): ByteArray =
        appContext.assets.open(name).use { it.readBytes() }

    private companion object {
        // One popup per utterance: ignore further hits for a beat after firing.
        const val REFRACTORY_MS = 2000L
    }
}
