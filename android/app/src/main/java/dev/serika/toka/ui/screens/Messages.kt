package dev.serika.toka.ui.screens

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.runtime.mutableIntStateOf
import dev.serika.toka.data.ApiException
import dev.serika.toka.data.E2ee
import androidx.compose.foundation.border
import dev.serika.toka.ui.insert
import dev.serika.toka.ui.draftSaver
import dev.serika.toka.ui.VideoCard
import dev.serika.toka.ui.VerifiedBadge
import dev.serika.toka.ui.Lanes
import dev.serika.toka.ui.least
import dev.serika.toka.ui.rememberLanes
import dev.serika.toka.ui.rememberPlace
import dev.serika.toka.ui.keepSideways
import dev.serika.toka.ui.Sheet
import dev.serika.toka.ui.Reselect
import dev.serika.toka.ui.ReportSheet
import dev.serika.toka.ui.MenuSheet
import dev.serika.toka.ui.MenuItem
import dev.serika.toka.ui.Field
import dev.serika.toka.ui.EmojiField
import dev.serika.toka.ui.BigTitle
import dev.serika.toka.data.plain
import dev.serika.toka.data.findVideo
import dev.serika.toka.data.enc
import dev.serika.toka.data.emojiOnly
import dev.serika.toka.data.SearchResponse
import dev.serika.toka.data.Peer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.combinedClickable
import android.content.ClipboardManager
import android.content.ClipData
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.serika.toka.BuildConfig
import dev.serika.toka.data.Conversation
import dev.serika.toka.push.Notifier
import dev.serika.toka.data.ConversationList
import dev.serika.toka.data.Message
import dev.serika.toka.data.Store
import dev.serika.toka.data.ThreadPage
import dev.serika.toka.data.clock
import dev.serika.toka.data.friendly
import dev.serika.toka.data.Live
import dev.serika.toka.data.json
import dev.serika.toka.data.text
import dev.serika.toka.data.parseTime
import dev.serika.toka.data.shortTime
import dev.serika.toka.ui.Avatar
import dev.serika.toka.ui.Btn
import dev.serika.toka.ui.C
import dev.serika.toka.ui.settling
import dev.serika.toka.ui.Empty
import dev.serika.toka.ui.Failed
import dev.serika.toka.ui.GifView
import dev.serika.toka.ui.GlassBtn
import dev.serika.toka.ui.GlassPage
import dev.serika.toka.ui.IconBtn
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.Look
import dev.serika.toka.ui.Confirm
import dev.serika.toka.ui.GlassSegments
import dev.serika.toka.ui.Move
import dev.serika.toka.ui.PostSkeletons
import dev.serika.toka.ui.Refreshable
import dev.serika.toka.ui.RemoteImage
import dev.serika.toka.ui.RichText
import dev.serika.toka.ui.Spinner
import dev.serika.toka.ui.T
import dev.serika.toka.ui.TAB_ROOM
import dev.serika.toka.ui.TopBar
import dev.serika.toka.ui.Viewer
import dev.serika.toka.ui.glass
import dev.serika.toka.ui.linkedImages
import dev.serika.toka.ui.press
import dev.serika.toka.ui.withoutLinks
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

private var memory: ConversationList? = null

