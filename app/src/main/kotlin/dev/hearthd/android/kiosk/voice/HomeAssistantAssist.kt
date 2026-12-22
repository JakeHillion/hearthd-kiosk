package dev.hearthd.android.kiosk.voice

import android.media.AudioAttributes
import android.media.MediaPlayer
import dev.hearthd.android.kiosk.net.Http
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Hands a transcribed request to a Home Assistant Assist pipeline over its
 * WebSocket API. hearthd has already turned the speech into text, so the run
 * starts at the `intent` stage; Home Assistant acts on the request and
 * synthesises the reply, which is played back here.
 *
 * Flow of one request (see [respond]): connect → auth handshake →
 * `assist_pipeline/run` → `intent-end` reply → `tts-end` audio URL, which we
 * play. Each HA event maps to a [VoiceEvent].
 */
class HomeAssistantAssist(
    baseUrl: String,
    private val pipelineId: String?,
) {

    private val base = baseUrl.trimEnd('/')

    // OkHttp performs the WebSocket upgrade over an http(s) URL — it rejects a
    // ws/wss scheme — so the endpoint stays https here.
    private val wsUrl = "$base/api/websocket"

    private val client = Http.client.newBuilder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS) // long-lived socket
        .build()

    private val auth = HomeAssistantAuth(client, base)

    /** Run the pipeline on [request], the text of what was said. */
    fun respond(request: String): Flow<VoiceEvent> = callbackFlow {
        // Capture the producer: the WebSocket callbacks run on OkHttp threads
        // where this scope is not an implicit receiver.
        val producer = this

        val token = try {
            auth.accessToken()
        } catch (e: Exception) {
            producer.trySend(VoiceEvent.Failed("Couldn't authenticate with Home Assistant: ${e.message}"))
            producer.close()
            return@callbackFlow
        }

        var ttsStarted = false

        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = JSONObject(text)
                when (msg.optString("type")) {
                    "auth_required" ->
                        webSocket.send(JSONObject().put("type", "auth").put("access_token", token).toString())
                    "auth_ok" ->
                        webSocket.send(runCommand(request))
                    "auth_invalid" -> {
                        producer.trySend(VoiceEvent.Failed("Home Assistant rejected the token"))
                        producer.close()
                    }
                    "result" ->
                        if (!msg.optBoolean("success", true)) {
                            val err = msg.optJSONObject("error")?.optString("message") ?: "pipeline run rejected"
                            producer.trySend(VoiceEvent.Failed(err))
                            producer.close()
                        }
                    "event" -> handleEvent(msg.optJSONObject("event") ?: JSONObject())
                }
            }

            private fun handleEvent(event: JSONObject) {
                val data = event.optJSONObject("data") ?: JSONObject()
                when (event.optString("type")) {
                    "intent-start" ->
                        producer.trySend(VoiceEvent.Thinking)
                    "intent-end" ->
                        producer.trySend(VoiceEvent.Response(responseText(data)))
                    "tts-end" -> {
                        ttsStarted = true
                        val url = absolute(data.optJSONObject("tts_output")?.optString("url"))
                        producer.launch {
                            producer.trySend(VoiceEvent.Speaking)
                            if (url != null) playTts(url)
                            producer.trySend(VoiceEvent.Done)
                            producer.close()
                        }
                    }
                    "run-end" ->
                        // If the pipeline produced no speech, nothing else will close us.
                        if (!ttsStarted) {
                            producer.trySend(VoiceEvent.Done)
                            producer.close()
                        }
                    "error" -> {
                        producer.trySend(VoiceEvent.Failed(data.optString("message", "pipeline error")))
                        producer.close()
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                producer.trySend(VoiceEvent.Failed(t.message ?: "connection failed"))
                producer.close()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                producer.close()
            }
        }

        val webSocket = client.newWebSocket(Request.Builder().url(wsUrl).build(), listener)
        awaitClose { webSocket.cancel() }
    }

    /** The `assist_pipeline/run` command; id 1 is the only command we issue. */
    private fun runCommand(text: String): String {
        val cmd = JSONObject()
            .put("id", 1)
            .put("type", "assist_pipeline/run")
            .put("start_stage", "intent")
            .put("end_stage", "tts")
            .put("input", JSONObject().put("text", text))
        if (!pipelineId.isNullOrBlank()) cmd.put("pipeline", pipelineId)
        return cmd.toString()
    }

    /** Play the TTS audio and suspend until it finishes (or errors). */
    private suspend fun playTts(url: String) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont: CancellableContinuation<Unit> ->
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                setOnPreparedListener { start() }
                setOnCompletionListener { resumeOnce(cont); release() }
                setOnErrorListener { _, _, _ -> resumeOnce(cont); release(); true }
                setDataSource(url)
                prepareAsync()
            }
            cont.invokeOnCancellation { runCatching { player.release() } }
        }
    }

    private fun resumeOnce(cont: CancellableContinuation<Unit>) {
        if (cont.isActive) cont.resume(Unit)
    }

    private fun absolute(url: String?): String? = when {
        url.isNullOrBlank() -> null
        url.startsWith("http") -> url
        else -> base + url
    }

    private fun responseText(data: JSONObject): String =
        data.optJSONObject("intent_output")
            ?.optJSONObject("response")
            ?.optJSONObject("speech")
            ?.optJSONObject("plain")
            ?.optString("speech")
            .orEmpty()
}
