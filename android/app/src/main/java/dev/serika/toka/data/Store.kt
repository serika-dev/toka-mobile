package dev.serika.toka.data

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.File
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

/** Small JSON files for what should be on screen before the network answers. */
class DiskCache(context: Context) {
    val dir = File(context.filesDir, "cache-v1").apply { mkdirs() }

    inline fun <reified T> read(name: String): T? = runCatching { json.decodeFromString<T>(File(dir, name).readText()) }.getOrNull()

    inline fun <reified T> write(name: String, value: T) {
        runCatching {
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(json.encodeToString(value))
            tmp.renameTo(File(dir, name))
        }
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }
}

/**
 * A cursor-paged list of posts. It holds ids only: the posts live in
 * [Store.posts], so a like in one place shows everywhere at once. Lists outlive
 * their screens, which is why going back or switching tabs is instant.
 */
@Stable
class PostList(private val store: Store, val url: String, private val file: String? = null, private val newsUrl: String? = null) {
    /** Somebody's own posts: the pinned one is on top, and says so. */
    val pins = url.startsWith("/api/users/") && url.endsWith("/tweets")
    var ids by mutableStateOf<List<String>>(emptyList())
        private set
    var refreshing by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Whether the server has answered at least once (until then an empty list means "loading"). */
    var loaded by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    private var cursor: String? = null
    private var refreshedAt = 0L
    private var asOf: Long? = null

    /** New posts waiting above the list; [showNewer] puts them in, so nothing moves while you read. */
    var newer by mutableStateOf<List<String>>(emptyList())
        private set

    /** Goes up when there may be something new. Whoever shows the list then calls [look]. */
    var nudges by mutableIntStateOf(0)
        private set
    private var looked = 0

    fun nudge() {
        nudges++
    }

    val retweetedBy = mutableStateMapOf<String, PublicUser>()

    fun restore() {
        val name = file ?: return
        if (ids.isNotEmpty()) return
        val page = store.disk.read<PostPage>(name) ?: return
        show(page.items)
        cursor = page.nextCursor
        asOf = page.asOf
    }

    private fun show(items: List<Post>) {
        store.put(items)
        items.forEach { p -> p.retweetedBy?.let { retweetedBy[p.id] = it } }
        ids = items.map { it.id }.distinct()
        newer = emptyList()
    }

    private fun page(from: String?, at: String = url) = at + (if ('?' in at) "&" else "?") + "limit=20" + (from?.let { "&cursor=${enc(it)}" } ?: "")

