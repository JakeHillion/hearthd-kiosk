package dev.hearthd.android.kiosk.voice

import dev.hearthd.android.kiosk.audio.Microphone
import dev.hearthd.android.kiosk.clock.UserspaceClock
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.produceIn
import java.io.IOException

/**
 * One spoken request, from wake word to spoken reply. hearthd hears it first:
 * the kiosk uploads its microphone audio, plays a sync code while hearthd asks
 * for one, and shows the transcript as it forms. If hearthd picks this kiosk to
 * answer, the final transcript goes to Home Assistant, which acts on it and
 * replies.
 */
class VoiceTurn(
    private val hearthd: HearthdVoiceClient,
    private val assistant: HomeAssistantAssist,
    private val syncCodePlayer: SyncCodePlayer,
    private val syncSignalLevelDb: Int,
    /** The time on the disciplined clock at which sample n of the audio was captured, when known. */
    private val capturedAt: (Long) -> UserspaceClock.Reading?,
) {
    /** Run the turn over [audio], a [Microphone.stream]. */
    fun run(audio: Flow<ShortArray>): Flow<VoiceEvent> = flow {
        emit(VoiceEvent.Listening)
        val outcome = coroutineScope {
            val blocks = audio.produceIn(this)
            val id = hearthd.open(Microphone.SAMPLE_RATE)
            val heard = upload(id, blocks)
            blocks.cancel()
            if (heard.state == ExchangeStatus.State.FINISHING) {
                emit(VoiceEvent.Transcript(heard.text))
                emit(VoiceEvent.Heard)
                hearthd.result(id)
            } else {
                heard
            }
        }
        when (outcome.state) {
            // A blank transcript means nobody spoke after the wake word.
            ExchangeStatus.State.FINAL if outcome.text.isBlank() -> emit(VoiceEvent.Dismissed)
            ExchangeStatus.State.FINAL -> {
                emit(VoiceEvent.Transcript(outcome.text))
                emit(VoiceEvent.Heard)
                emitAll(assistant.respond(outcome.text))
            }
            ExchangeStatus.State.LOST -> emit(VoiceEvent.Dismissed)
            else -> emit(VoiceEvent.Failed("hearthd couldn't transcribe the request"))
        }
    }

    /**
     * Upload [blocks] to exchange [id] for as long as hearthd is listening,
     * which can be a few seconds past the end of the request while it works out
     * which kiosk is closest. Returns the first status that says to stop.
     */
    private suspend fun FlowCollector<VoiceEvent>.upload(
        id: String,
        blocks: ReceiveChannel<ShortArray>,
    ): ExchangeStatus {
        // hearthd takes the first segment to be exactly the audio from before
        // the wake word was detected, which is the stream's first block.
        var segment = blocks.next()
        var sent = 0L
        var status = hearthd.upload(id, sent, segment, capturedAt(sent))
        var playing: String? = null
        try {
            while (status.state == ExchangeStatus.State.LISTENING) {
                emit(VoiceEvent.Transcript(status.text))
                val code = status.code
                if (code?.id != playing) {
                    playing = code?.id
                    if (code == null) {
                        syncCodePlayer.stop()
                    } else {
                        syncCodePlayer.play(code.index, syncSignalLevelDb)
                        hearthd.codeStarted(id, code.id)
                    }
                }
                sent += segment.size
                segment = nextSegment(blocks)
                status = hearthd.upload(id, sent, segment, capturedAt(sent))
            }
        } finally {
            syncCodePlayer.stop()
        }
        return status
    }

    /** At least [SEGMENT_SAMPLES] of audio, and everything else already captured. */
    private suspend fun nextSegment(blocks: ReceiveChannel<ShortArray>): ShortArray {
        var segment = blocks.next()
        while (true) {
            val block = if (segment.size < SEGMENT_SAMPLES) blocks.next() else blocks.tryReceive().getOrNull()
            segment += block ?: return segment
        }
    }

    private suspend fun ReceiveChannel<ShortArray>.next(): ShortArray =
        receiveCatching().getOrNull() ?: throw IOException("The microphone stopped")

    private companion object {
        // 240 ms: often enough for the transcript to feel live, without a
        // request for every block.
        const val SEGMENT_SAMPLES = 3 * Microphone.BLOCK_SAMPLES
    }
}
