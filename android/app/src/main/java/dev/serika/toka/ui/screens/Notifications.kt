package dev.serika.toka.ui.screens

import dev.serika.toka.ui.TitledPage
import dev.serika.toka.ui.EmojiLine
import dev.serika.toka.ui.BigTitle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.serika.toka.data.Notification
import dev.serika.toka.data.NotificationPage
import dev.serika.toka.data.enc
import dev.serika.toka.data.friendly
import dev.serika.toka.data.shortTime
import dev.serika.toka.push.Notifier
import dev.serika.toka.ui.Avatar
import dev.serika.toka.ui.C
import dev.serika.toka.ui.Empty
import dev.serika.toka.ui.Failed
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.PostSkeletons
import dev.serika.toka.ui.Refreshable
import dev.serika.toka.ui.Reselect
import dev.serika.toka.ui.Spinner
import dev.serika.toka.ui.T
import dev.serika.toka.ui.TAB_ROOM
import dev.serika.toka.ui.divider
import dev.serika.toka.ui.tap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Look(val icon: ImageVector, val tone: Color, val verb: String)

private val LOOKS = mapOf(
    "like" to Look(Icons.HeartFilled, C.like, "liked your post"),
    "retweet" to Look(Icons.Repost, C.repost, "reposted your post"),
    "quote" to Look(Icons.Quote, C.repost, "quoted your post"),
    "reply" to Look(Icons.Reply, C.accentBright, "replied to you"),
    "mention" to Look(Icons.AtSign, C.accentBright, "mentioned you"),
    "follow" to Look(Icons.UserPlus, C.accentBright, "followed you"),
    "follow_request" to Look(Icons.UserPlus, C.accentBright, "wants to follow you"),
    "follow_accept" to Look(Icons.Check, C.accentBright, "accepted your follow request"),
    "org_invite" to Look(Icons.Users, C.accentBright, "invited you to be part of them"),
)

private var memory: List<Notification>? = null

@Composable
fun NotificationsScreen(active: Boolean) {
    val store = LocalStore.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val state = rememberLazyListState()
    var items by remember { mutableStateOf(memory) }
    var cursor by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pulled by remember { mutableStateOf(false) }

    suspend fun load(more: Boolean) {
        if (busy) return
        busy = true
        error = null
        try {
            val page = store.api.get<NotificationPage>("/api/notifications?limit=30" + if (more && cursor != null) "&cursor=${enc(cursor!!)}" else "")
            items = if (more) (items.orEmpty() + page.items).distinctBy { it.id } else page.items
            memory = items
            cursor = page.nextCursor
            if (!more) store.me?.let { if (it.followRequests != page.followRequests) store.updateMe(it.copy(followRequests = page.followRequests)) }
            if (!more) withContext(Dispatchers.IO) { store.disk.write("notifications.json", page.copy(items = page.items.map { it.copy(read = true) })) }
            if (!more && page.unreadCount > 0) {
                store.unreadNotifications = 0
                runCatching { store.api.send<kotlinx.serialization.json.JsonElement>("PATCH", "/api/notifications") }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly()
        } finally {
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        if (items == null) withContext(Dispatchers.IO) { store.disk.read<NotificationPage>("notifications.json") }?.let { if (items == null) items = it.items }
    }
    // Not while it's only peeking in from the side: opening this marks everything as read.
    // And again whenever a new one arrives while it's open.
    LaunchedEffect(active, store.notifications) {
        if (!active) return@LaunchedEffect
        Notifier.clear(store)
        load(more = false)
    }
    LaunchedEffect(Unit) { Reselect.flow.collect { if (it == "notifications") state.animateScrollToItem(0) } }
    val near by remember { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 8 } }
    LaunchedEffect(near, items?.size) { if (near && cursor != null) load(more = true) }

    TitledPage("Notifications", state) { room ->
        val list = items
        when {
            list == null && error != null -> Failed(error!!, Modifier.padding(room)) { scope.launch { load(false) } }
            list == null -> Box(Modifier.padding(room)) { PostSkeletons() }
            else -> Refreshable(pulled, { pulled = true; scope.launch { load(false); pulled = false } }, top = room.calculateTopPadding()) {
                LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(top = room.calculateTopPadding(), bottom = TAB_ROOM)) {
                    item(key = "title") { BigTitle("Notifications") }
                    val waiting = store.me?.followRequests ?: 0
                    if (waiting > 0) item(key = "requests") {
                        Row(Modifier.fillMaxWidth().clickable { nav.go("follow-requests") }.divider().padding(16.dp, 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(C.accentSoft), Alignment.Center) { Icon(Icons.UserPlus, null, Modifier.size(19.dp), tint = C.accentBright) }
                            Column(Modifier.weight(1f)) {
                                Text("Follow requests", style = T.name)
                                Text(if (waiting == 1) "1 person wants to follow you" else "$waiting people want to follow you", style = T.small)
                            }
                            Icon(Icons.ChevronRight, null, Modifier.size(18.dp), tint = C.faint)
                        }
                    }
                    if (list.isEmpty()) item { Empty(Icons.Bell, "Nothing yet", "Likes, replies, mentions and new followers show up here.") }
                    items(list, key = { it.id }) { n -> NotificationRow(n) { nav.path(n.href ?: "/@${n.fromUser.username}") } }
                    if (busy && cursor != null) item { Spinner() }
                }
            }
        }
    }
}

@Composable
private fun NotificationRow(n: Notification, onClick: () -> Unit) {
    val nav = LocalNav.current
    val look = LOOKS[n.type] ?: LOOKS.getValue("mention")
    Row(Modifier.fillMaxWidth().background(if (n.read) Color.Transparent else C.accent.copy(alpha = 0.07f)).clickable(onClick = onClick).divider().padding(16.dp, 13.dp), Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(46.dp)) {
            Avatar(n.fromUser.avatar, n.fromUser.name, 42.dp, Modifier.tap { nav.profile(n.fromUser.username) })
            // What happened, on the corner of who did it.
            Box(Modifier.align(Alignment.BottomEnd).offset(4.dp, 2.dp).size(22.dp).clip(CircleShape).background(C.bg).padding(2.dp).clip(CircleShape).background(look.tone.copy(alpha = 0.18f)), Alignment.Center) {
                Icon(look.icon, null, Modifier.size(11.dp), tint = look.tone)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = T.name.fontWeight)) { append(n.fromUser.name) }
                    withStyle(SpanStyle(color = C.muted)) { append(" ${look.verb} · ${shortTime(n.createdAt)}") }
                },
                style = T.body,
            )
            if (!n.excerpt.isNullOrBlank()) EmojiLine(n.content ?: n.excerpt, n.customEmojis, Modifier.padding(top = 2.dp), color = if (n.type == "reply" || n.type == "mention" || n.type == "quote") C.text else C.muted, maxLines = 3)
        }
    }
}
