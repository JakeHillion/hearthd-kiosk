package dev.hearthd.android.kiosk.acoustic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The registration and every subsequent instruction belong to this kiosk's own exchange. */
internal class VoiceCoordination(baseUrl: String) {
    private val voice = baseUrl.trimEnd('/').toHttpUrlOrNull()?.newBuilder()?.addPathSegments("v1/voice")?.build()

    /** Subtract offsetSamples from a local 48 kHz sample index to place it on this timeline. */
    data class Timeline(val id: String, val offsetSamples: Double) : State

    suspend fun align(recording: ChirpRecording, play: (Long) -> Boolean): Timeline {
        val url = requireNotNull(voice) { "Set the hearthd base URL" }
        val start = recording.cursor
        val registered = request(url, "POST", JSONObject().put("coordinate", true))
        val uuid = requireNotNull(registered).getString("uuid")
        val coordination = url.newBuilder().addPathSegment(uuid).addPathSegment("coordination").build()
        return follow(coordination, recording, start, play)
    }

    private suspend fun follow(url: HttpUrl, recording: ChirpRecording, start: Long, play: (Long) -> Boolean): Timeline =
        coroutineScope {
            var revision = 0L
            var reporter: Job? = null
            var heard: Long? = null
            var emitted = false
            try {
                var state = poll(url, revision)
                while (state is Turn) {
                    reporter?.cancelAndJoin()
                    check(state.revision > revision) { "Stale coordination revision" }
                    val turn = state
                    // A chirp can already be in the recording when the instruction arrives.
                    // Use the GET timing only to exclude old turns, including chirps from a
                    // different cohort that used the speakers while this cohort was queued.
                    val from = maxOf(start, recording.sampleAt(turn.startNanos),
                        heard?.plus(CHIRP_FRAMES) ?: 0L)
                    val resource = if (turn.emit) "emissions" else "observations"
                    val target = url.newBuilder().addPathSegment(resource).addPathSegment(turn.id).build()
                    if (turn.emit) {
                        check(!emitted) { "Repeated emission instruction" }
                        emitted = true
                    }
                    revision = turn.revision
                    reporter = launch {
                        val sample = if (turn.emit) {
                            val beforePlay = recording.cursor
                            val played = withContext(Dispatchers.IO) { play(turn.playByNanos) }
                            if (played) withTimeoutOrNull(1400) { recording.nextHit(maxOf(from, beforePlay)) }
                            else null
                        } else {
                            recording.nextHit(from)
                        }
                        if (sample != null) heard = sample
                        val body = if (sample == null) JSONObject().put("status", "failed")
                            else JSONObject().put("sample", sample)
                        request(target, "PUT", body)
                    }
                    state = poll(url, revision)
                }
                state as Timeline
            } finally {
                reporter?.cancel()
            }
        }

    sealed interface State
    private data class Turn(
        val revision: Long,
        val id: String,
        val emit: Boolean,
        val startNanos: Long,
        val playByNanos: Long,
    ) : State

    private suspend fun poll(url: HttpUrl, after: Long): State {
        val poll = url.newBuilder().addQueryParameter("after", after.toString()).build()
        while (true) {
            val sent = System.nanoTime()
            val state = request(poll, "GET") ?: continue
            val received = System.nanoTime()
            if (state.has("status")) {
                check(state.getString("status") == "complete") { "hearthd could not align this exchange" }
                return Timeline(state.getString("timelineId"), state.getDouble("offsetSamples"))
            }
            val age = TimeUnit.MILLISECONDS.toNanos(state.getLong("ageMs"))
            val held = TimeUnit.MILLISECONDS.toNanos(state.getLong("waitMs"))
            // The server could have received this request as early as 'sent'. Subtract its
            // own hold time from the RTT; neither side ever exchanges a wall-clock timestamp.
            val earliest = minOf(sent + held, received) - age - 1_000_000
            val latest = received - age + 1_000_000
            // On a stalled network, discard hits of uncertain provenance at the boundary.
            val start = if (latest - earliest > 40_000_000) latest else earliest
            return Turn(state.getLong("revision"), state.getString("turn"), state.getBoolean("emit"),
                start, earliest + TimeUnit.MILLISECONDS.toNanos(1800))
        }
    }

    private suspend fun request(url: HttpUrl, method: String, data: JSONObject? = null): JSONObject? {
        val body = data?.toString()?.toRequestBody(JSON)
        val request = Request.Builder().url(url).method(method, body).build()
        // GET and the per-turn PUTs are idempotent. Retrying a lost registration response could
        // introduce a second participant for the same kiosk.
        return try {
            exchange(request)
        } catch (e: IOException) {
            if (method == "POST") throw e
            delay(50)
            exchange(request)
        }
    }

    private suspend fun exchange(request: Request): JSONObject? = suspendCancellableCoroutine { waiting ->
        val call = client.newCall(request)
        waiting.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { waiting.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val json = response.use {
                        check(it.isSuccessful) { "hearthd returned HTTP ${it.code}" }
                        it.body.string().takeIf(String::isNotBlank)?.let(::JSONObject)
                    }
                    waiting.resume(json)
                } catch (e: Exception) {
                    waiting.resumeWithException(e)
                }
            }
        })
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        val client = OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false)
            .callTimeout(4, TimeUnit.SECONDS).build()
    }
}
