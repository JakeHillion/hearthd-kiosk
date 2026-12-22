package dev.hearthd.android.kiosk.net

import dev.hearthd.android.kiosk.BuildConfig
import dev.hearthd.android.kiosk.settings.HearthdSettings
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * The kiosk's one HTTP client, so that everything shares a connection pool and
 * requests to a server reuse a connection to it. A caller that needs other
 * timeouts derives its own with [OkHttpClient.newBuilder], which keeps the pool.
 */
object Http {
    /** The app and the exact build of it, so servers' logs say which is calling. */
    val USER_AGENT = "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME}"

    private class Identity(val host: String, val kiosk: String)

    @Volatile
    private var identity: Identity? = null

    /** Name this device's kiosk to its hearthd, on every request to that host and no other. */
    fun identifyTo(hearthd: HearthdSettings) {
        identity = hearthd.takeIf { it.configured }
            ?.baseUrl?.toHttpUrlOrNull()
            ?.let { Identity(it.host, hearthd.kiosk) }
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
        }
        // A network interceptor sees each redirect as a request of its own, so
        // one that leaves hearthd doesn't take the name with it.
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val kiosk = identity?.takeIf { it.host == request.url.host }?.kiosk
                ?: return@addNetworkInterceptor chain.proceed(request)
            val headers = request.headers.newBuilder().addUnsafeNonAscii("Hearthd-Kiosk", kiosk).build()
            chain.proceed(request.newBuilder().headers(headers).build())
        }
        .build()
}
