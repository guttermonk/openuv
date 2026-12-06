package dev.guttermonk.uvwidget.net

import dev.guttermonk.uvwidget.core.source.HttpTransport
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * The one piece of real I/O.
 *
 * Uses `enqueue` with a cancellable continuation rather than a blocking `execute` on an IO
 * dispatcher, so that when [dev.guttermonk.uvwidget.core.source.SourceChain] times a source
 * out the HTTP call is genuinely aborted instead of being left to finish into a vacuum.
 */
class OkHttpTransport(private val client: OkHttpClient) : HttpTransport {

    override suspend fun getText(url: String, headers: Map<String, String>): String {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()

        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)

            continuation.invokeOnCancellation { call.cancel() }

            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isCancelled) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (!it.isSuccessful) {
                            continuation.resumeWithException(
                                IOException("HTTP ${it.code} from $url"),
                            )
                            return
                        }
                        continuation.resume(it.body.string())
                    }
                }
            })
        }
    }

    companion object {
        fun client(cacheDir: File): OkHttpClient = OkHttpClient.Builder()
            // MET Norway's terms require honouring the Expires and Last-Modified headers it
            // sends. An HTTP cache does that for free and conditionalises the request, which
            // is both politer to them and cheaper for us.
            .cache(okhttp3.Cache(File(cacheDir, "http"), CACHE_BYTES))
            .build()

        private const val CACHE_BYTES = 4L * 1024 * 1024
    }
}
