package dev.serika.toka.ui.screens

import dev.serika.toka.ui.PrivateMark
import dev.serika.toka.ui.AiChip
import dev.serika.toka.ui.BotChip
import dev.serika.toka.ui.OrgBadge
import dev.serika.toka.ui.VerifiedBadge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.serika.toka.data.SearchResponse
import dev.serika.toka.data.SearchUser
import dev.serika.toka.data.Trend
import dev.serika.toka.data.TrendingResponse
import dev.serika.toka.data.compact
import dev.serika.toka.data.enc
import dev.serika.toka.data.friendly
import dev.serika.toka.data.isAdPosition
import dev.serika.toka.ui.AdSlot
import dev.serika.toka.ui.Avatar
import dev.serika.toka.ui.Btn
import dev.serika.toka.ui.C
import dev.serika.toka.ui.settling
import dev.serika.toka.ui.Empty
import dev.serika.toka.ui.Failed
import dev.serika.toka.ui.Field
import dev.serika.toka.ui.GlassBtn
import dev.serika.toka.ui.GlassPage
import dev.serika.toka.ui.GlassSegments
import dev.serika.toka.ui.IconBtn
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.Look
import dev.serika.toka.ui.Move
import dev.serika.toka.ui.PostRow
import dev.serika.toka.ui.PostSkeletons
import dev.serika.toka.ui.Reselect
import dev.serika.toka.ui.Spinner
import dev.serika.toka.ui.T
import dev.serika.toka.ui.TAB_ROOM
import dev.serika.toka.ui.divider
import dev.serika.toka.ui.rememberPlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private var trendsMemory: List<Trend>? = null

/** Search as you type; trending until then. `initial` is set when opened from a hashtag. */
@Composable
fun ExploreScreen(initial: String = "") {
    val store = LocalStore.current
    val nav = LocalNav.current
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf(initial) }
    var trends by remember { mutableStateOf(trendsMemory) }

    LaunchedEffect(Unit) {
        runCatching { store.api.get<TrendingResponse>("/api/trending").trending }.onSuccess { trends = it; trendsMemory = it }.onFailure { if (trends == null) trends = emptyList() }
    }
    LaunchedEffect(Unit) { Reselect.flow.collect { if (it == "explore") focus.requestFocus() } }

    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(if (initial.startsWith("@")) 1 else 0) { 2 }
    val place = rememberPlace(pager)
    val searching = query.isNotBlank()
    GlassPage({
        Column {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            if (initial.isNotEmpty()) GlassBtn(Icons.Back, "Back", onClick = nav::back)
            Field(
                query, { query = it }, "Search Toka", Modifier.focusRequester(focus), Icons.Search, round = true, glass = true,
                options = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false), actions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                trailing = if (query.isEmpty()) null else ({ IconBtn(Icons.Close, "Clear", Modifier.size(38.dp), C.muted, 17.dp) { query = "" } }),
            )
        }
        if (searching) GlassSegments(listOf("Posts", "People"), place, pager.currentPage, Modifier.padding(horizontal = 14.dp).fillMaxWidth(), 40.dp) { scope.launch { pager.animateScrollToPage(it, animationSpec = Move.page()) } }
        }
    }, Modifier.imePadding(), barHeight = if (searching) 106.dp else 60.dp) { room ->
        val padding = PaddingValues(top = room.calculateTopPadding(), bottom = TAB_ROOM)
        if (searching) Results(query.trim(), pager, padding) else Trends(trends, padding) { nav.search(it) }
    }
}

@Composable
private fun Trends(trends: List<Trend>?, padding: PaddingValues, onPick: (String) -> Unit) {
    if (trends == null) return Spinner(Modifier.padding(padding))
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item { Text("Trending this week", Modifier.padding(16.dp, 14.dp), style = T.title) }
        if (trends.isEmpty()) item { Empty(Icons.Hash, "No trends yet", "Start one with a #hashtag.") }
        itemsIndexed(trends) { i, t ->
            Row(Modifier.fillMaxWidth().clickable { onPick(t.hashtag) }.divider().padding(16.dp, 14.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Text("${i + 1}", Modifier.width(22.dp), style = T.heading, color = C.faint)
                Column(Modifier.weight(1f)) {
                    Text(t.hashtag, style = T.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${compact(t.count)} ${if (t.count == 1) "post" else "posts"}", style = T.small)
                }
                Icon(Icons.Trending, null, Modifier.size(18.dp), tint = C.accentBright)
            }
        }
    }
}

@Composable
private fun Results(query: String, pager: PagerState, padding: PaddingValues) {
    val store = LocalStore.current
    var data by remember { mutableStateOf<SearchResponse?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(query, attempt) {
        if (data != null) delay(220) // typing; the first search starts at once
        error = null
        try {
            data = store.api.get<SearchResponse>("/api/search?q=${enc(query)}").also { store.put(it.items) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly("Search failed")
        }
    }

    val found = data
    when {
        error != null -> Failed(error!!, Modifier.padding(padding)) { attempt++ }
        found == null -> Box(Modifier.padding(padding)) { PostSkeletons() }
        else -> HorizontalPager(pager, Modifier.fillMaxSize(), flingBehavior = settling(pager)) { page ->
            LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                if (page == 0) {
                    if (found.items.isEmpty()) item { Empty(Icons.Search, "No posts found", "Nothing for “$query”.") }
                    itemsIndexed(found.items, key = { _, p -> p.id }) { i, p ->
                        Column {
                            PostRow(p.id)
                            if (isAdPosition(i)) AdSlot("search:$query#$i")
                        }
                    }
                } else {
                    if (found.users.isEmpty()) item { Empty(Icons.Users, "No people found", "Nobody matches “$query”.") }
                    itemsIndexed(found.users, key = { _, u -> u.id }) { _, u -> PersonRow(u) }
                }
            }
        }
    }
}

@Composable
fun PersonRow(user: SearchUser, end: (@Composable () -> Unit)? = null) {
    val store = LocalStore.current
    val nav = LocalNav.current
    val known = store.profiles[user.username.lowercase()]
    var following by remember(user.id) { mutableStateOf(known?.isFollowing ?: user.isFollowing) }
    var asked by remember(user.id) { mutableStateOf(known?.requested ?: false) }
    Row(Modifier.fillMaxWidth().clickable { nav.profile(user.username) }.divider().padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Avatar(user.avatar, user.name, 46.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(user.name, Modifier.weight(1f, false), style = T.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (user.isVerified) VerifiedBadge(user.verifiedAs, Modifier.padding(start = 4.dp))
                if (user.isAssistant) AiChip(Modifier.padding(start = 5.dp))
                if (user.isBot) BotChip(Modifier.padding(start = 5.dp))
                if (user.isPrivate) PrivateMark(Modifier.padding(start = 5.dp))
                OrgBadge(user.org, Modifier.padding(start = 5.dp))
            }
            Text(if (user.followsYou) "@${user.username} · Follows you" else "@${user.username}", style = T.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (user.bio.isNotBlank()) Text(user.bio, style = T.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (end != null) end() else if (store.me?.id != user.id) Box {
            val on = following || asked
            Btn(if (following) "Following" else if (asked) "Requested" else "Follow", look = if (on) Look.Outline else Look.Light) { if (store.mayAct()) { store.follow(user.username, !on); if (on) { following = false; asked = false } else if (user.isPrivate) asked = true else following = true } }
        }
    }
}