/** The viewer's SerikaCord DMs. */
@Composable
fun MessagesScreen(active: Boolean) {
    val store = LocalStore.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf(memory) }
    var error by remember { mutableStateOf<String?>(null) }
    var pulled by remember { mutableStateOf(false) }

    suspend fun load() {
        try {
            data = store.api.get<ConversationList>("/api/messages").also { memory = it }
            store.unreadMessages = data!!.conversations.sumOf { it.unread } + data!!.requests.size
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly()
        }
    }
    LifecycleResumeEffect(active) {
        val job = scope.launch {
            while (active) {
                load()
                delay(20_000)
            }
        }
        onPauseOrDispose { job.cancel() }
    }

    // Your own chats, or people who wrote first and wait for a yes. A swipe apart.
    val lanes = rememberLanes(listOf(rememberLazyListState(), rememberLazyListState()))
    val pager = lanes.pager
    val place = rememberPlace(pager)
    val waiting = data?.requests?.size ?: 0
    val choices = @Composable { GlassSegments(listOf("Chats", if (waiting > 0) "Requests ($waiting)" else "Requests"), place, pager.currentPage, Modifier.padding(horizontal = 16.dp).fillMaxWidth(), 42.dp) { scope.launch { pager.animateScrollToPage(it, animationSpec = Move.page()) } } }
    val pinned by remember(lanes) { derivedStateOf { data != null && lanes.pinned } }
    // The title goes dark before it reaches the clock.
    val moved by remember(lanes) { derivedStateOf { lanes.state.firstVisibleItemIndex > 0 || lanes.state.firstVisibleItemScrollOffset > 12 } }
    LaunchedEffect(Unit) { Reselect.flow.collect { if (it == "messages") lanes.state.animateScrollToItem(0) } }
    GlassPage({ if (pinned) Box(Modifier.padding(top = 8.dp)) { choices() } }, barHeight = 8.dp, edge = moved) { room ->
        val top = room.calculateTopPadding()
        val all = data
        when {
            all == null && error != null -> Failed(error!!, Modifier.padding(room)) { scope.launch { load() } }
            all == null -> Box(Modifier.padding(room)) { PostSkeletons() }
            else -> HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }, flingBehavior = settling(pager)) { page ->
                Refreshable(pulled, { pulled = true; scope.launch { load(); pulled = false } }, Modifier.clipToBounds(), top) {
                    Chats(if (page == 1) all.requests else all.conversations, page == 1, all.me, lanes, page, top, choices)
                }
            }
        }
    }
}

/** One of the two lists, with the title and the choices both of them start with. */
@Composable
private fun Chats(list: List<Conversation>, requests: Boolean, me: String?, lanes: Lanes, page: Int, top: Dp, choices: @Composable () -> Unit) {
    val nav = LocalNav.current
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(list, query) { val q = query.trim().removePrefix("@"); if (q.isEmpty()) list else list.filter { c -> c.name.contains(q, true) || c.members.any { it.username.contains(q, true) || it.tokaUsername?.contains(q, true) == true } } }
    val least = lanes.least(top + 52.dp, TAB_ROOM)
    LazyColumn(Modifier.fillMaxSize(), lanes.states[page], PaddingValues(top = top, bottom = TAB_ROOM)) {
        item(key = "title") { Box(lanes.still(page)) { BigTitle("Messages", "In sync with SerikaCord") } }
        item(key = "which") { Box(lanes.choices(page).padding(bottom = 10.dp)) { choices() } }
        val search = @Composable { Field(query, { query = it }, "Search", Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), Icons.Search, round = true) }
        val none = @Composable {
            if (list.isNotEmpty()) Empty(Icons.Search, "Nobody found", "No chat matches “${query.trim()}”.")
            else if (requests) Empty(Icons.Mail, "No requests", "When somebody you aren’t friends with writes to you, it shows up here first.")
            else Empty(Icons.Mail, "No conversations yet", "Tap the feather to write to someone. It shows up in SerikaCord too.")
        }
        // So few that they can be one item, stretched to line up with the list next to it.
        if (list.size < 12) item(key = "few") {
            Column(Modifier.heightIn(min = least)) {
                if (list.isNotEmpty()) search()
                if (!requests && query.isBlank() && list.size > 4) Recent(list)
                if (shown.isEmpty()) none()
                for (c in shown) key(c.channelId) { ConversationRow(c, me) { nav.conversation(c.kind, c.id) } }
            }
        } else {
            item(key = "search") { search() }
            if (!requests && query.isBlank()) item(key = "people") { Recent(list) }
            if (shown.isEmpty()) item { Box(Modifier.heightIn(min = least)) { none() } }
            items(shown, key = { it.channelId }) { c -> ConversationRow(c, me) { nav.conversation(c.kind, c.id) } }
        }
    }
}

