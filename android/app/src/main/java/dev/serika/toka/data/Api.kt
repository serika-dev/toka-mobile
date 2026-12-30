package dev.serika.toka.data

import android.content.Context
import androidx.core.content.edit
import dev.serika.toka.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** An answer from Toka that wasn't a success; `message` is fit to show. */
class ApiException(val status: Int, message: String, val code: String? = null, val data: JsonObject? = null) : IOException(message)

fun Throwable.friendly(fallback: String = "Something went wrong"): String = when (this) {
    is ApiException -> message ?: fallback
    is IOException -> "No connection. Check your internet."
    else -> fallback
}

/** Toka's session cookies, kept in the app's private storage (never backed up). */
class SessionCookies(context: Context) : CookieJar {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)
    private val host = BuildConfig.BASE_URL.toHttpUrl()

    @Volatile
    private var cookies: Map<String, Cookie> = prefs.all.mapNotNull { (_, v) -> Cookie.parse(host, v as? String ?: return@mapNotNull null) }.associateBy { it.name }

    val signedIn get() = cookies.values.any { it.name == "toka_session" || it.name == "toka_refresh" }

    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        if (url.host == host.host) cookies.values.filter { it.expiresAt > System.currentTimeMillis() } else emptyList()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (url.host != host.host) return
        val next = this.cookies.toMutableMap()
        for (c in cookies) if (c.value.isEmpty() || c.expiresAt <= System.currentTimeMillis()) next.remove(c.name) else next[c.name] = c
        this.cookies = next
        prefs.edit {
            clear()
            next.forEach { (name, c) -> putString(name, c.toString()) }
        }
    }

    @Synchronized
    fun clear() {
        cookies = emptyMap()
        prefs.edit { clear() }
    }
}

val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    encodeDefaults = false
}

private val JSON = "application/json; charset=utf-8".toMediaType()

class Api(context: Context) {
    val cookies = SessionCookies(context)

    /** One client for everything, so calls and images share warm HTTP/2 connections. */
    val http: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookies)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(if (request.url.host == HOST) request.newBuilder().header("User-Agent", AGENT).build() else request)
        }
        .build()

    val sse: OkHttpClient = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()

    /** Called when Toka says the session is over. */
    var onSignedOut: () -> Unit = {}

    suspend inline fun <reified T> get(path: String): T = parse(call("GET", path, null))

    suspend inline fun <reified T> send(method: String, path: String, vararg body: Pair<String, Any?>): T = parse(call(method, path, jsonBody(*body)))

    suspend fun post(path: String, vararg body: Pair<String, Any?>) {
        call("POST", path, jsonBody(*body))
    }

    suspend inline fun <reified T> parse(text: String): T = withContext(Dispatchers.Default) { json.decodeFromString<T>(text) }

    fun jsonBody(vararg fields: Pair<String, Any?>): RequestBody =
        JsonObject(fields.mapNotNull { (k, v) -> v?.let { k to element(it) } }.toMap()).toString().toRequestBody(JSON)

    private fun element(v: Any): JsonElement = when (v) {
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> kotlinx.serialization.json.JsonArray(v.map { element(it!!) })
        is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to element(it.value!!) })
        else -> error("Can't send ${v::class}")
    }

    suspend fun call(method: String, path: String, body: RequestBody?): String {
        val request = Request.Builder().url(if (path.startsWith("http")) path else BuildConfig.BASE_URL + path)
            .method(method, body ?: if (method == "GET" || method == "DELETE") null else "{}".toRequestBody(JSON))
            .build()
        val (status, text) = http.newCall(request).await()
        if (status in 200..299) return text
        val error = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        val code = (error?.get("code") as? JsonPrimitive)?.contentOrNull
        val message = (error?.get("error") as? JsonPrimitive)?.contentOrNull
        if (status == 401 && path == "/api/profile") onSignedOut()
        throw ApiException(status, message ?: if (status >= 500) "Toka is having trouble. Try again in a moment." else "Something went wrong ($status)", code, error)
    }

    /** A file, as it is. */
    suspend fun bytes(path: String): ByteArray = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build().newCall(Request.Builder().url(BuildConfig.BASE_URL + path).build()).await { it.code to it.body.bytes() }
        .let { (status, data) -> if (status in 200..299) data else throw ApiException(status, "Couldn’t download the file") }

    private suspend fun Call.await() = await { it.code to it.body.string() }

    private suspend fun <T> Call.await(read: (Response) -> T): T = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use(read)
                    if (cont.isActive) cont.resume(result)
                } catch (e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        })
    }

    companion object {
        private val HOST = BuildConfig.BASE_URL.toHttpUrl().host
        val AGENT = "TokaAndroid/${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
    }
}
