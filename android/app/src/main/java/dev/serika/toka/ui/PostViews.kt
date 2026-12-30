package dev.serika.toka.ui

import dev.serika.toka.data.findVideo
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.Image
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.serika.toka.data.Media
import dev.serika.toka.data.PollData
import dev.serika.toka.data.Post
import dev.serika.toka.data.PublicUser
import dev.serika.toka.data.absolute
import dev.serika.toka.data.blurred
import dev.serika.toka.data.compact
import dev.serika.toka.data.friendly
import dev.serika.toka.data.fullTime
import dev.serika.toka.data.shortTime
import dev.serika.toka.data.timeLeft
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.launch

internal val CARD = RoundedCornerShape(20.dp)

/** One post in a list. Reads the shared store, so it's always current. */
@Composable
fun PostRow(id: String, modifier: Modifier = Modifier, repostedBy: PublicUser? = null, showPinned: Boolean = false, line: Boolean = false, inThread: Boolean = false) {
    val store = LocalStore.current
    val nav = LocalNav.current
    val post = store.posts[id] ?: return
    var menu by remember { mutableStateOf(false) }

    Column(
        modifier.fillMaxWidth().then(if (line) Modifier else Modifier.divider())
            .combinedClickable(onLongClick = { menu = true }, onClick = { nav.post(post.path) })
            .padding(start = 16.dp, end = 16.dp, top = 12.dp),
    ) {
        if (showPinned && post.pinned) {
            Row(Modifier.padding(start = 34.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.Pin, null, Modifier.size(14.dp), tint = C.muted)
                Text("Pinned", style = T.small.copy(fontWeight = T.name.fontWeight))
            }
        }
        if (repostedBy != null) {
            Row(Modifier.padding(start = 34.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.Repost, null, Modifier.size(14.dp), tint = C.muted)
                Text("${if (repostedBy.id == store.me?.id) "You" else repostedBy.name} reposted", style = T.small.copy(fontWeight = T.name.fontWeight))
            }
        }
        Row(
            Modifier.then(
                // The line that joins a post to the reply below it.
                if (line) Modifier.drawBehind { drawLine(C.lineStrong, Offset(21.dp.toPx(), 50.dp.toPx()), Offset(21.dp.toPx(), size.height), 2.dp.toPx()) } else Modifier,
            ),
        ) {
            Avatar(post.user.avatar, post.user.name, 42.dp, Modifier.tap { nav.profile(post.user.username) })
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Byline(post, Modifier.weight(1f))
                    Icon(Icons.More, "More", Modifier.size(34.dp).offset(x = 8.dp).clip(CircleShape).clickable { menu = true }.padding(8.dp), tint = C.muted)
                }
                if (post.isReply && post.replyingTo != null && !inThread) {
                    Text("Replying to @${post.replyingTo.username}", Modifier.padding(bottom = 2.dp), style = T.small)
                }
                PostBody(post)
                Actions(post)
            }
        }
    }
    if (menu) PostMenu(post) { menu = false }
}

