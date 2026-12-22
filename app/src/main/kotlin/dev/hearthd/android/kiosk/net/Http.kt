package dev.hearthd.android.kiosk.net

import dev.hearthd.android.kiosk.BuildConfig
import okhttp3.OkHttpClient

/**
 * The kiosk's one HTTP client, so that everything shares a connection pool and
 * requests to a server reuse a connection to it. A caller that needs other
 * timeouts derives its own with [OkHttpClient.newBuilder], which keeps the pool.
 */
object Http {
    /** The app and the exact build of it, so servers' logs say which is calling. */
    val USER_AGENT = "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME}"

    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
        }
        .build()
}
