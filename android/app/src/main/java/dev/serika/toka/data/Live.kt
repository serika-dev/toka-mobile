package dev.serika.toka.data

import android.net.ConnectivityManager
import android.net.Network
import dev.serika.toka.BuildConfig
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources

fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.intOrNull

/** How long to wait before trying again: longer each time, so a server that's down is left in peace. */
fun retryAfter(failures: Int): Long = (3_000L shl failures.coerceIn(0, 4)).coerceAtMost(40_000L)

/** Events from the server for as long as it's started; it reconnects by itself. */
class Live(private val store: Store, private val path: String, private val client: OkHttpClient = store.api.sse, private val onOpen: () -> Unit = {}, private val onEvent: (JsonObject) -> Unit) {
    private var source: EventSource? = null
    private var stopped = false
    private var failures = 0
    /** Which connection counts; an older one's last words are ignored. */
    private var turn = 0

    var connected = false
        private set

    fun start() {
        if (stopped) return
        val mine = ++turn
        val request = Request.Builder().url(BuildConfig.BASE_URL + path).build()
        source = EventSources.createFactory(client).newEventSource(request, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val event = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return
                store.scope.launch {
                    if (stopped || mine != turn) return@launch
                    if (event.text("type") == "connected") {
                        failures = 0
                        connected = true
                        onOpen()
                    } else onEvent(event)
                }
            }

            override fun onClosed(eventSource: EventSource) = again(mine)
            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) = again(mine)
        })
    }

    private fun again(from: Int) {
        store.scope.launch {
            if (from != turn) return@launch
            connected = false
            delay(retryAfter(failures++))
            if (from == turn) start()
        }
    }

    /** The phone is on another network, or back on one: don't wait for the old connection to be missed. */
    fun restart() {
        if (stopped) return
        connected = false
        failures = 0
        val mine = ++turn
        val old = source
        store.scope.launch {
            // Closing a secure connection says goodbye over the network, which Android doesn't allow on the main thread.
            withContext(Dispatchers.IO) {
                runCatching { old?.cancel() }
                runCatching { client.connectionPool.evictAll() }
            }
            if (mine == turn) start()
        }
    }

    fun stop() {
        stopped = true
        connected = false
        val old = source ?: return
        store.scope.launch(Dispatchers.IO) { runCatching { old.cancel() } }
    }
}

/**
 * What happens on Toka while the app is on screen (GET /api/live): counts,
 * edits and deletions go to the posts, new posts and replies to the lists that
 * are open. Events only carry ids and counts; anything else is asked for the
 * normal way, so blocks and mutes apply.
 */
class LiveToka(private val store: Store) {
    private var live: Live? = null
    /** Changes to one post in a row are read once. */
    private val rereads = HashMap<String, Job>()

    private val network = store.context.getSystemService(ConnectivityManager::class.java)
    private var watch: ConnectivityManager.NetworkCallback? = null

    /** Counts come in by themselves right now. */
    val on get() = live?.connected == true

    // The server says something every 25 seconds, so a minute of silence is a dead connection.
    private val client by lazy { store.api.http.newBuilder().readTimeout(65, TimeUnit.SECONDS).build() }

    fun start() {
        stop()
        // Whatever happened while nobody was listening.
        live = Live(store, "/api/live", client, onOpen = { store.feeds.forEach { it.nudge() } }, onEvent = ::receive).also { it.start() }
        // Told at once about the network we're on already, and then about every change.
        val offline = runCatching { network?.activeNetwork }.getOrNull() == null
        var current: Network? = null
        watch = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val changed = current != null || offline
                current = network
                if (changed) store.scope.launch { live?.restart() }
            }
        }.also { w -> runCatching { network?.registerDefaultNetworkCallback(w) } }
    }

    fun stop() {
        watch?.let { w -> runCatching { network?.unregisterNetworkCallback(w) } }
        watch = null
        live?.stop()
        live = null
    }

    private fun receive(e: JsonObject) {
        val id = e.text("id").orEmpty()
        val mine = e.text("by") != null && e.text("by") == store.me?.id
        when (e.text("type")) {
            "counts" -> store.counted(id, e.number("likes"), e.number("retweets"), e.number("replies"))
            "changed" -> if (id in store.posts) reread(id, e.text("kind") == "reply")
            "deleted" -> store.gone(id)
            // Your own too: it may come from the website.
            "post" -> {
                store.forYou.nudge()
                store.latest.nudge()
                if (mine || e.text("followed") == "true") store.following.nudge()
            }
            "reply" -> store.replied(id, e.text("tweetId").orEmpty(), e.text("parentId"))
            "notification" -> store.notified()
        }
    }

    private fun reread(id: String, reply: Boolean) {
        if (rereads[id]?.isActive == true) return
        rereads[id] = store.scope.launch {
            delay(150)
            store.fetch(id, reply)
            rereads.remove(id)
        }
    }
}