/** Name, badge, handle and time on one line. The time always fits; the handle gives way first, then the name. */
@Composable
private fun Byline(post: Post, modifier: Modifier = Modifier) {
    val nav = LocalNav.current
    val user = post.user
    Layout({
        Text(post.user.name, style = T.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("@${post.user.username}", Modifier.padding(start = 6.dp), style = T.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(" · ${shortTime(post.createdAt)}${if (post.isEdited) " · edited" else ""}", style = T.small, maxLines = 1)
        if (user.isVerified || user.isAssistant || user.isBot || user.isPrivate || user.org != null) Row(Modifier.padding(start = 4.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            if (user.isVerified) VerifiedBadge(user.verifiedAs)
            if (user.isAssistant) AiChip()
            if (user.isBot) BotChip()
            if (user.isPrivate) PrivateMark()
            OrgBadge(user.org, onClick = user.org?.let { { nav.profile(it.username) } })
        }
    }, modifier) { m, c ->
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val time = m[2].measure(loose)
        val badge = m.getOrNull(3)?.measure(loose)
        val name = m[0].measure(loose.copy(maxWidth = (c.maxWidth - time.width - (badge?.width ?: 0)).coerceAtLeast(0)))
        val left = c.maxWidth - time.width - (badge?.width ?: 0) - name.width
        // A sliver of a handle says nothing.
        val handle = if (left > 44.dp.roundToPx()) m[1].measure(loose.copy(maxWidth = left)) else null
        val height = maxOf(name.height, time.height)
        layout(c.maxWidth, height) {
            var x = 0
            for (p in listOfNotNull(name, badge, handle, time)) {
                p.placeRelative(x, (height - p.height) / 2)
                x += p.width
            }
        }
    }
}

/** Text, pictures, poll and quoted post. */
@Composable
fun PostBody(post: Post, large: Boolean = false, nested: Boolean = false) {
    val bare = post.mediaFiles.isEmpty() && post.gifUrl == null
    val linked = remember(post.content, bare) { if (bare) linkedImages(post.content) else emptyList() }
    val text = remember(post.content, linked) { withoutLinks(post.content, linked).let { t -> if (bare && linked.isEmpty()) withoutVideoLink(t) else t } }
    if (text.isNotEmpty()) {
        RichText(text, Modifier.padding(top = if (large) 12.dp else 1.dp), post.customEmojis, if (large) T.large else T.body, maxLines = if (nested) 6 else Int.MAX_VALUE)
    }
    val video = remember(post.content, bare) { if (bare && linked.isEmpty()) findVideo(post.content) else null }
    when {
        post.mediaFiles.isNotEmpty() -> Hidden(post, post.mediaFiles.filterNot { it.isVideo }.map { it.url }) { MediaGrid(post.mediaFiles) }
        post.gifUrl != null -> Hidden(post, listOf(post.gifUrl)) { GifView(post.gifUrl) }
        linked.isNotEmpty() -> Hidden(post, linked) { if (linked.size == 1) GifView(linked[0], badge = linked[0].contains(".gif", true)) else MediaGrid(linked.map { Media(url = it, mimeType = "image/*") }) }
        video != null -> VideoCard(video, Modifier.padding(top = 10.dp))
    }
    if (large && post.mediaLost > 0) Text(
        if (post.mediaLost == 1) "A picture or video in this post no longer exists." else "The pictures and videos in this post no longer exist.",
        Modifier.padding(top = 10.dp).fillMaxWidth().border(1.dp, C.line, CARD).padding(14.dp), style = T.small,
    )
    if (!nested) {
        post.poll?.let { PollView(post.id, it) }
        val quote = post.quotedTweet
        if (quote != null) QuoteCard(quote) else if (post.quotedTweetUnavailable) {
            Text("This post is unavailable.", Modifier.padding(top = 10.dp).fillMaxWidth().border(1.dp, C.line, CARD).padding(14.dp), style = T.small)
        }
    }
}

@Composable
private fun Hidden(post: Post, pictures: List<String>, content: @Composable () -> Unit) {
    var shown by rememberSaveable(post.id) { mutableStateOf(!post.sensitive) }
    Box(Modifier.padding(top = 10.dp)) {
        // Only a blurred stand-in until it's asked for; the real one isn't even loaded.
        if (shown) content() else Box(Modifier.fillMaxWidth().height(220.dp).clip(CARD).background(C.raised).clickable { shown = true }) {
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(2.dp)) {
                for (url in pictures.take(4)) AsyncImage(blurred(url), null, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop)
            }
            Column(Modifier.fillMaxSize().background(C.bg.copy(alpha = 0.5f)), Arrangement.Center, Alignment.CenterHorizontally) {
                Icon(Icons.EyeOff, null, Modifier.size(24.dp), tint = C.text)
                Text("Sensitive (18+). Tap to show.", Modifier.padding(top = 8.dp), style = T.button)
            }
        }
    }
}

/** Shapes of pictures seen so far, so they have their real size at once the next time. */
private val shapes = LruCache<String, Float>(2_000)

/** A picture's shape. Unknown at first: it then eases to the real one, and what's below moves along with it. */
private class Shape(private val url: String, start: Float, private val limits: ClosedFloatingPointRange<Float>, private val scope: CoroutineScope) {
    private val at = Animatable(shapes[url] ?: start)
    val value get() = at.value

    fun learn(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val real = (width.toFloat() / height).coerceIn(limits)
        if (shapes.put(url, real) != real && abs(at.targetValue - real) > 0.01f) scope.launch { at.animateTo(real, tween(260)) }
    }
}

@Composable
private fun rememberShape(url: String, start: Float, limits: ClosedFloatingPointRange<Float>): Shape {
    val scope = rememberCoroutineScope()
    return remember(url) { Shape(url, start, limits, scope) }
}

@Composable
fun MediaGrid(items: List<Media>) {
    val shown = items.take(4)
    val spots = remember(items) { List(4) { Spot() } }
    val open = { i: Int ->
        val pictures = shown.filterNot { it.isVideo }
        FeedVideo.on = null
        Viewer.show(pictures.map { it.url }, pictures.indexOf(shown[i]), spots[i])
    }
    if (shown.size == 1) {
        val shape = rememberShape(shown[0].url, 1.33f, 0.5f..3f)
        Tile(shown[0], spots[0], Modifier.spot(spots[0]).fillMaxWidth().aspectRatio(shape.value).clip(CARD), shape::learn) { open(0) }
        return
    }
    Row(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(CARD), Arrangement.spacedBy(2.dp)) {
        val left = if (shown.size == 4) listOf(0, 2) else listOf(0)
        val right = when (shown.size) { 2 -> listOf(1); 3 -> listOf(1, 2); else -> listOf(1, 3) }
        for (column in listOf(left, right)) Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(2.dp)) {
            for (i in column) Tile(shown[i], spots[i], Modifier.spot(spots[i]).weight(1f).fillMaxWidth()) { open(i) }
        }
    }
}

@Composable
private fun Tile(item: Media, spot: Spot, modifier: Modifier, onSize: (Int, Int) -> Unit = { _, _ -> }, onClick: () -> Unit) {
    if (item.isVideo) InlineVideo(item, spot, modifier, onSize) else Box(modifier.background(C.raised).clickable(onClick = onClick), Alignment.Center) {
        AsyncImage(absolute(item.url), "Picture", Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { onSize(it.result.image.width, it.result.image.height) })
    }
}

/** A GIF: its still frame straight away, moving once it's loaded. */
@Composable
fun GifView(url: String, badge: Boolean = true) {
    val spot = remember { Spot() }
    val shape = rememberShape(url, 1.4f, 0.5f..3f)
    Box(Modifier.spot(spot).heightIn(max = 520.dp).aspectRatio(shape.value).clip(CARD).background(C.raised).clickable { Viewer.show(listOf(url), 0, spot) }) {
        GifMotion(url, "GIF", Modifier.fillMaxSize(), onSize = shape::learn)
        if (badge) Text("GIF", Modifier.align(Alignment.BottomStart).padding(10.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xB3000000)).padding(horizontal = 6.dp, vertical = 2.dp), style = T.small.copy(fontWeight = T.name.fontWeight, fontSize = T.small.fontSize * 0.85f), color = Color.White)
    }
}

