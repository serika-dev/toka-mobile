package dev.serika.toka.ui.screens

import dev.serika.toka.ui.audienceNote
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.delay
import dev.serika.toka.data.parseTime
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.serika.toka.data.ApiException
import dev.serika.toka.data.Post
import dev.serika.toka.data.ReplyResponse
import dev.serika.toka.data.TweetResponse
import dev.serika.toka.data.friendly
import dev.serika.toka.ui.Avatar
import dev.serika.toka.ui.C
import dev.serika.toka.ui.Empty
import dev.serika.toka.ui.Failed
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LoadAhead
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.Page
import dev.serika.toka.ui.PostDetail
import dev.serika.toka.ui.PostRow
import dev.serika.toka.ui.PostSkeletons
import dev.serika.toka.ui.Spinner
import dev.serika.toka.ui.T
import dev.serika.toka.ui.glass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** A post with what it answers above it and the replies below. Known posts show before anything loads. */
@Composable
fun ThreadScreen(kind: String, id: String) {
    val store = LocalStore.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val api = "/api/${if (kind == "reply") "replies" else "tweets"}/$id"
    val replies = remember(id) { store.list("$api/replies") }
    val post = store.posts[id]
    var above by remember(id) { mutableStateOf(emptyList<String>()) }
    var problem by remember(id) { mutableStateOf<String?>(null) }
    var missing by remember(id) { mutableStateOf(false) }
    var closed by remember(id) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val known = remember(id) { post != null }

    LaunchedEffect(id, attempt) {
        problem = null
        launch { replies.refresh() }
        try {
            if (kind == "reply") {
                val r = store.api.get<ReplyResponse>(api)
                store.put(r.thread + r.reply)
                above = r.thread.map { it.id }
            } else store.put(listOf(store.api.get<TweetResponse>(api).tweet))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ApiException && (e.status == 404 || e.status == 403)) { closed = e.code == "PRIVATE"; missing = true } else problem = e.friendly()
        }
    }

    // Replies by others show up as they're made.
    DisposableEffect(replies) {
        store.watchReplies(replies, true)
        onDispose { store.watchReplies(replies, false) }
    }

    // Someone just asked @serika something here: look for its answer until it's there.
    val waiting = store.config.assistant && post != null && asksSerika(post) && replies.ids.none { store.posts[it]?.user?.isAssistant == true }
    var gaveUp by remember(id) { mutableStateOf(false) }
    LaunchedEffect(waiting) {
        if (!waiting) return@LaunchedEffect
        repeat(24) {
            delay(2_500)
            replies.refresh()
        }
        gaveUp = true
    }

    val here = post != null && !missing
    Page(
        if (kind == "reply") "Thread" else "Post", onBack = nav::back,
        foot = if (!here) null else if (!post!!.canReply) ({
            Text(audienceNote(post), Modifier.fillMaxWidth().navigationBarsPadding().padding(24.dp, 16.dp), style = T.small, textAlign = TextAlign.Center)
        }) else ({
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(14.dp, 8.dp).heightIn(min = 54.dp).glass().clickable { nav.compose(replyTo = id) }.padding(horizontal = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                store.me?.let { Avatar(it.avatar, it.name, 36.dp) }
                Text("Reply to @${post!!.user.username}", Modifier.padding(start = if (store.me == null) 10.dp else 0.dp).weight(1f), style = T.body, color = C.muted, maxLines = 1)
            }
        }),
    ) { room ->
        when {
            // Gone from the server, or just deleted here.
            closed -> Empty(Icons.Lock, "This post is private", "Only people who follow this profile can see its posts.", Modifier.padding(room))
            missing || (post == null && known) -> Empty(Icons.Search, "This post isn’t available", "It may have been deleted, or it’s from someone you blocked.", Modifier.padding(room))
            post == null && problem != null -> Failed(problem!!, Modifier.padding(room)) { attempt++ }
            post == null -> Box(Modifier.padding(room)) { PostSkeletons(3) }
            else -> {
                val state = rememberLazyListState()
                // Open on the post itself, with what it answers just above.
                LaunchedEffect(above.size) { if (above.isNotEmpty() && state.firstVisibleItemIndex == 0) state.scrollToItem(above.size) }
                LoadAhead(state, replies)
                LazyColumn(Modifier.fillMaxSize(), state, room) {
                    items(above, key = { "above-$it" }) { PostRow(it, line = true, inThread = true) }
                    item(key = "post") { PostDetail(id) }
                    if (waiting && !gaveUp) item(key = "writing") { SerikaWriting() }
                    items(replies.ids, key = { it }, contentType = { "post" }) { PostRow(it, Modifier.animateItem(), inThread = true) }
                    item(key = "end") {
                        when {
                            replies.error != null -> Failed(replies.error!!) { scope.launch { replies.refresh() } }
                            replies.ids.isEmpty() && waiting && !gaveUp -> Unit
                            replies.ids.isEmpty() && replies.loaded -> Empty(Icons.Reply, "No replies yet", if (post.canReply) "Start the conversation." else null)
                            replies.refreshing && replies.ids.isEmpty() || replies.loadingMore -> Spinner()
                        }
                    }
                }
            }
        }
    }
}

private val ASKS = Regex("(^|[^\\w@])@serika(?!\\w)", RegexOption.IGNORE_CASE)

private fun asksSerika(p: Post) = !p.user.isAssistant && System.currentTimeMillis() - parseTime(p.createdAt) < 60_000 && (ASKS.containsMatchIn(p.content) || p.replyingTo?.isAssistant == true)

@Composable
private fun SerikaWriting() {
    val beat = rememberInfiniteTransition(label = "writing")
    Row(Modifier.fillMaxWidth().padding(16.dp, 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Avatar("/serika.png", "Serika", 42.dp)
        Text("Serika is writing", style = T.body, color = C.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (i in 0..2) {
                val up by beat.animateFloat(0.25f, 1f, infiniteRepeatable(tween(520, i * 140), RepeatMode.Reverse), label = "dot")
                Box(Modifier.graphicsLayer { alpha = up; translationY = -3.dp.toPx() * up }.size(6.dp).clip(CircleShape).background(C.accentBright))
            }
        }
    }
}
