package dev.serika.toka.ui

import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import androidx.navigation.NavHostController
import dev.serika.toka.BuildConfig
import dev.serika.toka.data.enc
import kotlinx.coroutines.channels.Channel

/** Where things go. Routes mirror the website's paths, so links and pushes open the same screens. */
class Nav(private val context: Context, val controller: NavHostController, private val mayWrite: (() -> Unit) -> Unit) {
    /** Tabs asked for from elsewhere; the tab screen picks them up when it's showing. */
    val tabs = Channel<String>(Channel.CONFLATED)

    /** A finger is pulling the page back, so it has to move exactly with it. */
    var dragging = false

    fun post(path: String) = go(path.trimStart('/'))
    fun profile(username: String) = go("user/${enc(username)}")
    /** Who follows someone ([which] is `followers`), or whom they follow (`following`). */
    fun people(username: String, which: String) = go("people/${enc(username)}/$which")
    fun search(q: String) = go("search?q=${enc(q)}")
    fun conversation(kind: String, id: String) = go("dm/$kind/$id")
    fun compose(replyTo: String? = null, quote: String? = null, text: String = "") = mayWrite { go("compose?reply=${replyTo.orEmpty()}&quote=${quote.orEmpty()}&edit=&text=${enc(text)}") }

    fun go(route: String) = controller.navigate(route) { launchSingleTop = true }

    fun back() {
        dragging = false
        if (controller.previousBackStackEntry != null) controller.popBackStack() else tab("home")
    }

    fun tab(route: String) {
        dragging = false
        controller.popBackStack("tabs", inclusive = false)
        tabs.trySend(route)
    }

    /** Open a Toka path (`/tweet/…`, `/@name`, …) in the app; false when it isn't one of ours. */
    fun path(path: String): Boolean {
        val clean = path.substringBefore('#').ifEmpty { "/" }
        val route = clean.substringBefore('?')
        when {
            route == "/" -> tab("home")
            Regex("^/@[A-Za-z0-9_.-]{1,40}/(followers|following|members)/?$").matches(route) -> route.drop(2).trimEnd('/').split('/').let { people(it[0], it[1]) }
            route.startsWith("/@") -> profile(route.drop(2).substringBefore('/'))
            Regex("^/(tweet|reply)/[0-9a-f]{24}/?$").matches(route) -> post(route.trimEnd('/'))
            route == "/explore" || route == "/search" -> {
                val q = (BuildConfig.BASE_URL + clean).toUri().getQueryParameter("q")
                if (q.isNullOrBlank()) tab("explore") else search(q)
            }
            route == "/notifications" -> tab("notifications")
            route.startsWith("/messages") -> {
                val parts = route.trim('/').split('/')
                if (parts.size == 3) conversation(parts[1], parts[2]) else tab("messages")
            }
            route == "/bookmarks" -> go("bookmarks")
            route == "/follow-requests" -> go("follow-requests")
            route.startsWith("/settings") -> go("settings")
            else -> return false
        }
        return true
    }

    /** A link in a post: Toka's own open here, the rest in the browser. */
    fun link(url: String) {
        val full = if (url.startsWith("http", ignoreCase = true)) url else "https://$url"
        val uri = full.toUri()
        if (uri.host == BuildConfig.BASE_URL.toUri().host && path((uri.encodedPath ?: "/") + (uri.encodedQuery?.let { "?$it" } ?: ""))) return
        web(full)
    }

    fun web(url: String) {
        runCatching { CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, url.toUri()) }
            .onFailure { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    fun share(path: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, BuildConfig.BASE_URL + path)
        context.startActivity(Intent.createChooser(send, null))
    }
}