@Composable
fun QuoteCard(post: Post, clickable: Boolean = true) {
    val nav = LocalNav.current
    Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(CARD).border(1.dp, C.line, CARD).then(if (clickable) Modifier.clickable { nav.post(post.path) } else Modifier).padding(12.dp)) {
        Row(Modifier.padding(bottom = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Avatar(post.user.avatar, post.user.name, 22.dp)
            Byline(post, Modifier.weight(1f))
        }
        PostBody(post, nested = true)
    }
}

@Composable
private fun PollView(id: String, poll: PollData) {
    val store = LocalStore.current
    val results = poll.userVote != null || poll.isExpired
    Column(Modifier.padding(top = 12.dp).animateContentSize(), Arrangement.spacedBy(8.dp)) {
        poll.options.forEachIndexed { i, option ->
            val votes = poll.voteCounts.getOrElse(i) { 0 }
            val share = if (poll.totalVotes > 0) votes.toFloat() / poll.totalVotes else 0f
            val lead = results && votes > 0 && votes == poll.voteCounts.max()
            val grown by animateFloatAsState(if (results) share else 0f, Move.page(), label = "share")
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, if (results) C.line else C.accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .drawBehind { if (results) drawRoundRect(if (lead) C.accentSoft else C.line, size = Size(size.width * grown, size.height), cornerRadius = CornerRadius(12.dp.toPx())) }
                    .clickable(enabled = !results, role = Role.Button) { store.vote(id, i) }.padding(horizontal = 14.dp, vertical = 11.dp),
                if (results) Arrangement.SpaceBetween else Arrangement.Center, Alignment.CenterVertically,
            ) {
                Text(option + if (poll.userVote == i) "  ✓" else "", style = if (lead) T.name else T.body, color = if (results) C.text else C.accentBright)
                if (results) Text("${(share * 100).toInt()}%", style = T.small)
            }
        }
        Text("${poll.totalVotes} ${if (poll.totalVotes == 1) "vote" else "votes"} · ${if (poll.isExpired) "final results" else timeLeft(poll.endsAt)}", style = T.small)
    }
}

