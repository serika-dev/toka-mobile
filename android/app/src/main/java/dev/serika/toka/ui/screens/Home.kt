package dev.serika.toka.ui.screens

import dev.serika.toka.ui.rememberBarHide
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.serika.toka.R
import dev.serika.toka.ui.Avatar
import dev.serika.toka.ui.Btn
import dev.serika.toka.ui.Empty
import dev.serika.toka.ui.GlassBtn
import dev.serika.toka.ui.GlassPage
import dev.serika.toka.ui.GlassSegments
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.Move
import dev.serika.toka.ui.PostFeed
import dev.serika.toka.ui.Reselect
import dev.serika.toka.ui.TAB_ROOM
import dev.serika.toka.ui.glass
import dev.serika.toka.ui.press
import dev.serika.toka.ui.rememberPlace
import dev.serika.toka.data.PostList
import dev.serika.toka.ui.C
import dev.serika.toka.ui.settling
import dev.serika.toka.ui.T
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HomeScreen() {
    val store = LocalStore.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState { 3 }
    val lists = store.feeds
    val states = listOf(rememberLazyListState(), rememberLazyListState(), rememberLazyListState())
    val place = rememberPlace(pager)
    val (hide, hiding) = rememberBarHide()
    LaunchedEffect(pager.currentPage) { hide.show() }

    // Something new in the list being looked at. Several posts at once are one look.
    val shown = lists[pager.settledPage]
    LaunchedEffect(shown, shown.nudges, shown.loaded) {
        delay(400)
        shown.look()
    }

    // Tapping Home again: back to the top, or refresh when already there.
    LaunchedEffect(Unit) {
        Reselect.flow.collect { tab ->
            if (tab != "home") return@collect
            launch { hide.show() }
            val state = states[pager.currentPage]
            if (state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) launch { lists[pager.currentPage].refresh() }
            else {
                if (state.firstVisibleItemIndex > 12) state.scrollToItem(12)
                state.animateScrollToItem(0)
            }
        }
    }

    GlassPage({
        Row(Modifier.graphicsLayer { translationY = -hide.value * 76.dp.toPx(); alpha = 1f - hide.value }.fillMaxWidth().height(60.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            val me = store.me
            val touch = remember { MutableInteractionSource() }
            Box(Modifier.press(touch).size(44.dp).glass().clickable(touch, null) { if (me != null) nav.tab("me") else store.asking = true }, Alignment.Center) {
                if (me != null) Avatar(me.avatar, me.name, 36.dp) else Image(painterResource(R.drawable.logo), "Sign in", Modifier.size(28.dp))
            }
            GlassSegments(listOf("For you", "Following", "Latest"), place, pager.currentPage, Modifier.weight(1f)) { if (it == pager.currentPage) Reselect.fire("home") else scope.launch { pager.animateScrollToPage(it, animationSpec = Move.page()) } }
            GlassBtn(Icons.Settings, "Settings") { nav.go("settings") }
        }
        NewPosts(lists[pager.currentPage], Modifier.fillMaxWidth().padding(top = 66.dp).graphicsLayer { translationY = -hide.value * 58.dp.toPx() }) {
            val list = lists[pager.currentPage]
            val state = states[pager.currentPage]
            scope.launch {
                list.showNewer()
                launch { hide.show() }
                if (state.firstVisibleItemIndex > 12) state.scrollToItem(12)
                state.animateScrollToItem(0)
            }
        }
    }) { room ->
        HorizontalPager(pager, Modifier.fillMaxSize().nestedScroll(hiding), key = { it }, flingBehavior = settling(pager)) { page ->
            if (page == 1 && !store.signedIn) return@HorizontalPager Empty(Icons.Users, "People you follow", "Sign in to follow people and see their posts here.", Modifier.fillMaxSize().padding(top = 160.dp)) { Btn("Sign in") { store.asking = true } }
            PostFeed(
                lists[page], state = states[page], ads = true, padding = PaddingValues(top = room.calculateTopPadding(), bottom = TAB_ROOM),
                empty = {
                    if (page == 0) Empty(Icons.Sparkles, "Nothing here yet", "Be the first to post something.") { Btn("Write a post") { nav.compose() } }
                    else Empty(Icons.Users, "It’s quiet here", "Posts from people you follow show up here.") { Btn("Find people") { nav.tab("explore") } }
                },
            )
        }
    }
}

/** "3 new posts", with who wrote them. Nothing moves until you tap it. */
@Composable
private fun NewPosts(list: PostList, modifier: Modifier, onClick: () -> Unit) {
    val store = LocalStore.current
    // What it said last stays readable while it leaves.
    val last = remember { mutableStateOf(emptyList<String>()) }
    if (list.newer.isNotEmpty()) last.value = list.newer
    Box(modifier, Alignment.Center) {
        AnimatedVisibility(
            list.newer.isNotEmpty(),
            enter = fadeIn(Move.follow()) + scaleIn(Move.lively(), 0.7f) + slideInVertically(Move.lively()) { -it },
            exit = fadeOut(Move.follow()) + scaleOut(Move.page(), 0.85f),
        ) {
            val touch = remember { MutableInteractionSource() }
            val people = last.value.mapNotNull { store.posts[it]?.user }.distinctBy { it.id }.take(3)
            Row(
                Modifier.press(touch).height(40.dp).glass(C.accent, tintAlpha = 0.82f).clickable(touch, null, onClick = onClick).semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 12.dp, end = 16.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Icon(Icons.ArrowUp, null, Modifier.size(16.dp), tint = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy((-7).dp)) { people.forEach { Avatar(it.avatar, it.name, 24.dp, Modifier.border(1.5.dp, C.accent, CircleShape)) } }
                val n = last.value.size
                Text(if (n >= 15) "New posts" else if (n == 1) "1 new post" else "$n new posts", style = T.button, color = Color.White)
            }
        }
    }
}
