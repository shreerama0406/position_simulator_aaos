package com.possim.sim.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

class HttpException(val code: Int, message: String) : IOException(message)

/**
 * Enforces a minimum spacing between requests per host, as required by the usage
 * policies of public OSM services (e.g. Nominatim: max 1 request/second).
 */
class HostRateLimiter(private val minIntervalMs: (String) -> Long) : Interceptor {
    private val next = HashMap<String, Long>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val host = chain.request().url.host
        val interval = minIntervalMs(host)
        if (interval > 0) {
            val wait: Long
            synchronized(next) {
                val now = System.currentTimeMillis()
                val at = maxOf(now, next[host] ?: 0L)
                next[host] = at + interval
                wait = at - now
            }
            if (wait > 0) Thread.sleep(wait)
        }
        return chain.proceed(chain.request())
    }
}

/** Shared HTTP stack: identifying User-Agent, per-host rate limits, on-disk cache. */
class Http(userAgent: () -> String, cacheDir: File?) {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .apply { if (cacheDir != null) cache(Cache(File(cacheDir, "http"), 50L * 1024 * 1024)) }
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent()).build())
        }
        .addInterceptor(HostRateLimiter { host ->
            when {
                host.contains("nominatim") -> 1100L
                host.contains("opentopodata") -> 1100L
                host.contains("photon.komoot") -> 250L
                host.contains("openstreetmap.de") || host.contains("project-osrm") -> 500L
                else -> 0L
            }
        })
        .build()

    suspend fun get(url: String): String = execute(Request.Builder().url(url).get().build())

    suspend fun postJson(url: String, json: String): String = execute(
        Request.Builder().url(url).post(json.toRequestBody("application/json".toMediaType())).build(),
    )

    private suspend fun execute(req: Request): String = withContext(Dispatchers.IO) {
        val call = client.newCall(req)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { cont.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    response.use { r ->
                        val body = r.body?.string().orEmpty()
                        if (!r.isSuccessful) {
                            val msg = body.take(300).ifBlank { r.message }
                            cont.resumeWithException(HttpException(r.code, "HTTP ${r.code}: $msg"))
                        } else cont.resume(body) { }
                    }
                }
            })
        }
    }
}
