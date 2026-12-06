package dev.hearthd.android.kiosk.acoustic

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Chirp detections on one continuous 48 kHz AudioRecord sample clock. */
internal class ChirpRecording(band: ChirpBand) {
    private val matcher = ChirpMatcher(band)
    private data class Capture(
        val cursor: Long = 0,
        val hits: List<Long> = emptyList(),
        val anchorSample: Long = 0,
        val anchorNanos: Long = 0,
    )
    private val capture = MutableStateFlow(Capture())
    val cursor get() = capture.value.cursor

    fun feed(raw: ShortArray, anchorSample: Long, anchorNanos: Long) {
        val old = capture.value
        var hits = old.hits
        matcher.process(raw) { hit -> hits = (hits + hit.sample).takeLast(32) }
        capture.value = Capture(old.cursor + raw.size, hits, anchorSample = anchorSample, anchorNanos = anchorNanos)
    }

    // This coarse mapping only excludes old turns. All measurements sent to hearthd
    // are microphone sample counts, independent of HTTP delivery or the local timer.
    fun sampleAt(nanos: Long): Long {
        val at = capture.value
        return at.anchorSample + (nanos - at.anchorNanos) * CAPTURE_RATE / 1_000_000_000
    }

    suspend fun nextHit(from: Long): Long {
        val observed = capture.first { (it.hits.lastOrNull() ?: -1) >= from }
        return observed.hits.first { it >= from }
    }
}
