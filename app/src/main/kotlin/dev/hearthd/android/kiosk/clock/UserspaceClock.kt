package dev.hearthd.android.kiosk.clock

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A clock disciplined against an NTP server from user space. The system clock
 * is left alone: this maps the device's monotonic clock, [System.nanoTime],
 * onto the server's time, so that what the device recorded can be put on one
 * clock with what other devices disciplined to the same server recorded.
 *
 * It polls the server and fits an offset and a rate to the samples the
 * network delayed least, by least squares, as chrony does.
 */
class UserspaceClock {
    /** The server's time at some instant, and how far out it may be. */
    data class Reading(
        /** Nanoseconds since the Unix epoch. */
        val epochNanos: Long,
        val errorNanos: Long,
    )

    /** How well the clock is disciplined, for showing. */
    data class Status(
        val server: String,
        /** Polls answered in the window the fit is taken over. */
        val samples: Int,
        /** Null until there are enough samples to fit. */
        val errorNanos: Long?,
    )

    private class Sample(val local: Long, val offset: Long, val delay: Long)

    /** Server time = local + [offset] + [rate] × (local − [base]). */
    private class Model(val base: Long, val offset: Double, val rate: Double, val errorNanos: Long)

    @Volatile
    private var model: Model? = null

    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status.asStateFlow()

    /** The server's time at monotonic time [nanoTime], once disciplined. */
    fun toNtp(nanoTime: Long): Reading? {
        val model = model ?: return null
        val offset = model.offset + model.rate * (nanoTime - model.base)
        return Reading(nanoTime + offset.toLong(), model.errorNanos)
    }

    /** Poll [server] until cancelled. */
    suspend fun discipline(server: String) {
        val samples = ArrayDeque<Sample>()
        model = null
        _status.value = Status(server, 0, null)
        try {
            while (true) {
                withContext(Dispatchers.IO) { runCatching { query(server) } }.onSuccess { sample ->
                    samples.addLast(sample)
                    while (samples.size > WINDOW) samples.removeFirst()
                    model = fit(samples)
                }
                _status.value = Status(server, samples.size, model?.errorNanos)
                // Poll quickly until a fit is possible, then settle.
                delay(if (samples.size < FIT_MINIMUM) STARTUP_POLL_MILLIS else POLL_MILLIS)
            }
        } finally {
            model = null
            _status.value = null
        }
    }

    /** One SNTP exchange (RFC 4330). */
    private fun query(server: String): Sample {
        val address = InetAddress.getByName(server)
        DatagramSocket().use { socket ->
            socket.soTimeout = TIMEOUT_MILLIS
            val request = ByteArray(PACKET_BYTES)
            // Leap indicator 0, version 4, mode 3 (client).
            request[0] = 0x23
            // A transmit timestamp the server must echo back, so that a late
            // reply to an earlier poll is not taken for this one's.
            val cookie = ByteArray(8).also { random.nextBytes(it) }
            cookie.copyInto(request, TRANSMIT)
            val sent = System.nanoTime()
            socket.send(DatagramPacket(request, request.size, address, NTP_PORT))
            val reply = DatagramPacket(ByteArray(PACKET_BYTES), PACKET_BYTES)
            socket.receive(reply)
            val received = System.nanoTime()
            val data = reply.data
            check(reply.length >= PACKET_BYTES) { "Short NTP reply" }
            check(data[0].toInt() and 0x7 == 4) { "Not an NTP server reply" }
            check(data[1].toInt() != 0) { "The NTP server declined (kiss-o'-death)" }
            check(data.copyOfRange(ORIGINATE, ORIGINATE + 8).contentEquals(cookie)) { "NTP reply to another request" }
            val serverReceived = epochNanos(data, RECEIVE)
            val serverSent = epochNanos(data, TRANSMIT)
            return Sample(
                local = sent + (received - sent) / 2,
                offset = ((serverReceived - sent) + (serverSent - received)) / 2,
                delay = (received - sent) - (serverSent - serverReceived),
            )
        }
    }

    companion object {
        private const val NTP_PORT = 123
        private const val PACKET_BYTES = 48
        private const val ORIGINATE = 24
        private const val RECEIVE = 32
        private const val TRANSMIT = 40
        private const val TIMEOUT_MILLIS = 2_000

        private const val POLL_MILLIS = 16_000L
        private const val STARTUP_POLL_MILLIS = 2_000L

        /** Samples fitted over: about seventeen minutes of polls. */
        private const val WINDOW = 64

        /** Samples needed before the clock is trusted at all. */
        private const val FIT_MINIMUM = 4

        /**
         * The fraction of the window, least delayed first, that is fitted. A
         * sample the network held up in one direction more than the other is
         * out by half the difference, and the samples held up least are the
         * least likely to have been held up unevenly.
         */
        private const val FITTED = 0.5

        /** Seconds from 1900, NTP's epoch, to 1970. */
        private const val UNIX_FROM_NTP = 2_208_988_800L

        private val random = SecureRandom()

        private fun epochNanos(data: ByteArray, at: Int): Long {
            fun word(at: Int): Long = (0 until 4).fold(0L) { acc, i -> acc shl 8 or (data[at + i].toLong() and 0xff) }
            var seconds = word(at)
            // NTP seconds wrap in 2036; a small count is the next era.
            if (seconds < 0x8000_0000L) seconds += 1L shl 32
            val fraction = word(at + 4)
            return (seconds - UNIX_FROM_NTP) * 1_000_000_000L + (fraction * 1_000_000_000L ushr 32)
        }

        /**
         * Offset and rate by least squares over the least-delayed samples.
         * Its error is half the least delay, which bounds how unevenly the
         * network can have held those up, plus how far they scatter from
         * the fit.
         */
        private fun fit(window: Collection<Sample>): Model? {
            if (window.size < FIT_MINIMUM) return null
            val fitted = window.sortedBy { it.delay }.take(maxOf(2, (window.size * FITTED).toInt()))
            val base = fitted.maxOf { it.local }
            val xs = fitted.map { (it.local - base).toDouble() }
            val ys = fitted.map { it.offset.toDouble() }
            val meanX = xs.average()
            val meanY = ys.average()
            val spread = xs.sumOf { (it - meanX) * (it - meanX) }
            val rate = if (spread > 0) xs.indices.sumOf { (xs[it] - meanX) * (ys[it] - meanY) } / spread else 0.0
            val offset = meanY - rate * meanX
            val scatter = sqrt(xs.indices.sumOf { val r = ys[it] - (offset + rate * xs[it]); r * r } / fitted.size)
            val error = fitted.minOf { it.delay } / 2 + scatter.toLong()
            return Model(base, offset, rate, abs(error))
        }
    }
}
