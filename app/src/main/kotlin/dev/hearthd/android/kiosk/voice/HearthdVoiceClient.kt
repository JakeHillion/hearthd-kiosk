package dev.hearthd.android.kiosk.voice

import dev.hearthd.android.kiosk.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/** What hearthd says about one exchange, in reply to each upload and at the end. */
data class ExchangeStatus(
    val state: State,
    /** The transcript so far; each one replaces the last. */
    val text: String,
) {
    enum class State(val wire: String) {
        /** Keep uploading. */
        LISTENING("listening"),

        /** The request has ended; the final transcript is still to come. */
        FINISHING("finishing"),

        /** [text] is the final transcript. */
        FINAL("final"),

        FAILED("failed"),
    }
}

/**
 * hearthd's voice API. A kiosk that hears the wake word opens an exchange and
 * uploads its microphone audio to it; hearthd transcribes the request.
 */
class HearthdVoiceClient(baseUrl: String) {
    private val voice = "${baseUrl.trimEnd('/')}/v1/voice"

    private val client = Http.client

    // hearthd holds the result request open until the outcome is known, which
    // can take half a minute.
    private val patient = client.newBuilder()
        .readTimeout(RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** Open an exchange for audio at [sampleRate]; returns its id. */
    suspend fun open(sampleRate: Int): String {
        val body = JSONObject().put("sampleRate", sampleRate).toString().toRequestBody(JSON)
        return json(client, Request.Builder().url(voice).post(body).build()).getString("id")
    }

    /**
     * Upload [audio], whose first sample is number [firstSample] of the
     * exchange. Segments must arrive in order and without gaps.
     */
    suspend fun upload(id: String, firstSample: Long, audio: ShortArray): ExchangeStatus {
        val pcm = ByteBuffer.allocate(audio.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        pcm.asShortBuffer().put(audio)
        val request = Request.Builder().url("$voice/$id/audio/$firstSample").put(pcm.array().toRequestBody(PCM))
        return status(json(client, request.build()))
    }

    /** Wait for the exchange's outcome: final or failed. */
    suspend fun result(id: String): ExchangeStatus =
        status(json(patient, Request.Builder().url("$voice/$id").build()))

    private fun status(json: JSONObject): ExchangeStatus {
        val wire = json.getString("status")
        return ExchangeStatus(
            state = ExchangeStatus.State.entries.firstOrNull { it.wire == wire }
                ?: throw IOException("hearthd sent an unknown status: $wire"),
            text = json.stringOrNull("text").orEmpty(),
        )
    }

    // optString would turn a JSON null into the text "null".
    private fun JSONObject.stringOrNull(name: String): String? = if (isNull(name)) null else getString(name)

    private suspend fun json(client: OkHttpClient, request: Request): JSONObject =
        JSONObject(execute(client, request))

    private suspend fun execute(client: OkHttpClient, request: Request): String =
        withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("hearthd returned HTTP ${response.code}")
                response.body.string()
            }
        }

    private companion object {
        val JSON = "application/json".toMediaType()
        val PCM = "application/octet-stream".toMediaType()
        const val RESULT_TIMEOUT_SECONDS = 60L
    }
}