/* ---------------------------------------------------------------- actions */

@Composable
fun Actions(post: Post, large: Boolean = false) {
    val store = LocalStore.current
    val nav = LocalNav.current
    var repost by remember { mutableStateOf(false) }
    val open = !post.user.isPrivate || post.user.id == store.me?.id
    // Taking a repost back always works.
    val mayShare = open || post.isRetweeted
    Row(Modifier.fillMaxWidth().offset(x = (-9).dp).padding(top = if (large) 4.dp else 3.dp, bottom = 4.dp), Arrangement.spacedBy(if (large) 14.dp else 8.dp), Alignment.CenterVertically) {
        Action(if (post.isLiked) Icons.HeartFilled else Icons.Heart, if (post.isLiked) "Unlike" else "Like", if (large) 0 else post.likesCount, post.isLiked, C.like, pop = true) { store.like(post.id) }
        Action(Icons.Reply, "Reply", if (large) 0 else post.repliesCount, dim = !post.canReply) { if (post.canReply) nav.compose(replyTo = post.id) else store.say(audienceNote(post)) }
        Action(Icons.Repost, "Repost", if (large) 0 else post.retweetsCount, post.isRetweeted, C.repost, dim = !mayShare) { if (!mayShare) store.say("Posts from a private profile can’t be reposted") else if (store.mayAct()) repost = true }
        Spacer(Modifier.weight(1f))
        Action(if (post.isBookmarked) Icons.BookmarkFilled else Icons.Bookmark, "Bookmark", 0, post.isBookmarked, C.accentBright, pop = true) { store.bookmark(post.id) }
        Action(Icons.Share, "Share", 0) { nav.share(post.path) }
    }
    if (repost) {
        val items = buildList {
            add(MenuItem(if (post.isRetweeted) "Undo repost" else "Repost", Icons.Repost) { store.repost(post.id) })
            if (!post.isReply && open) add(MenuItem("Quote", Icons.Quote) { nav.compose(quote = post.id) })
        }
        MenuSheet(items) { repost = false }
    }
}

@Composable
private fun RowScope.Action(icon: ImageVector, label: String, count: Int, active: Boolean = false, tone: Color = C.muted, pop: Boolean = false, dim: Boolean = false, onClick: () -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val scale = remember { Animatable(1f) }
    val burst = remember { Animatable(1f) }
    var used by remember { mutableStateOf(false) }
    val touch = remember { MutableInteractionSource() }
    Row(
        Modifier.press(touch, 0.86f).then(if (dim) Modifier.graphicsLayer { alpha = 0.42f } else Modifier).height(38.dp).clickable(touch, null, role = Role.Button, onClickLabel = label) {
            used = true
            if (pop) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (!active) scope.launch {
                    burst.snapTo(0f)
                    burst.animateTo(1f, tween(560, easing = LinearOutSlowInEasing))
                }
                scope.launch {
                    scale.snapTo(0.6f)
                    scale.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
                }
            }
            onClick()
        }.padding(horizontal = 9.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        val tint by animateColorAsState(if (active) tone else C.muted, tween(180), label = "tint")
        Icon(icon, label, Modifier.size(19.dp).drawBehind { sparks(burst.value, tone) }.graphicsLayer { scaleX = scale.value; scaleY = scale.value }, tint = tint)
        // Numbers roll once you've touched them; until then a plain text is cheaper in a long list.
        if (used) AnimatedContent(count, transitionSpec = {
            val up = if (targetState > initialState) 1 else -1
            (slideInVertically { it * up } + fadeIn() togetherWith slideOutVertically { -it * up } + fadeOut()).using(SizeTransform(clip = false))
        }, label = "count") { if (it > 0) Text(compact(it), style = T.small, color = tint) } else if (count > 0) Text(compact(count), style = T.small, color = tint)
    }
}

