package dev.hearthd.android.kiosk.dashboard

import dev.hearthd.android.kiosk.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/** The names of the kiosks the hearthd at [baseUrl] is configured with. */
suspend fun fetchKiosks(baseUrl: String): List<String> = withContext(Dispatchers.IO) {
    val request = Request.Builder().url("$baseUrl/v1/kiosks").build()
    Http.client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
        val body = response.body?.string() ?: throw IOException("empty body")
        val kiosks = JSONObject(body).getJSONArray("kiosks")
        (0 until kiosks.length()).map { kiosks.getJSONObject(it).getString("name") }
    }
}
