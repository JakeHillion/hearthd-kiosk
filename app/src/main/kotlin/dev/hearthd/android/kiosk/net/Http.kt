package dev.hearthd.android.kiosk.net

import okhttp3.OkHttpClient

/**
 * The kiosk's one HTTP client, so that everything shares a connection pool and
 * requests to a server reuse a connection to it. A caller that needs other
 * timeouts derives its own with [OkHttpClient.newBuilder], which keeps the pool.
 */
object Http {
    val client: OkHttpClient = OkHttpClient()
}