/** A ring and a few dots flying out as something is liked. */
private fun DrawScope.sparks(t: Float, tone: Color) {
    if (t >= 1f) return
    val fade = 1f - t
    drawCircle(tone, size.minDimension * (0.35f + 0.75f * t), alpha = 0.5f * fade, style = Stroke(3.dp.toPx() * fade))
    for (i in 0 until 8) {
        val a = (i * 45f + 14f) * PI.toFloat() / 180f
        val far = size.minDimension * (0.5f + (if (i % 2 == 0) 0.85f else 0.6f) * t)
        drawCircle(if (i % 2 == 0) tone else C.accentBright, 2.2.dp.toPx() * fade, center + Offset(cos(a) * far, sin(a) * far))
    }
}

/** The big version at the top of its own page. */
@Composable
fun PostDetail(id: String) {
    val store = LocalStore.current
    val nav = LocalNav.current
    val post = store.posts[id] ?: return
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(post.user.avatar, post.user.name, 46.dp, Modifier.tap { nav.profile(post.user.username) })
            Column(Modifier.weight(1f).padding(start = 12.dp).tap { nav.profile(post.user.username) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(post.user.name, style = T.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (post.user.isVerified) VerifiedBadge(post.user.verifiedAs, Modifier.padding(start = 4.dp), 18.dp)
                    if (post.user.isAssistant) AiChip(Modifier.padding(start = 5.dp))
                    if (post.user.isBot) BotChip(Modifier.padding(start = 5.dp))
                    if (post.user.isPrivate) PrivateMark(Modifier.padding(start = 5.dp), 15.dp)
                    OrgBadge(post.user.org, Modifier.padding(start = 5.dp), 18.dp, post.user.org?.let { { nav.profile(it.username) } })
                }
                Text("@${post.user.username}", style = T.small)
            }
            IconBtn(Icons.More, "More", Modifier.offset(x = 10.dp), C.muted) { menu = true }
        }
        PostBody(post, large = true)
        Text(fullTime(post.createdAt) + if (post.isEdited) " · edited" else "", Modifier.padding(vertical = 14.dp), style = T.small)
        val counts = listOf(post.retweetsCount to "repost", post.quotesCount to "quote", post.likesCount to "like").filter { it.first > 0 }
        if (counts.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
            Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(18.dp)) {
                for ((n, word) in counts) Row {
                    Text(compact(n), style = T.name)
                    Text(" $word${if (n == 1) "" else "s"}", style = T.body, color = C.muted)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
        Actions(post, large = true)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
    if (menu) PostMenu(post) { menu = false }
}

@Composable
fun PostMenu(post: Post, onDismiss: () -> Unit) {
    val store = LocalStore.current
    val nav = LocalNav.current
    var ask by remember { mutableStateOf<String?>(null) }
    val mine = store.me?.id == post.user.id
    val who = post.user.username
    fun run(block: suspend () -> Unit) {
        store.scope.launch { runCatching { block() }.onFailure { store.say(it.friendly()) } }
    }
    when (ask) {
        "delete" -> Confirm("Delete post?", "It and the replies under it are gone for good.", "Delete", onDismiss) { run { store.delete(post.id) } }
        "block" -> Confirm("Block @$who?", "They can’t message you and you won’t see their posts. Blocks are shared with SerikaCord.", "Block", onDismiss) { run { store.relate(who, "block", true) } }
        "report" -> ReportSheet(post.kind, post.id, onDismiss)
        "audience" -> AudienceSheet(post.replyAudience ?: "everyone", post.user.isPrivate, "Replies that are already there stay. People you mention in the post can always reply.", onDismiss) { store.audience(post.id, it) }
        else -> MenuSheet(
            buildList {
                add(MenuItem("Share", Icons.Share) { nav.share(post.path) })
                if (mine) {
                    if (!post.isReply) add(MenuItem(if (post.pinned) "Unpin from your profile" else "Pin to your profile", Icons.Pin) { store.pin(post.id) })
                    if (!post.isReply) add(MenuItem("Change who can reply", Icons.Reply, keep = true) { ask = "audience" })
                    add(MenuItem("Edit", Icons.Pencil) { nav.go("compose?reply=&quote=&edit=${post.id}") })
                    add(MenuItem("Delete", Icons.Trash, danger = true, keep = true) { ask = "delete" })
                } else if (store.signedIn) {
                    add(MenuItem("Mute @$who", Icons.Mute) { run { store.relate(who, "mute", true) } })
                    add(MenuItem(if (post.isReply) "Report reply" else "Report post", Icons.Flag, keep = true) { ask = "report" })
                    add(MenuItem("Block @$who", Icons.Block, danger = true, keep = true) { ask = "block" })
                }
            },
            onDismiss,
        )
    }
}

private val REASONS = listOf(
    "spam" to "Spam", "harassment" to "Harassment", "hate_speech" to "Hateful content", "violence" to "Violence",
    "adult_content" to "Unmarked adult content", "child_safety" to "Child safety", "misinformation" to "Misinformation", "other" to "Something else",
)

/** Report a post (`tweet`), a `reply`, a `user` by name, or a `message` with who wrote it and what it says. */
@Composable
fun ReportSheet(kind: String, id: String, onDismiss: () -> Unit, username: String? = null, excerpt: String? = null) {
    val store = LocalStore.current
    val what = when (kind) { "user" -> "account"; "tweet" -> "post"; else -> kind }
    Sheet(onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 14.dp)) {
            Text("What’s wrong with this $what?", Modifier.padding(horizontal = 24.dp), style = T.title)
            Text("Our moderators look at every report. Nobody sees that it was you.", Modifier.padding(24.dp, 6.dp, 24.dp, 10.dp), style = T.small)
            for ((reason, label) in REASONS) Text(
                label,
                Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(16.dp)).clickable {
                    onDismiss()
                    store.scope.launch { runCatching { store.report(kind, id, reason, username, excerpt) }.onFailure { store.say(it.friendly()) } }
                }.padding(horizontal = 16.dp, vertical = 12.dp),
                style = T.body,
            )
        }
    }
}

