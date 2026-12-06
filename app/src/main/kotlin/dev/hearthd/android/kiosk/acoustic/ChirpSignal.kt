package dev.hearthd.android.kiosk.acoustic

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val CAPTURE_RATE = 48_000
private const val DECIMATION = 16
private const val BASE_RATE = CAPTURE_RATE / DECIMATION
private const val LENGTH = 120 // 40 ms at the complex baseband sample rate
internal const val CHIRP_FRAMES = LENGTH * DECIMATION
private const val SWEEP = 580.0

private fun center(band: ChirpBand): Int = when (band) {
    ChirpBand.AUDIBLE -> 3200
    ChirpBand.NEAR_ULTRASOUND -> 18750
}

private fun envelope(t: Double) = 0.5 - 0.5 * cos(2 * PI * t)
private fun phase(t: Double): Double {
    return PI * SWEEP * LENGTH / BASE_RATE * (t * t - t)
}

internal fun chirpSamples(band: ChirpBand): ShortArray {
    val carrier = 2 * PI * center(band) / CAPTURE_RATE
    return ShortArray(CHIRP_FRAMES) { i ->
        val t = i.toDouble() / (LENGTH * DECIMATION)
        (28000 * envelope(t) * cos(carrier * i + phase(t))).roundToInt().toShort()
    }
}

// Windowed-sinc low pass, normalized for unit DC gain.
private fun lowPass(taps: Int, cutoffHz: Int): DoubleArray {
    val mid = (taps - 1) / 2
    val f = cutoffHz.toDouble() / CAPTURE_RATE
    val h = DoubleArray(taps) { i ->
        val n = i - mid
        val sinc = if (n == 0) 2 * f else sin(2 * PI * f * n) / (PI * n)
        val angle = 2 * PI * i / (taps - 1)
        sinc * (0.42 - 0.5 * cos(angle) + 0.08 * cos(2 * angle))
    }
    val gain = h.sum()
    return DoubleArray(taps) { h[it] / gain }
}

/** Continuous anti-alias filtering before reducing 48 kHz capture to 16 kHz voice. */
internal class VoiceDecimator {
    private val h = lowPass(97, 7350)
    private val history = ShortArray(h.size - 1)
    fun process(input: ShortArray, out: ShortArray) {
        require(input.size == out.size * 3)
        val joined = history + input
        for (i in out.indices) {
            var sum = 0.0
            for (j in h.indices) sum += joined[3 * i + j] * h[j]
            out[i] = sum.roundToInt().coerceIn(-32768, 32767).toShort()
        }
        input.copyInto(history, startIndex = input.size - history.size)
    }
}

internal data class ChirpHit(val sample: Long, val score: Double)

/**
 * Mix the shared chirp down to complex baseband. Correlation magnitude
 * tolerates an unknown carrier phase. Histories span AudioRecord block boundaries.
 */
internal class ChirpMatcher(band: ChirpBand) {
    private val filter = lowPass(193, 450)
    private val cosine = DoubleArray(960) { cos(2 * PI * center(band) * it / CAPTURE_RATE) }
    private val sine = DoubleArray(960) { -sin(2 * PI * center(band) * it / CAPTURE_RATE) }
    private val iHistory = DoubleArray(filter.size * 2)
    private val qHistory = DoubleArray(filter.size * 2)
    private val iWindow = DoubleArray(LENGTH * 2)
    private val qWindow = DoubleArray(LENGTH * 2)
    private val refI = DoubleArray(LENGTH)
    private val refQ = DoubleArray(LENGTH)
    private var refEnergy = 0.0
    private var pos = 0
    private var windowPos = 0
    private var energy = 0.0
    private var samples = 0L
    private var oscillator = 0

    init {
        for (i in refI.indices) {
            val t = i.toDouble() / LENGTH
            refI[i] = envelope(t) * cos(phase(t))
            refQ[i] = envelope(t) * sin(phase(t))
            refEnergy += refI[i] * refI[i] + refQ[i] * refQ[i]
        }
    }

    private var peak: ChirpHit? = null
    private var lastHit = -CAPTURE_RATE.toLong()

    fun process(frame: ShortArray, onHit: (ChirpHit) -> Unit) {
        for (value in frame) {
            val i = value * cosine[oscillator]
            val q = value * sine[oscillator]
            oscillator = (oscillator + 1) % cosine.size
            iHistory[pos] = i
            iHistory[pos + filter.size] = i
            qHistory[pos] = q
            qHistory[pos + filter.size] = q
            pos = (pos + 1) % filter.size
            samples++
            if (samples % DECIMATION != 0L) continue
            var bi = 0.0
            var bq = 0.0
            for (k in filter.indices) {
                bi += filter[k] * iHistory[pos + k]
                bq += filter[k] * qHistory[pos + k]
            }
            energy += bi * bi + bq * bq - iWindow[windowPos] * iWindow[windowPos] -
                qWindow[windowPos] * qWindow[windowPos]
            iWindow[windowPos] = bi
            iWindow[windowPos + LENGTH] = bi
            qWindow[windowPos] = bq
            qWindow[windowPos + LENGTH] = bq
            windowPos = (windowPos + 1) % LENGTH
            // Sample zero is the first ADC sample. The FIR is linear-phase.
            val start = samples - 1 - (LENGTH - 1) * DECIMATION - filter.size / 2
            val pending = peak
            if (pending != null && start - pending.sample >= CAPTURE_RATE / 200) {
                onHit(pending)
                lastHit = pending.sample
                peak = null
            }
            if (energy < LENGTH * 4.0 || start < 0 || start - lastHit < LENGTH * DECIMATION) continue
            var re = 0.0
            var im = 0.0
            for (k in refI.indices) {
                val x = iWindow[windowPos + k]
                val y = qWindow[windowPos + k]
                re += x * refI[k] + y * refQ[k]
                im += y * refI[k] - x * refQ[k]
            }
            val score = (re * re + im * im) / (energy * refEnergy)
            if (score > 0.55 && score > (peak?.score ?: 0.0)) {
                peak = ChirpHit(start, score)
            }
        }
    }
}
