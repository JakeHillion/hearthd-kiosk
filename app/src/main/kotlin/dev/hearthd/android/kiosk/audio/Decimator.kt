package dev.hearthd.android.kiosk.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Reduces the microphone's 48 kHz blocks to 16 kHz. Filter state carries across
 * blocks, so consecutive blocks decimate as one continuous stream.
 */
internal class Decimator {
    private val taps = lowPass()

    // The tail of the previous block followed by the current one, so the filter
    // can reach back across the block boundary.
    private val window = ShortArray(taps.size - 1 + Microphone.BLOCK_SAMPLES)

    /** Decimate one block into [output], which holds a third as many samples. */
    fun process(input: ShortArray, output: ShortArray) {
        input.copyInto(window, destinationOffset = taps.size - 1)
        for (i in output.indices) {
            var sum = 0.0
            for (j in taps.indices) sum += window[FACTOR * i + j] * taps[j]
            output[i] = sum.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        window.copyInto(window, destinationOffset = 0, startIndex = input.size)
    }

    companion object {
        const val FACTOR = 3

        // Everything from 8 kHz up would alias into the 16 kHz output. This
        // Blackman-windowed sinc is at half amplitude at 7 kHz, passing audio
        // below about 5.6 kHz untouched and closing by about 8.4 kHz, so the
        // sync codes at 8.25 kHz and above never reach the wake-word model.
        private const val TAPS = 97
        private const val CUTOFF_HZ = 7_000.0

        private fun lowPass(): DoubleArray {
            val mid = (TAPS - 1) / 2
            val cutoff = CUTOFF_HZ / Microphone.SAMPLE_RATE
            val h = DoubleArray(TAPS) { i ->
                val n = i - mid
                val sinc = if (n == 0) 2 * cutoff else sin(2 * PI * cutoff * n) / (PI * n)
                val angle = 2 * PI * i / (TAPS - 1)
                sinc * (0.42 - 0.5 * cos(angle) + 0.08 * cos(2 * angle))
            }
            val gain = h.sum()
            return DoubleArray(TAPS) { h[it] / gain }
        }
    }
}
