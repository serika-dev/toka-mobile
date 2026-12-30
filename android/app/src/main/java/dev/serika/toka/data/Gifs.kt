package dev.serika.toka.data

import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import kotlinx.coroutines.launch

/** GIF lists seen since the app started. The picker opens with what's here and refreshes it quietly. */
class Gifs(private val store: Store) {
    class Seen(val gifs: List<Gif>, val next: String?, val at: Long = System.currentTimeMillis())

    private val seen = object : LinkedHashMap<String, Seen>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>) = size > 40
    }

    /** `trending`, `favorites`, or what's searched for. */
    fun known(key: String): Seen? = seen[key]

    suspend fun load(key: String, after: Seen? = null): Seen {
        val base = when (key) {
            "trending" -> "/api/gifs/trending?"
            "favorites" -> "/api/gifs/favorites?"
            else -> "/api/gifs/search?q=${enc(key.removePrefix("q:"))}&"
        }
        val page = store.api.get<GifPage>(base + (after?.next?.let { "cursor=${enc(it)}" } ?: ""))
        return Seen(if (after == null) page.gifs else (after.gifs + page.gifs).distinctBy { it.id }, page.next).also { seen[key] = it }
    }

    /** Have the first ones, and their pictures, on the phone before the picker is asked for. */
    fun warm() {
        if (!store.signedIn || "trending" in seen) return
        store.scope.launch {
            val first = runCatching { load("trending") }.getOrNull() ?: return@launch
            val loader = SingletonImageLoader.get(store.context)
            for (g in first.gifs.take(12)) g.preview.still?.let { loader.enqueue(ImageRequest.Builder(store.context).data(it).build()) }
        }
    }

    suspend fun star(gif: Gif, on: Boolean) {
        val before = seen["favorites"]
        if (before != null) seen["favorites"] = Seen(if (on) listOf(gif) + before.gifs else before.gifs.filter { it.id != gif.id }, null, before.at)
        try {
            if (on) store.api.post("/api/gifs/favorites", "id" to gif.id) else store.api.call("DELETE", "/api/gifs/favorites?id=${enc(gif.id)}", null)
        } catch (e: Exception) {
            if (before != null) seen["favorites"] = before
            throw e
        }
    }
}
