package dev.serika.toka.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.serika.toka.data.Ad
import dev.serika.toka.data.PostList
import dev.serika.toka.data.isAdPosition
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(refreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier, top: Dp = 0.dp, content: @Composable () -> Unit) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        refreshing, onRefresh, modifier.fillMaxSize(), state,
        indicator = { PullToRefreshDefaults.Indicator(state, refreshing, Modifier.align(Alignment.TopCenter).padding(top = top), containerColor = C.raised, color = C.accentBright) },
    ) { content() }
}

/** Ask for the next page well before the end, so scrolling never waits for it. */
@Composable
fun LoadAhead(state: LazyListState, list: PostList) {
    val near by remember(state, list) { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 10 } }
    LaunchedEffect(near, list.ids.size, list.loaded) { if (near && list.ids.isNotEmpty() && list.error == null) list.more() }
}

/** A whole list of posts: cached ones at once, fresh ones when they arrive. */
@Composable
fun PostFeed(
    list: PostList,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    ads: Boolean = false,
    padding: PaddingValues = PaddingValues(),
    refreshable: Boolean = true,
    /** What follows the header is at least this tall (Lanes). */
    least: Dp = 0.dp,
    empty: @Composable () -> Unit,
    header: LazyListScope.() -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var pulled by remember { mutableStateOf(false) }
    // Somewhere down the list it stays as it was; new posts are offered on top.
    LaunchedEffect(list) { if (!list.loaded || !state.canScrollBackward) list.refreshIfStale() }
    LoadAhead(state, list)
    val body = @Composable {
        LazyColumn(Modifier.fillMaxSize(), state, padding) {
            header()
            when {
                // So few that they can be one item, stretched to line up with the page next to it.
                least > 0.dp && list.ended && list.ids.size in 1..7 -> item(key = "few") {
                    Column(Modifier.heightIn(min = least)) {
                        list.ids.forEachIndexed { i, id ->
                            PostRow(id, repostedBy = list.retweetedBy[id], showPinned = list.pins)
                            if (ads && isAdPosition(i)) AdSlot("${list.url}#$i")
                        }
                    }
                }
                list.ids.isNotEmpty() -> {
                    itemsIndexed(list.ids, key = { _, id -> id }, contentType = { _, _ -> "post" }) { i, id ->
                        Column(Modifier.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = tween(140))) {
                            PostRow(id, repostedBy = list.retweetedBy[id], showPinned = list.pins)
                            if (ads && isAdPosition(i)) AdSlot("${list.url}#$i")
                        }
                    }
                    item(key = "more", contentType = "more") {
                        when {
                            list.error != null -> Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { Btn("Try again", look = Look.Outline) { scope.launch { if (list.loaded) list.more() else list.refresh() } } }
                            list.loadingMore -> Spinner()
                            else -> Box(Modifier.heightIn(min = 40.dp))
                        }
                    }
                }
                list.error != null -> item { Box(Modifier.heightIn(min = least)) { Failed(list.error!!) { scope.launch { list.refresh() } } } }
                list.ended -> item { Box(Modifier.heightIn(min = least)) { empty() } }
                else -> item { Box(Modifier.heightIn(min = least)) { PostSkeletons() } }
            }
        }
    }
    if (refreshable) Refreshable(pulled, { pulled = true; scope.launch { list.refresh(); pulled = false } }, modifier, padding.calculateTopPadding()) { body() } else Box(modifier) { body() }
}

@Composable
fun AdSlot(slot: String) {
    val store = LocalStore.current
    var ad by remember(slot) { mutableStateOf<Ad?>(null) }
    var hidden by remember(slot) { mutableStateOf(false) }
    LaunchedEffect(slot, store.ads.placement) { ad = store.ads.load(slot) }
    ad?.let { if (!hidden) AdRow(slot, it) { hidden = true } }
}

@Composable
private fun AdRow(slot: String, ad: Ad, onHide: () -> Unit) {
    val store = LocalStore.current
    val nav = LocalNav.current
    var menu by remember { mutableStateOf(false) }
    var broken by remember { mutableStateOf(false) }
    val card = CARD
    // Counted (and billed) once half of it was on screen for a second.
    val counted = Modifier.onVisibilityChanged(minDurationMs = 1000, minFractionVisible = 0.5f) { if (it) store.ads.viewed(slot, ad) }
    Row(counted.fillMaxWidth().divider().clickable { nav.web(ad.clickUrl) }.padding(16.dp, 12.dp)) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(C.accentSoft), Alignment.Center) { Text((ad.host.ifEmpty { ad.title }).take(1).uppercase(), style = T.name, color = C.accentBright) }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(ad.host.ifEmpty { ad.title }, Modifier.weight(1f, fill = false), style = T.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(" · Sponsored", style = T.small, maxLines = 1)
                }
                Icon(Icons.More, "Ad options", Modifier.size(34.dp).offset(x = 8.dp).clip(CircleShape).clickable { menu = true }.padding(8.dp), tint = C.muted)
            }
            Text(ad.title, style = T.name)
            if (!ad.description.isNullOrBlank()) Text(ad.description, Modifier.padding(top = 2.dp), style = T.body, color = C.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(card).border(1.dp, C.line, card)) {
                if (ad.imageUrl != null && !broken) RemoteImage(ad.imageUrl, null, Modifier.fillMaxWidth().heightIn(max = 340.dp).background(C.raised), ContentScale.Fit) { broken = true }
                Row(Modifier.fillMaxWidth().padding(14.dp, 11.dp), Arrangement.SpaceBetween) {
                    Text(ad.host, Modifier.weight(1f), style = T.small, maxLines = 1)
                    Text("${ad.cta} ↗", style = T.button, color = C.accentBright)
                }
            }
        }
    }
    if (menu) MenuSheet(
        listOf(MenuItem("Hide this ad", Icons.EyeOff, onClick = onHide), MenuItem("About Serika Ads", Icons.Info) { nav.web("https://ads.serika.dev") }),
    ) { menu = false }
}
