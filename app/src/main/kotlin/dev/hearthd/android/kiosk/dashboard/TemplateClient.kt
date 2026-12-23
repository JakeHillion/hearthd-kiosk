package dev.hearthd.android.kiosk.dashboard

import dev.hearthd.android.kiosk.net.Http
import dev.hearthd.android.kiosk.net.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.HttpURLConnection.HTTP_NOT_MODIFIED
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Fetches the content-addressed `/<kiosk>/state` + `/template/<hash>` pair shared by the
 * dashboard and template-control paths. Content addressing gives integrity for
 * free: [fetchTemplateJson] verifies the body against the requested sha256 before
 * returning it, so callers parse only verified bytes.
 */
class TemplateClient(private val client: OkHttpClient = Http.client) {

    // hearthd sends nothing while it holds a request, so the wait is allowed for
    // on top of the time a server normally gets to answer.
    private val patient = client.newBuilder()
        .readTimeout(WAIT_SECONDS + 15, TimeUnit.SECONDS)
        .build()

    /**
     * Fetch the state. Given the [etag] of the last one, hearthd holds the request
     * until the state differs from it; null means that it still didn't after
     * [WAIT_SECONDS].
     */
    suspend fun fetchState(stateUrl: String, etag: String?): StateResponse? {
        val request = Request.Builder().url(stateUrl)
        if (etag != null) {
            request.header("If-None-Match", etag).header("Prefer", "wait=$WAIT_SECONDS")
        }
        return patient.newCall(request.build()).await { response ->
            if (response.code == HTTP_NOT_MODIFIED) return@await null
            if (!response.isSuccessful) throw IOException("state fetch failed: HTTP ${response.code}")
            val body = response.body?.string() ?: throw IOException("state fetch: empty body")
            StateResponse.fromJson(body, response.header("ETag"))
        }
    }

    /** Fetch and sha256-verify the template body for [hash]; returns its JSON text. */
    suspend fun fetchTemplateJson(stateUrl: String, hash: String): String =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(templateUrl(stateUrl, hash)).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("template fetch failed: HTTP ${response.code}")
                }
                val bytes = response.body?.bytes() ?: throw IOException("template fetch: empty body")
                val actual = sha256Hex(bytes)
                if (!actual.equals(hash, ignoreCase = true)) {
                    throw IOException("template sha256 mismatch: expected $hash, got $actual")
                }
                String(bytes, Charsets.UTF_8)
            }
        }

    companion object {
        private const val WAIT_SECONDS = 60L

        /** Derive `…/template/<hash>`, shared by every kiosk, from the configured `…/<kiosk>/state`. */
        internal fun templateUrl(stateUrl: String, hash: String): String =
            stateUrl.toHttpUrl().newBuilder("../template/$hash")!!.build().toString()

        private fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }
}