    suspend fun refresh() {
        if (refreshing) return
        refreshing = true
        error = null
        try {
            looked = nudges
            val page = store.api.get<PostPage>(page(null))
            show(page.items)
            cursor = page.nextCursor
            asOf = page.asOf
            ended = page.nextCursor == null
            loaded = true
            refreshedAt = System.currentTimeMillis()
            file?.let { name -> withContext(Dispatchers.IO) { store.disk.write(name, page) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly("Could not load posts")
        } finally {
            refreshing = false
        }
        // A page can come back empty (its posts were deleted) with more behind it.
        if (ids.isEmpty() && !ended && error == null) more()
    }

    /** Look for new posts, without touching what's on screen. */
    suspend fun look() {
        if (looked == nudges || !loaded || refreshing) return
        val at = nudges
        if (ids.isEmpty()) return refresh()
        try {
            val top = store.api.get<PostPage>(page(null, newsUrl ?: url)).items
            looked = at
            if (refreshing) return
            store.put(top)
            val found = news(top, ids.toHashSet(), newsUrl != null, asOf)
            newer = found.map { it.id }
            // Sent from your other device: no need to announce that.
            if (found.all { it.user.id == store.me?.id }) showNewer()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // It stays as it was.
        }
    }

    /** Put the new posts on top. After a long time away that would leave a gap, so then the list starts over. */
    suspend fun showNewer() {
        if (newer.size >= 15) return refresh()
        ids = newer + ids.filter { it !in newer }
        newer = emptyList()
    }

    suspend fun refreshIfStale(maxAgeMs: Long = 60_000) {
        if (System.currentTimeMillis() - refreshedAt > maxAgeMs) refresh()
    }

    suspend fun more() {
        val from = cursor ?: return
        if (loadingMore || refreshing || ended) return
        loadingMore = true
        error = null
        var again = false
        try {
            val page = store.api.get<PostPage>(page(from))
            store.put(page.items)
            page.items.forEach { p -> p.retweetedBy?.let { retweetedBy[p.id] = it } }
            val known = ids.toHashSet()
            val fresh = page.items.map { it.id }.filter { known.add(it) }
            ids = ids + fresh
            cursor = page.nextCursor
            ended = page.nextCursor == null
            again = fresh.isEmpty() && !ended
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly("Could not load more")
        } finally {
            loadingMore = false
        }
        if (again) more()
    }

    fun prepend(id: String) {
        ids = listOf(id) + ids.filter { it != id }
    }

    fun append(id: String) {
        ids = ids.filter { it != id } + id
    }

    fun remove(matches: (String) -> Boolean) {
        if (newer.any(matches)) newer = newer.filterNot(matches)
        if (ids.any(matches)) ids = ids.filterNot(matches)
    }
}

/** Everything the app knows, for as long as it's running. */
@Stable
class Store(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val api = Api(context)
    val disk = DiskCache(context)
    /** Encrypted chats. */
    val e2ee = E2ee(this)

    val posts = mutableStateMapOf<String, Post>()
    val profiles = mutableStateMapOf<String, Profile>()

    var me by mutableStateOf<Profile?>(null)
        private set
    var signedIn by mutableStateOf(api.cookies.signedIn)
        private set
    private val prefs = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    /** Looking around without an account. */
    var guest by mutableStateOf(prefs.getBoolean("guest", false))
        private set

    /** Show the sign-in screen, because a guest tried something that needs an account. */
    var asking by mutableStateOf(false)

    var unreadNotifications by mutableIntStateOf(0)
    var unreadMessages by mutableIntStateOf(0)
    var config by mutableStateOf(ServerConfig())
        private set
    var emojiGroups by mutableStateOf<List<EmojiGroup>?>(null)
        private set

    /** Short messages for the snackbar. */
    val notices = MutableSharedFlow<String>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Runs before the session ends, while calls still work (forgets this phone for push). */
    var beforeSignOut: suspend () -> Unit = {}

    val ads = Ads(this)
    val gifs = Gifs(this)

    private val lists = HashMap<String, PostList>()

    /** Everybody's posts, newest first. */
    val latest = list("/api/tweets?feed=latest")
    /** In an order of its own (the server's for-you.ts), so its news comes from [latest]. */
    val forYou = list("/api/tweets?feed=all", "feed-all.json", latest.url)
    val following = list("/api/tweets?feed=following", "feed-following.json")
    val feeds = listOf(forYou, following, latest)
    val live = LiveToka(this)

    fun list(url: String, file: String? = null, newsUrl: String? = null): PostList = lists.getOrPut(url) { PostList(this, url, file, newsUrl) }

    init {
        api.onSignedOut = { scope.launch { signedOut() } }
    }

    fun lookAround(on: Boolean = true) {
        guest = on
        asking = false
        prefs.edit { putBoolean("guest", on) }
    }

    /** True when signed in; otherwise it offers to. */
    fun mayAct(): Boolean {
        if (!signedIn) asking = true
        return signedIn
    }

    /** Writing needs the terms accepted once (Google Play asks for it before the first post). False: the question is on screen. */
    fun mayWrite(then: () -> Unit) {
        if (!mayAct()) return
        if (me?.termsAccepted == false) terms = then else then()
    }

    /** What to go on with once the terms are accepted. */
    var terms by mutableStateOf<(() -> Unit)?>(null)

    fun acceptTerms() {
        val next = terms
        terms = null
        me = me?.copy(termsAccepted = true)
        scope.launch { runCatching { api.post("/api/profile/terms") }.onFailure { me = me?.copy(termsAccepted = false) } }
        next?.invoke()
    }

    /** Your own place in an organisation: `accept`, `decline` or `leave`. */
    suspend fun membership(org: String, action: String) {
        val now = api.send<ProfileResponse>("POST", "/api/users/${enc(org)}/membership", "action" to action).user
        profiles[now.username.lowercase()] = now
        if (action != "decline") loadMe()
    }

    /** One of your choices about who sees and answers what. */
    suspend fun privacy(field: String, value: Any, change: (Profile) -> Profile) {
        val before = me ?: return
        updateMe(change(before))
        try {
            api.send<kotlinx.serialization.json.JsonElement>("PUT", "/api/profile/privacy", field to value)
        } catch (e: Exception) {
            updateMe(before)
            throw e
        }
    }

    /** Someone who follows you doesn't any more. They aren't told. */
    suspend fun removeFollower(username: String) {
        api.call("DELETE", "/api/users/${enc(username)}/follower", null)
        val key = username.lowercase()
        profiles[key]?.let { profiles[key] = it.copy(followsYou = false, followingCount = (it.followingCount - 1).coerceAtLeast(0)) }
        me?.let { updateMe(it.copy(followersCount = (it.followersCount - 1).coerceAtLeast(0))) }
    }

    /** Who can reply to a post that's already there. */
    fun audience(id: String, who: String) {
        val before = posts[id]?.replyAudience
        optimistic(id, { it.copy(replyAudience = who.takeIf { w -> w != "everyone" }) }, { it.copy(replyAudience = before) }) {
            api.send<kotlinx.serialization.json.JsonElement>("PUT", "/api/tweets/$id/audience", "replyAudience" to who)
            say("Changed who can reply")
        }
    }

    /** The question about new terms stays until the server knows the answer. */
    suspend fun confirmLegal(update: LegalUpdate) {
        try {
            api.post("/api/profile/terms", "version" to update.version)
        } catch (e: Exception) {
            // Changed again in the meantime: show the newest.
            if ((e as? ApiException)?.code == "LEGAL_CHANGED") loadMe()
            throw e
        }
        me = me?.copy(legalUpdate = null, termsAccepted = true)
        me?.let { withContext(Dispatchers.IO) { disk.write("me.json", it) } }
    }

    /** Erase the Toka profile and everything in it; this phone is signed out with it. */
    suspend fun deleteProfile(username: String) {
        runCatching { beforeSignOut() }
        e2ee.revoke()
        api.call("DELETE", "/api/profile", api.jsonBody("confirm" to username))
        signedOut()
    }

    suspend fun report(kind: String, id: String, reason: String, username: String? = null, excerpt: String? = null) {
        api.post("/api/report", "kind" to kind, "id" to id, "reason" to reason, "username" to username, "excerpt" to excerpt)
        say("Report sent. Thank you.")
    }

    fun say(message: String) {
        notices.tryEmit(message)
    }

    fun put(items: List<Post>) {
        for (p in items) if (posts[p.id] != p) posts[p.id] = p
    }

    /** What was on screen last time; quick enough to do before the first frame. */
    fun restore() {
        if (!signedIn && !guest) return
        if (signedIn) me = disk.read("me.json")
        forYou.restore()
    }

    suspend fun loadMe() {
        if (!signedIn) return
        runCatching { api.get<ProfileResponse>("/api/profile").user }.onSuccess {
            me = it
            profiles[it.username.lowercase()] = it
            withContext(Dispatchers.IO) { disk.write("me.json", it) }
        }
    }

    suspend fun loadConfig() {
        runCatching { api.get<ServerConfig>("/api/config") }.onSuccess { config = it }
    }

    suspend fun loadUnread() {
        if (!signedIn) return
        runCatching { api.get<NotificationPage>("/api/notifications?countOnly=1").unreadCount }.onSuccess { unreadNotifications = it }
        runCatching { api.get<UnreadCount>("/api/messages/unread").count }.onSuccess { unreadMessages = it }
    }

    /** The emojis in whatever is being written. */
    val drafts = EmojiDrafts()
    private var loadingEmojis = false

    /** Have the emojis ready, without waiting for them. */
    fun scopeEmojis() {
        if (emojiGroups != null || loadingEmojis || !signedIn) return
        loadingEmojis = true
        scope.launch { loadEmojis(); loadingEmojis = false }
    }

    suspend fun loadEmojis() {
        if (emojiGroups != null) return
        runCatching { api.get<EmojiGroups>("/api/emojis").groups }.onSuccess { drafts.learn(it); emojiGroups = it }
    }

    suspend fun signIn(email: String, password: String, code: String?) {
        api.post("/api/auth/login", "email" to email.trim(), "password" to password, "twoFactorCode" to code?.takeIf { it.isNotBlank() })
        signedIn = true
        lookAround(false)
        scope.launch { forYou.refresh() }
        loadMe()
    }

    suspend fun signOut() {
        runCatching { beforeSignOut() }
        e2ee.revoke()
        runCatching { api.post("/api/auth/logout") }
        signedOut()
    }

    private fun signedOut() {
        api.cookies.clear()
        disk.clear()
        e2ee.forget()
        posts.clear()
        profiles.clear()
        lists.values.forEach { l -> l.remove { true } }
        lists.keys.retainAll(feeds.map { it.url }.toSet())
        me = null
        emojiGroups = null
        unreadNotifications = 0
        unreadMessages = 0
        signedIn = false
    }

    fun updateMe(profile: Profile) {
        me = profile
        profiles[profile.username.lowercase()] = profile
    }

    /* --------------------------------------------------- things people do */

    private inline fun edit(id: String, change: (Post) -> Post) {
        posts[id]?.let { posts[id] = change(it) }
    }

    /** Show the change now, tell the server after, and undo it if that fails. */
    private fun optimistic(id: String, change: (Post) -> Post, undo: (Post) -> Post, request: suspend (Post) -> Unit) {
        val post = posts[id] ?: return
        edit(id, change)
        scope.launch {
            try {
                request(post)
            } catch (e: Exception) {
                edit(id, undo)
                say(e.friendly())
            }
        }
    }

    fun like(id: String) {
        if (!mayAct()) return
        val on = !(posts[id] ?: return).isLiked
        val set = { active: Boolean -> { p: Post -> if (p.isLiked == active) p else p.copy(isLiked = active, likesCount = (p.likesCount + if (active) 1 else -1).coerceAtLeast(0)) } }
        optimistic(id, set(on), set(!on)) { api.post("${it.api}/like", "active" to on) }
    }

    fun repost(id: String) {
        if (!mayAct()) return
        val on = !(posts[id] ?: return).isRetweeted
        val set = { active: Boolean -> { p: Post -> if (p.isRetweeted == active) p else p.copy(isRetweeted = active, retweetsCount = (p.retweetsCount + if (active) 1 else -1).coerceAtLeast(0)) } }
        optimistic(id, set(on), set(!on)) { api.post("${it.api}/retweet", "active" to on) }
    }

    fun bookmark(id: String) {
        if (!mayAct()) return
        val on = !(posts[id] ?: return).isBookmarked
        optimistic(id, { it.copy(isBookmarked = on) }, { it.copy(isBookmarked = !on) }) {
            api.post("/api/bookmarks", "tweetId" to id, "active" to on)
            say(if (on) "Added to bookmarks" else "Removed from bookmarks")
        }
    }

    /** Keep one of your posts on top of your profile, in the place of the one before, or stop that. */
    fun pin(id: String) {
        val on = !(posts[id] ?: return).pinned
        val before = posts.values.filter { it.pinned && it.user.id == me?.id }.map { it.id }
        fun set(only: List<String>) = posts.values.filter { it.user.id == me?.id && it.pinned != (it.id in only) }.map { it.id }.forEach { p -> edit(p) { it.copy(pinned = p in only) } }
        set(if (on) listOf(id) else before - id)
        scope.launch {
            try {
                api.post("/api/tweets/$id/pin", "active" to on)
                say(if (on) "Pinned to your profile" else "Unpinned")
                me?.let { lists["/api/users/${enc(it.username)}/tweets"]?.refresh() }
            } catch (e: Exception) {
                set(before)
                say(e.friendly())
            }
        }
    }

    fun vote(id: String, option: Int) {
        if (!mayAct()) return
        val before = posts[id]?.poll ?: return
        val voted = before.copy(userVote = option, totalVotes = before.totalVotes + 1, voteCounts = before.voteCounts.mapIndexed { i, n -> if (i == option) n + 1 else n })
        optimistic(id, { it.copy(poll = voted) }, { it.copy(poll = before) }) { api.post("${it.api}/vote", "optionIndex" to option) }
    }

    fun follow(username: String, on: Boolean) {
        if (!mayAct()) return
        val key = username.lowercase()
        val before = profiles[key]
        // A private profile is asked first.
        val asks = on && before?.isPrivate == true && !before.isFollowing
        fun set(active: Boolean, asked: Boolean) = profiles[key]?.let {
            profiles[key] = it.copy(isFollowing = active, requested = asked, followersCount = (it.followersCount + (if (active) 1 else 0) - (if (it.isFollowing) 1 else 0)).coerceAtLeast(0))
        }
        set(on && !asks, asks)
        scope.launch {
            try {
                val now = api.send<Followed>("POST", "/api/users/${enc(username)}/follow", "active" to on)
                set(now.isFollowing, now.requested)
                if (now.requested) say("Asked to follow @$username")
                if (before?.isPrivate == true && before.isFollowing && !now.isFollowing) left(username)
            } catch (e: Exception) {
                set(before?.isFollowing ?: !on, before?.requested ?: false)
                say(e.friendly())
            }
        }
    }

    /** Everything on somebody's profile, once more. */
    suspend fun reopen(username: String) = lists.values.filter { it.url.startsWith("/api/users/${enc(username)}/") }.forEach { it.refresh() }

    /** No longer following a private profile: its posts go. */
    private suspend fun left(username: String) {
        val theirs = posts.values.filter { it.user.username.equals(username, true) }.mapTo(HashSet()) { it.id }
        lists.values.forEach { l -> l.remove { it in theirs } }
        runCatching { api.get<ProfileResponse>("/api/users/${enc(username)}").user }.onSuccess { profiles[username.lowercase()] = it }
    }

    suspend fun delete(id: String) {
        val post = posts[id] ?: return
        api.call("DELETE", "${post.api}/delete", null)
        gone(id)
        say("Post deleted")
    }

    /** Take a post, and what was under it, off every list. */
    fun gone(id: String) {
        lists.values.forEach { l -> l.remove { it == id } }
        posts.remove(id)
    }

    /* ------------------------------------------------ what others do (Live.kt) */

    /** New totals for a post, from the server. */
    fun counted(id: String, likes: Int?, retweets: Int?, replies: Int?) =
        edit(id) { it.copy(likesCount = likes ?: it.likesCount, retweetsCount = retweets ?: it.retweetsCount, repliesCount = replies ?: it.repliesCount) }

    /** Read one post again. False when it can't be seen (any more). */
    suspend fun fetch(id: String, reply: Boolean): Boolean = try {
        put(listOf(if (reply) api.get<ReplyResponse>("/api/replies/$id").reply else api.get<TweetResponse>("/api/tweets/$id").tweet))
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** Replies on screen right now, by address. */
    private val openThreads = HashMap<String, Int>()

    fun watchReplies(list: PostList, on: Boolean) {
        val n = (openThreads[list.url] ?: 0) + if (on) 1 else -1
        if (n > 0) openThreads[list.url] = n else openThreads.remove(list.url)
    }

    /** Somebody replied: show it if that's the conversation being read. */
    fun replied(id: String, tweetId: String, parentId: String?) {
        val url = if (parentId != null) "/api/replies/$parentId/replies" else "/api/tweets/$tweetId/replies"
        if (url !in openThreads) return
        scope.launch { if (fetch(id, reply = true)) lists[url]?.append(id) }
    }

    /** Goes up with every new notification, for the list of them. */
    var notifications by mutableIntStateOf(0)
        private set

    fun notified() {
        notifications++
        // How many ask to follow comes with it.
        scope.launch { loadUnread(); if (me?.isPrivate == true) loadMe() }
    }

    /** Block or mute: their posts leave the feeds straight away. */
    suspend fun relate(username: String, kind: String, on: Boolean) {
        api.call(if (on) "POST" else "DELETE", "/api/users/${enc(username)}/$kind", if (on) api.jsonBody() else null)
        val key = username.lowercase()
        profiles[key]?.let { profiles[key] = if (kind == "block") it.copy(isBlocked = on, isFollowing = it.isFollowing && !on) else it.copy(isMuted = on) }
        if (on) {
            val theirs = posts.values.filter { it.user.username.equals(username, true) }.mapTo(HashSet()) { it.id }
            (if (kind == "block") lists.values else feeds).forEach { l -> l.remove { it in theirs } }
        }
        say(if (kind == "block") if (on) "Blocked @$username" else "Unblocked @$username" else if (on) "Muted @$username" else "Unmuted @$username")
    }

    /** A post the viewer just sent: put it where they'd look for it. */
    fun created(post: Post) {
        posts[post.id] = post
        if (!post.isReply) {
            forYou.prepend(post.id)
            following.prepend(post.id)
            latest.prepend(post.id)
            me?.let { lists["/api/users/${enc(it.username)}/tweets"]?.prepend(post.id) }
            return
        }
        val parent = post.parentId ?: post.tweetId ?: return
        // The server sends the new total itself; adding one as well would count it twice.
        if (!live.on) edit(parent) { it.copy(repliesCount = it.repliesCount + 1) }
        lists["/api/${if (post.parentId != null) "replies" else "tweets"}/$parent/replies"]?.append(post.id)
    }
}