/** The people you talk to most recently, one tap away. */
@Composable
private fun Recent(list: List<Conversation>) {
    val nav = LocalNav.current
    val row = rememberScrollState()
    Row(Modifier.fillMaxWidth().keepSideways(row).horizontalScroll(row).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp)) {
        for (c in list.filter { it.kind == "dm" }.take(10)) Column(Modifier.width(76.dp).clip(RoundedCornerShape(18.dp)).clickable { nav.conversation(c.kind, c.id) }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                Avatar(c.avatar, c.name, 58.dp)
                if (c.unread > 0) Box(Modifier.align(Alignment.TopEnd).size(16.dp).clip(CircleShape).background(C.bg).padding(3.dp).clip(CircleShape).background(C.accentBright))
            }
            Text(c.name, Modifier.padding(top = 5.dp, start = 4.dp, end = 4.dp), style = T.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ConversationRow(c: Conversation, me: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 11.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
        Avatar(c.avatar, c.name, 52.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.name, Modifier.weight(1f, false), style = T.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                c.members.singleOrNull()?.let { if (it.isVerified) VerifiedBadge(null, Modifier.padding(start = 4.dp), 16.dp) }
                if (c.e2ee) Icon(Icons.Lock, "Encrypted", Modifier.padding(start = 5.dp).size(13.dp), tint = C.accentBright)
                Text(c.lastMessage?.let { " · ${shortTime(it.createdAt)}" }.orEmpty(), style = T.small, maxLines = 1)
            }
            Text(
                c.lastMessage?.let { (if (it.authorId == me) "You: " else "") + it.preview } ?: "No messages yet",
                style = T.body, color = if (c.unread > 0) C.text else C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (c.unread > 0) Text(if (c.unread > 99) "99+" else "${c.unread}", Modifier.clip(CircleShape).background(C.accent).padding(8.dp, 2.dp), style = T.small.copy(fontWeight = T.name.fontWeight), color = Color.White)
    }
}

/** Instead of the message field, while somebody new waits for a yes. Counts in SerikaCord too. */
@Composable
private fun RequestBar(c: Conversation, onAccepted: () -> Unit) {
    val store = LocalStore.current
    val nav = LocalNav.current
    var busy by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    fun answer(action: String) {
        if (busy) return
        busy = true
        store.scope.launch {
            try {
                if (action == "block") store.api.post("/api/relationships/${c.id}/block")
                store.api.post("/api/messages/requests/${c.channelId}", "action" to if (action == "accept") "accept" else "ignore")
                memory = memory?.let { m -> m.copy(requests = m.requests.filterNot { it.channelId == c.channelId }, conversations = if (action == "accept") listOf(c.copy(request = false)) + m.conversations else m.conversations) }
                if (action == "accept") onAccepted() else {
                    store.say(if (action == "block") "Blocked ${c.name}" else "Request ignored")
                    nav.back()
                }
            } catch (e: Exception) {
                store.say(e.friendly())
            }
            busy = false
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp, 14.dp)) {
        Text("${c.name} wants to message you", style = T.name)
        Text("Accept to write back, or ignore to hide this chat. They won’t be told either way.", Modifier.padding(top = 3.dp, bottom = 14.dp), style = T.small)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Btn("Accept", Modifier.weight(1f)) { store.mayWrite { answer("accept") } }
            Btn("Ignore", Modifier.weight(1f), Look.Outline) { answer("ignore") }
            Btn("Block", Modifier.weight(1f), Look.Outline) { ask = true }
        }
    }
    if (ask) Confirm("Block ${c.name}?", "They can’t message you and you won’t see their posts. Blocks are shared with SerikaCord.", "Block", { ask = false }) { answer("block") }
}

@Serializable
private data class Sent(val message: Message? = null)

private val threads = HashMap<String, ThreadPage>()

/** Changes with an edit, so an edited message is opened again. */
private val Message.seal get() = id + ((envelope as? JsonObject)?.text("sig") ?: "")

@Composable
fun ConversationScreen(kind: String, id: String) {
    val store = LocalStore.current
    val nav = LocalNav.current
    val base = "/api/messages/$kind/$id"
    val state = rememberLazyListState()
    var page by remember { mutableStateOf(threads[base]) }
    var messages by remember { mutableStateOf(page?.messages.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadingOlder by remember { mutableStateOf(false) }
    val typing = remember { mutableStateMapOf<String, Pair<String, Long>>() }
    var draft by rememberSaveable(stateSaver = draftSaver(store.drafts)) { mutableStateOf(TextFieldValue()) }
    var menu by remember { mutableStateOf<Message?>(null) }
    var reporting by remember { mutableStateOf<Message?>(null) }
    var emojis by remember { mutableStateOf(false) }
    var gifs by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf(0L) }
    val e2ee = store.e2ee
    val chat = remember { E2ee.Chat(kind, id) }
    /** Encrypted messages that have been looked at, by [Message.seal]. */
    val opened = remember { mutableStateMapOf<String, E2ee.Opened>() }
    /** How to send here; null until that's certain. */
    var mode by remember { mutableStateOf<E2ee.Mode?>(null) }
    var changed by remember { mutableStateOf(emptyMap<String, String>()) }
    var looked by remember { mutableIntStateOf(0) }

    fun merge(fresh: List<Message>) {
        val byId = LinkedHashMap<String, Message>()
        for (m in messages) byId[m.id] = m
        for (m in fresh) byId[m.id] = m
        messages = byId.values.sortedBy { parseTime(it.createdAt) }
        page?.let { threads[base] = it.copy(messages = messages.filterNot { m -> m.pending || m.failed }.takeLast(50)) }
    }

    suspend fun load() {
        try {
            val p = store.api.get<ThreadPage>(base)
            page = p
            merge(p.messages)
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (page == null) error = e.friendly()
        }
    }

    suspend fun older() {
        val first = messages.firstOrNull { !it.pending } ?: return
        if (loadingOlder || page?.hasMore != true) return
        loadingOlder = true
        runCatching { store.api.get<ThreadPage>("$base?before=${first.id}") }.onSuccess {
            page = page?.copy(hasMore = it.hasMore)
            merge(it.messages)
        }
        loadingOlder = false
    }

    /** As it's sent: sealed for the people in this chat, or plain. */
    suspend fun deliver(text: String): Message? {
        when (mode) {
            E2ee.Mode.Plain -> return store.api.send<Sent>("POST", base, "content" to text).message
            E2ee.Mode.Encrypt -> Unit
            else -> throw ApiException(0, "Not sent. Checking the encryption of this chat.")
        }
        val channel = page?.channelId ?: throw ApiException(0, "Start this encrypted chat in SerikaCord, then continue here.")
        val shown = page?.conversation?.members.orEmpty().map { it.id }
        suspend fun sealed(fresh: Boolean) = e2ee.seal(text, channel, chat, shown, fresh).let { store.api.send<Sent>("POST", base, "e2ee" to it.envelope, "e2eeKeys" to it.version).message }
        return try {
            sealed(false)
        } catch (e: ApiException) {
            // Somebody has a new phone since we last looked: once more, for that one too.
            if (e.code != "e2ee_keys_changed") throw e
            sealed(true)
        }
    }

    fun send(text: String) {
        val temp = Message(id = "tmp-${UUID.randomUUID()}", content = text, authorId = page?.me, createdAt = Instant.now().toString(), pending = true, emojis = store.emojiGroups.orEmpty().flatMap { it.emojis }.filter { it.token in text })
        messages = messages + temp
        store.scope.launch {
            try {
                val sent = deliver(text)
                messages = messages.filterNot { it.id == temp.id }
                sent?.let { merge(listOf(it)) }
            } catch (e: Exception) {
                messages = messages.map { if (it.id == temp.id) it.copy(pending = false, failed = true) else it }
                store.say(e.friendly("Not sent"))
                when ((e as? ApiException)?.code) {
                    "E2EE" -> page = page?.copy(e2ee = true)
                    "e2ee_device_inactive" -> e2ee.again()
                }
                looked++
            }
        }
    }

    LaunchedEffect(Unit) { load(); store.gifs.warm() }
    LaunchedEffect(page?.channelId) { page?.channelId?.let { Notifier.seen(store.context, it) } }
    LifecycleResumeEffect(base) {
        val live = Live(
            store, "$base/stream",
            onEvent = { e ->
                when (e.text("type")) {
                    "message" -> runCatching { json.decodeFromJsonElement<Message>(e.getValue("message")) }.onSuccess { m ->
                        m.authorId?.let(typing::remove)
                        // Our own message may arrive here before the answer to sending it.
                        if (m.authorId == page?.me) (e2ee.mine(m.envelope) ?: m.content).let { mine -> messages = messages.filterNot { it.pending && it.content == mine } }
                        merge(listOf(m))
                    }
                    "edit" -> messages = messages.map { if (it.id == e.text("messageId")) it.copy(content = e.text("content").orEmpty(), edited = true, encrypted = e.text("encrypted") == "true", envelope = e["envelope"]) else it }
                    "e2ee" -> page = page?.copy(e2ee = e.text("on") == "true", conversation = page?.conversation?.copy(e2ee = e.text("on") == "true"))
                    "delete" -> messages = messages.filterNot { it.id == e.text("messageId") }
                    "typing" -> typing[e.text("userId").orEmpty()] = (e.text("name") ?: "Someone") to System.currentTimeMillis()
                }
            },
            onOpen = { store.scope.launch { load() } },
        )
        live.start()
        Notifier.reading = "/messages/$kind/$id"
        onPauseOrDispose { live.stop(); Notifier.reading = null }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            typing.entries.removeAll { System.currentTimeMillis() - it.value.second > 4_500 }
        }
    }

    // The list is upside down (newest first), so new messages need no scrolling.
    val rows = remember(messages) { messages.asReversed() }
    val newest = rows.firstOrNull { !it.pending && !it.failed }
    val atBottom by remember { derivedStateOf { state.firstVisibleItemIndex <= 1 } }
    LaunchedEffect(rows.firstOrNull()?.id) { if (rows.firstOrNull()?.authorId == page?.me || state.firstVisibleItemIndex <= 2) state.scrollToItem(0) }
    LaunchedEffect(newest?.id, atBottom) {
        val channel = page?.channelId
        if (newest != null && channel != null && atBottom) {
            delay(500)
            runCatching { store.api.post("/api/messages/read", "channelId" to channel, "messageId" to newest.id) }
        }
    }
    val near by remember { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 8 } }
    LaunchedEffect(near, messages.size) { if (near && messages.isNotEmpty()) older() }
    DisposableEffect(Unit) { onDispose { store.scope.launch { store.loadUnread() } } }

    val with = page?.conversation ?: memory?.let { it.conversations + it.requests }?.find { it.kind == kind && it.id == id }
    val encrypted = page?.e2ee == true || with?.e2ee == true
    LaunchedEffect(page?.me) { page?.me?.let { e2ee.start(it) } }
    // Sealed text only has their names; the pictures come from the viewer's own list.
    LaunchedEffect(e2ee.phase) { if (e2ee.phase == E2ee.Phase.Ready) store.scopeEmojis() }
    LaunchedEffect(page != null, encrypted, e2ee.phase, page?.channelId, looked) {
        if (page == null) return@LaunchedEffect
        mode = e2ee.mode(chat, page?.channelId, encrypted)
        changed = page?.channelId?.takeIf { mode == E2ee.Mode.Encrypt }?.let { e2ee.changed(it) }.orEmpty()
    }
    LaunchedEffect(e2ee.phase, page?.channelId, messages, looked) {
        if (e2ee.phase != E2ee.Phase.Ready) return@LaunchedEffect opened.clear()
        val channel = page?.channelId ?: return@LaunchedEffect
        // The newest first: that's what is on screen.
        for (m in messages.asReversed()) if (m.encrypted && opened[m.seal]?.later != false) opened[m.seal] = e2ee.open(m, channel, chat)
    }
    val context = LocalContext.current.applicationContext
    DisposableEffect(Unit) { onDispose { OpenedFiles.clear(context) } }
    val webUrl = with?.webUrl?.ifEmpty { null } ?: "https://serika.chat"
    GlassPage(
        { TopBar(
            with?.name ?: "Conversation",
            if (typing.isNotEmpty()) "${typing.values.first().first} is typing…" else with?.members?.singleOrNull()?.let { "@${it.username}" } ?: with?.let { "${it.members.size + 1} people" },
            onBack = nav::back,
        ) {
            with?.members?.singleOrNull()?.tokaUsername?.let { handle -> GlassBtn(Icons.User, "Profile") { nav.profile(handle) } }
        } },
        Modifier.background(C.bg).navigationBarsPadding().imePadding(),
        foot = {
        if (with?.request == true) RequestBar(with) { page = page?.copy(conversation = with.copy(request = false)) }
        else if ((encrypted || mode == E2ee.Mode.Encrypt) && e2ee.phase != E2ee.Phase.Ready) UnlockPanel(webUrl)
        else if (mode == E2ee.Mode.Refuse) KeyWarning("SerikaCord says this chat is no longer encrypted, but nobody in it signed for that, so sending is paused.", "Open in SerikaCord") { nav.web(webUrl) }
        else Column {
        if (mode == E2ee.Mode.Encrypt) {
            if (changed.isEmpty()) EncryptedLine() else {
                val names = with?.members.orEmpty().associate { it.id.lowercase() to it.name }
                KeyWarning("${changed.keys.joinToString { names[it] ?: "Someone" }}’s security code changed (a new device setup or an encryption reset). Sending waits until you accept it. To be sure, compare safety numbers in SerikaCord.", "Accept new code") { store.scope.launch { e2ee.accept(changed); opened.clear(); looked++ } }
            }
        }
        Row(Modifier.fillMaxWidth().padding(10.dp, 8.dp), Arrangement.spacedBy(6.dp), Alignment.Bottom) {
            EmojiField(
                draft,
                {
                    draft = it
                    if (it.text.isNotBlank() && System.currentTimeMillis() - typed > 3_500) {
                        typed = System.currentTimeMillis()
                        store.scope.launch { runCatching { store.api.post("$base/typing") } }
                    }
                },
                "Message ${with?.name.orEmpty()}", Modifier.weight(1f),
            ) { field ->
                Row(Modifier.heightIn(min = 46.dp).glass(cornerRadius = 23.dp).padding(start = 18.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Scrolls as a whole past six lines, pictures included.
                    Box(Modifier.weight(1f).heightIn(max = 154.dp).verticalScroll(rememberScrollState()).padding(vertical = 11.dp)) { field() }
                    if (draft.text.isEmpty()) Text("GIF", Modifier.clip(CircleShape).clickable { gifs = true }.padding(9.dp, 11.dp).border(1.6.dp, C.muted, RoundedCornerShape(5.dp)).padding(4.dp, 0.dp), style = T.small.copy(fontWeight = T.name.fontWeight, fontSize = T.small.fontSize * 0.82f))
                    IconBtn(Icons.Smile, "SerikaCord emojis", tint = C.muted) { emojis = true }
                }
            }
            val text = store.drafts.toTokens(draft.text.trim())
            val touch = remember { MutableInteractionSource() }
            val lit by animateFloatAsState(if (text.isEmpty()) 0f else 1f, Move.lively(), label = "send")
            Box(Modifier.press(touch, 0.8f).size(46.dp).glass().drawBehind { drawCircle(C.accent, size.minDimension / 2 * lit.coerceAtLeast(0f)) }.clickable(touch, null, enabled = text.isNotEmpty() && page != null && mode != null && changed.isEmpty() && text.length <= 4000) { store.mayWrite { draft = TextFieldValue(); send(text) } }, Alignment.Center) {
                Icon(Icons.Send, "Send", Modifier.size(20.dp), tint = if (text.isEmpty()) C.faint else Color.White)
            }
        }
        }
        },
    ) { room ->
        when {
            error != null -> Box(Modifier.padding(room)) { Failed(error!!) { store.scope.launch { load() } } }
            page == null -> Box(Modifier.padding(room)) { Spinner() }
            else -> LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(12.dp, room.calculateTopPadding() + 10.dp, 12.dp, room.calculateBottomPadding() + 6.dp), reverseLayout = true) {
                itemsIndexed(rows, key = { _, m -> m.id }) { i, raw ->
                    val inside = if (raw.encrypted) opened[raw.seal] else null
                    val m = remember(raw, inside, store.emojiGroups) { inside?.payload?.let { p -> raw.copy(content = p.content, encrypted = false, attachments = emptyList(), emojis = store.emojiGroups.orEmpty().flatMap { it.emojis }.filter { it.token in p.content }) } ?: raw }
                    Box(Modifier.animateItem(fadeInSpec = tween(160), placementSpec = Move.page(), fadeOutSpec = tween(120))) { Bubble(m, mine = m.authorId == page?.me, group = kind == "group", above = rows.getOrNull(i + 1), below = rows.getOrNull(i - 1), onHold = { menu = m }, inside = inside, closed = e2ee.phase != E2ee.Phase.Ready) {
                        messages = messages.filterNot { it.id == m.id }
                        send(m.content)
                    } }
                }
                if (loadingOlder) item { Spinner() }
                if (rows.isEmpty()) item { Empty(Icons.Mail, "Say hi", "This is the start of your conversation.") }
            }
        }
    }
    // As in SerikaCord: a picked GIF goes out at once, and the draft stays.
    if (gifs) GifSheet({ gifs = false }) { gifs = false; store.mayWrite { send(it.url) } }
    if (emojis) EmojiSheet({ emojis = false }) { draft = draft.insert(store.drafts.char(it)) }
    menu?.let { m ->
        val context = LocalContext.current
        val text = plain(m.content)
        MenuSheet(buildList {
            if (text.isNotBlank() && !m.encrypted) add(MenuItem("Copy", Icons.Copy) { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Message", text)); store.say("Copied") })
            if (m.authorId != page?.me) add(MenuItem("Report message", Icons.Flag, danger = true) { reporting = m })
        }) { menu = null }
    }
    reporting?.let { m -> ReportSheet("message", m.id, { reporting = null }, m.author?.tokaUsername ?: m.author?.username, plain(m.content).take(500)) }
}

@Composable
private fun Bubble(m: Message, mine: Boolean, group: Boolean, above: Message?, below: Message?, onHold: () -> Unit, inside: E2ee.Opened?, closed: Boolean, onRetry: () -> Unit) {
    if (m.system != null) return Text(m.system, Modifier.fillMaxWidth().padding(vertical = 10.dp), style = T.small, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    fun together(a: Message?, b: Message) = a != null && a.system == null && a.authorId == b.authorId && kotlin.math.abs(parseTime(a.createdAt) - parseTime(b.createdAt)) < 5 * 60_000
    val starts = !together(above, m)
    val ends = !together(below, m)
    val pictures = remember(m.content) { linkedImages(m.content) }
    val text = if (m.encrypted) "" else remember(m.content, pictures) { withoutLinks(m.content, pictures) }
    val (big, small) = 20.dp to 6.dp
    val shape = RoundedCornerShape(
        topStart = if (mine || starts) big else small, topEnd = if (!mine || starts) big else small,
        bottomEnd = if (!mine || ends) big else small, bottomStart = if (mine || ends) big else small,
    )
    Row(Modifier.fillMaxWidth().padding(top = if (starts) 10.dp else 2.dp), if (mine) Arrangement.End else Arrangement.Start, Alignment.Bottom) {
        if (!mine && group) Box(Modifier.padding(end = 8.dp).size(30.dp)) { if (ends) Avatar(m.author?.avatar, m.author?.name.orEmpty(), 30.dp) }
        Column(Modifier.widthIn(max = 300.dp), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            if (group && !mine && starts) Text(m.author?.name.orEmpty(), Modifier.padding(start = 12.dp, bottom = 3.dp), style = T.small)
            val alone = m.system == null && !m.failed && emojiOnly(text) > 0
            if (alone) RichText(text, Modifier.combinedClickable(onLongClick = onHold, onClick = {}).padding(horizontal = 4.dp), m.emojis)
            else if (text.isNotBlank()) Row(
                Modifier.clip(shape).background(if (m.failed) Color(0xFF4C1D24) else if (mine) C.accent.copy(alpha = if (m.pending) 0.6f else 1f) else C.raised)
                    .combinedClickable(onLongClick = { if (!m.pending && !m.failed) onHold() }, onClick = { if (m.failed) onRetry() }).padding(14.dp, 9.dp),
            ) { RichText(text, emojis = m.emojis, color = if (mine) Color.White else C.text, link = if (mine) Color(0xFFE4DBFF) else C.accentBright) }
            if (m.encrypted) Row(Modifier.clip(shape).background(if (mine) C.accent.copy(alpha = 0.45f) else C.raised).padding(14.dp, 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.Lock, null, Modifier.size(13.dp), tint = if (mine) Color.White else C.muted)
                Text(if (closed) "Encrypted message" else inside?.why ?: "Decrypting…", style = T.body.copy(fontStyle = FontStyle.Italic), color = if (mine) Color.White else C.muted)
            }
            for (url in pictures) Box(Modifier.padding(top = 3.dp).widthIn(max = 260.dp)) { GifView(url, badge = false) }
            val video = remember(m.content) { if (m.encrypted) null else findVideo(m.content) }
            if (video != null) Box(Modifier.padding(top = 3.dp).width(270.dp)) { VideoCard(video) }
            for (f in inside?.payload?.files.orEmpty()) EncryptedFile(f)
            inside?.payload?.sticker?.let { Text("Sticker: $it", Modifier.padding(6.dp, 3.dp), style = T.small) }
            for (a in if (m.encrypted) emptyList() else m.attachments) {
                if (a.contentType.startsWith("image/")) RemoteImage(a.url, a.filename, Modifier.padding(top = 3.dp).widthIn(max = 260.dp).fillMaxWidth().aspectRatio(if (a.width != null && a.height != null && a.height > 0) (a.width.toFloat() / a.height).coerceIn(0.6f, 2f) else 1.33f).clip(RoundedCornerShape(16.dp)).background(C.raised).clickable { Viewer.show(listOf(a.url), 0) })
                else { val nav = LocalNav.current; Text("📎 ${a.filename}", Modifier.padding(top = 3.dp).clip(shape).background(C.raised).clickable { nav.web(a.url) }.padding(14.dp, 9.dp), style = T.body, color = C.accentBright, maxLines = 1) }
            }
            if (m.failed) Text("Not sent. Tap to try again.", Modifier.padding(6.dp, 3.dp), style = T.small, color = C.danger)
            else if (ends) Text((if (m.pending) "Sending…" else clock(m.createdAt)) + if (m.edited) " · edited" else "", Modifier.padding(6.dp, 3.dp), style = T.small.copy(fontSize = T.small.fontSize * 0.88f), color = C.faint)
        }
    }
}


private class Someone(val key: String, val name: String, val handle: String, val avatar: String?, val kind: String? = null, val id: String? = null, val username: String? = null, val verified: Boolean = false, val verifiedAs: String? = null)

/** Pick who to write to: recent chats first, or anyone on Toka by name. */
@Composable
fun NewMessageSheet(onDismiss: () -> Unit) = Sheet(onDismiss) {
    val store = LocalStore.current
    val nav = LocalNav.current
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Someone>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val recent = remember { memory?.conversations.orEmpty().take(12).map { c -> Someone(c.channelId, c.name, c.members.singleOrNull()?.let { "@${it.tokaUsername ?: it.username}" } ?: "${c.members.size + 1} people", c.avatar, c.kind, c.id) } }

    LaunchedEffect(query) {
        problem = null
        val q = query.trim().removePrefix("@")
        if (q.isEmpty()) {
            found = null
            return@LaunchedEffect
        }
        if (found != null) delay(180)
        try {
            found = store.api.get<SearchResponse>("/api/search?type=users&q=${enc(q)}").users.filter { it.id != store.me?.id && !it.isAssistant }
                .map { Someone(it.id, it.name, "@${it.username}", it.avatar, username = it.username, verified = it.isVerified, verifiedAs = it.verifiedAs) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = e.friendly()
        }
    }
    LaunchedEffect(Unit) { delay(260); runCatching { focus.requestFocus() } }

    fun open(p: Someone) {
        if (opening != null) return
        if (p.id != null) {
            onDismiss()
            return nav.conversation(p.kind!!, p.id)
        }
        opening = p.key
        store.scope.launch {
            runCatching { store.api.get<Peer>("/api/messages/peer?username=${enc(p.username!!)}") }
                .onSuccess { if (it.available && it.recipientId != null) { onDismiss(); nav.conversation("dm", it.recipientId) } else problem = "${p.handle} isn’t on SerikaCord yet, so they can’t get messages." }
                .onFailure { problem = it.friendly() }
            opening = null
        }
    }

    Column(Modifier.fillMaxWidth().fillMaxHeight(0.8f)) {
        Text("New message", Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp), style = T.title)
        Field(query, { query = it }, "Name or @username", Modifier.padding(horizontal = 14.dp).focusRequester(focus), Icons.Search, round = true)
        problem?.let { Text(it, Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp), style = T.small, color = Color(0xFFFBBF24)) }
        val people = found ?: if (query.isBlank()) recent else null
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp, 10.dp, 8.dp, 24.dp)) {
            if (people == null) item { if (problem == null) Spinner() }
            else if (people.isEmpty()) item { Empty(Icons.Users, if (query.isBlank()) "Who’s it for?" else "Nobody found", if (query.isBlank()) "Search for anyone on Toka." else "Try another name.") }
            else items(people, key = { it.key }) { p ->
                Row(Modifier.animateItem().fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { open(p) }.padding(12.dp, 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Avatar(p.avatar, p.name, 46.dp)
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(p.name, Modifier.weight(1f, false), style = T.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (p.verified) VerifiedBadge(p.verifiedAs, Modifier.padding(start = 4.dp))
                        }
                        Text(p.handle, style = T.small, maxLines = 1)
                    }
                    if (opening == p.key) CircularProgressIndicator(Modifier.size(18.dp), C.accentBright, 2.dp)
                }
            }
        }
    }
}
