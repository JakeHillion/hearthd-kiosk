package dev.hearthd.android.kiosk.net

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

/** Make the call and [read] its response off the main thread. Cancelling drops the connection. */
suspend fun <T> Call.await(read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) =
                continuation.resumeWith(runCatching { response.use(read) })

            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
        },
    )
}