/** Who can reply, as a choice. A private profile's "everyone" is its followers. */
fun audienceName(who: String, isPrivate: Boolean) = when (who) { "following" -> "People you follow"; "mentioned" -> "Only people you mention"; else -> if (isPrivate) "All your followers" else "Everyone" }

/** Under a post not everyone can answer. A reply follows the post on top, which may be somebody else's. */
fun audienceNote(post: Post): String {
    val who = if (post.isReply) "the author of the first post" else "@${post.user.username}"
    return if (post.replyAudience == "mentioned") "Only people $who mentioned can reply" else "Only people $who follows or mentioned can reply"
}

@Composable
fun AudienceSheet(now: String, isPrivate: Boolean, note: String = "People you mention in the post can always reply.", onDismiss: () -> Unit, onPick: (String) -> Unit) = Sheet(onDismiss) {
    Column(Modifier.navigationBarsPadding().padding(bottom = 14.dp)) {
        Text("Who can reply?", Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp), style = T.title)
        for (who in listOf("everyone", "following", "mentioned")) Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.RadioButton) { onDismiss(); if (who != now) onPick(who) }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(audienceName(who, isPrivate), Modifier.weight(1f), style = T.name)
            if (who == now) Icon(Icons.Check, "Chosen", Modifier.size(20.dp), tint = C.accentBright)
        }
        Text(note, Modifier.padding(24.dp, 8.dp, 24.dp, 0.dp), style = T.small)
    }
}
