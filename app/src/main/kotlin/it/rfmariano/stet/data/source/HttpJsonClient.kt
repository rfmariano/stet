package it.rfmariano.stet.data.source

import it.rfmariano.stet.BuildConfig
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Shared OkHttp JSON/HEAD client with 20 MiB HTTP disk cache (reused by Coil and all book sources).
 */
class HttpJsonClient(
    val okHttpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun getString(url: String): String? = withContext(ioDispatcher) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        awaitCall(req) { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }

    suspend fun getJsonObject(url: String): JsonObject? {
        val raw = getString(url) ?: return null
        return parseJsonObject(raw)
    }

    fun parseJsonObject(raw: String): JsonObject? = try {
        json.parseToJsonElement(raw) as? JsonObject
    } catch (_: Exception) {
        null
    }

    suspend fun headReturnsOk(url: String): Boolean = withContext(ioDispatcher) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .head()
            .build()
        awaitCall(req) { resp ->
            resp.isSuccessful && (resp.header("Content-Length")?.toLongOrNull() ?: 1000L) > 100L
        } ?: false
    }

    private suspend fun <T> awaitCall(request: Request, handleResponse: (Response) -> T?): T? =
        suspendCancellableCoroutine { cont ->
            val call = okHttpClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = try {
                            response.use(handleResponse)
                        } catch (_: Exception) {
                            null
                        }
                        if (cont.isActive) cont.resume(result)
                    }
                },
            )
        }

    companion object {
        val USER_AGENT: String = "Stet/${BuildConfig.VERSION_NAME} (+https://github.com/rfmariano/stet)"
        private const val CACHE_SIZE_BYTES = 20L * 1024L * 1024L

        fun createSharedOkHttpClient(cacheDir: File?): OkHttpClient {
            val builder = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(8, TimeUnit.SECONDS)
                .followRedirects(true)
            if (cacheDir != null) {
                builder.cache(Cache(File(cacheDir, "stet_http_cache"), CACHE_SIZE_BYTES))
            }
            return builder.build()
        }

        fun encodeQuery(value: String): String = URLEncoder.encode(value.trim(), "UTF-8")

        fun extractYear(raw: String?): Int {
            if (raw.isNullOrBlank()) return 0
            val m = YEAR_RE.find(raw) ?: return 0
            return m.value.toIntOrNull() ?: 0
        }

        private val YEAR_RE = Regex("\\b(1[0-9]{3}|20[0-9]{2})\\b")
    }
}

internal fun JsonObject.str(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

internal fun JsonObject.intVal(key: String): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: 0

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonElement.asStr(): String = (this as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
