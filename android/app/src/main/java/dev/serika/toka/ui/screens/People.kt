package dev.serika.toka.ui.screens

import dev.serika.toka.data.RequestAnswer
import dev.serika.toka.ui.MenuSheet
import dev.serika.toka.ui.MenuItem
import dev.serika.toka.ui.Btn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.serika.toka.data.PeoplePage
import dev.serika.toka.data.SearchUser
import dev.serika.toka.data.enc
import dev.serika.toka.data.friendly
import dev.serika.toka.ui.settling
import dev.serika.toka.ui.Empty
import dev.serika.toka.ui.Failed
import dev.serika.toka.ui.GlassBtn
import dev.serika.toka.ui.GlassPage
import dev.serika.toka.ui.GlassSegments
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.Move
import dev.serika.toka.ui.Page
import dev.serika.toka.ui.Spinner
import dev.serika.toka.ui.rememberPlace
import kotlinx.coroutines.launch

/** Who follows someone, and whom they follow. Swipe between the two. */
@Composable
fun FollowListsScreen(username: String, following: Boolean) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(if (following) 1 else 0) { 2 }
    val place = rememberPlace(pager)
    GlassPage({
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            GlassBtn(Icons.Back, "Back", onClick = nav::back)
            GlassSegments(listOf("Followers", "Following"), place, pager.currentPage, Modifier.weight(1f)) { scope.launch { pager.animateScrollToPage(it, animationSpec = Move.page()) } }
        }
    }) { room ->
        HorizontalPager(pager, Modifier.fillMaxSize(), flingBehavior = settling(pager)) { People(username, if (it == 0) "followers" else "following", PaddingValues(top = room.calculateTopPadding(), bottom = 40.dp)) }
    }
}

/** Who is part of an organisation. */
@Composable
fun MembersScreen(username: String) {
    val nav = LocalNav.current
    Page("Members", onBack = nav::back) { People(username, "members", PaddingValues(top = it.calculateTopPadding(), bottom = 40.dp)) }
}

@Composable
private fun People(username: String, which: String, padding: PaddingValues) {
    val store = LocalStore.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val people = remember { mutableStateListOf<SearchUser>() }
    var next by remember { mutableStateOf<String?>("0") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var closed by remember { mutableStateOf(false) }
    val mine = which == "followers" && store.me?.username.equals(username, true)
    var removing by remember { mutableStateOf<SearchUser?>(null) }

    suspend fun more() {
        if (busy || next == null) return
        busy = true
        problem = null
        runCatching {
            // A page can come back empty, when everyone on it is suspended or blocked.
            do {
                val page = store.api.get<PeoplePage>("/api/users/${enc(username)}/$which?limit=30&cursor=$next")
                val known = people.mapTo(HashSet()) { it.id }
                people += page.items.filter { it.id !in known }
                next = page.nextCursor
                closed = page.closed
            } while (page.items.isEmpty() && next != null)
        }.onFailure { problem = it.friendly() }
        busy = false
    }
    LaunchedEffect(Unit) { more() }

    when {
        closed -> Empty(Icons.Lock, "This list is private", "Only they decide who sees it.", Modifier.padding(padding))
        people.isEmpty() && problem != null -> Failed(problem!!, Modifier.padding(padding)) { scope.launch { more() } }
        people.isEmpty() && next != null -> Spinner(Modifier.padding(padding))
        people.isEmpty() -> Empty(Icons.Users, when (which) { "followers" -> "No followers yet"; "members" -> "No members yet"; else -> "Not following anyone yet" }, "They show up here.", Modifier.padding(padding))
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            itemsIndexed(people, key = { _, u -> u.id }) { i, u ->
                PersonRow(u, if (!mine) null else ({ GlassBtn(Icons.More, "More about ${u.name}") { removing = u } }))
                if (i == people.lastIndex - 8 || i == people.lastIndex) LaunchedEffect(people.size) { more() }
            }
            if (problem != null) item { Failed(problem!!) { scope.launch { more() } } } else if (next != null) item { Spinner() }
        }
    }
    removing?.let { u ->
        MenuSheet(listOf(
            MenuItem("Open profile", Icons.User) { nav.profile(u.username) },
            MenuItem("Remove follower", Icons.Close, danger = true) { store.scope.launch { runCatching { store.removeFollower(u.username) }.onSuccess { people.remove(u); store.say("${u.name} no longer follows you") }.onFailure { store.say(it.friendly()) } } },
        )) { removing = null }
    }
}

/** Who asks to follow your private profile. */
@Composable
fun FollowRequestsScreen() {
    val store = LocalStore.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val people = remember { mutableStateListOf<SearchUser>() }
    var next by remember { mutableStateOf<String?>("0") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    suspend fun more() {
        if (busy || next == null) return
        busy = true
        problem = null
        runCatching { store.api.get<PeoplePage>("/api/profile/follow-requests?limit=30&cursor=$next") }
            .onSuccess { page -> val known = people.mapTo(HashSet()) { it.id }; people += page.items.filter { it.id !in known }; next = page.nextCursor }
            .onFailure { problem = it.friendly() }
        busy = false
    }
    fun answer(u: SearchUser, action: String) {
        val at = people.indexOf(u)
        people.remove(u)
        // The pages behind it move up by one.
        next = next?.toIntOrNull()?.let { (it - 1).coerceAtLeast(0).toString() }
        store.scope.launch {
            runCatching { store.api.send<RequestAnswer>("POST", "/api/users/${enc(u.username)}/request", "action" to action) }
                .onSuccess { r -> store.me?.let { store.updateMe(it.copy(followRequests = r.followRequests, followersCount = it.followersCount + if (r.done && action == "accept") 1 else 0)) } }
                .onFailure { people.add(at.coerceIn(0, people.size), u); store.say(it.friendly()) }
        }
    }
    LaunchedEffect(Unit) { more() }
    Page("Follow requests", onBack = nav::back) { room ->
        val padding = PaddingValues(top = room.calculateTopPadding(), bottom = 40.dp)
        when {
            people.isEmpty() && problem != null -> Failed(problem!!, Modifier.padding(padding)) { scope.launch { more() } }
            people.isEmpty() && next != null && busy -> Spinner(Modifier.padding(padding))
            people.isEmpty() -> Empty(Icons.UserPlus, "No follow requests", if (store.me?.isPrivate == true) "When someone asks to follow you, you decide here." else "Your profile is public, so people follow you without asking.", Modifier.padding(padding))
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                itemsIndexed(people, key = { _, u -> u.id }) { i, u ->
                    Box(Modifier.animateItem()) { PersonRow(u) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassBtn(Icons.Close, "Decline ${u.name}") { answer(u, "decline") }
                            Btn("Accept") { answer(u, "accept") }
                        }
                    } }
                    if (i == people.lastIndex) LaunchedEffect(people.size) { more() }
                }
                if (problem != null) item { Failed(problem!!) { scope.launch { more() } } } else if (next != null) item { Spinner() }
            }
        }
    }
}
