package dev.serika.toka.ui.screens

import kotlinx.coroutines.launch
import dev.serika.toka.ui.press
import dev.serika.toka.ui.IconBtn
import dev.serika.toka.ui.GifMotion
import dev.serika.toka.ui.Failed
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.serika.toka.data.CustomEmoji
import dev.serika.toka.data.Gif
import dev.serika.toka.data.friendly
import dev.serika.toka.ui.C
import dev.serika.toka.ui.Empty
import dev.serika.toka.ui.Field
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.Sheet
import dev.serika.toka.ui.Spinner
import dev.serika.toka.ui.T
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private val MOODS = listOf("Happy", "Love", "Funny", "Dance", "Crying", "Angry", "Shocked", "Blush", "Smile", "Cute", "Cat", "Meme", "Yes", "Hug", "Wave", "Sad")

/** Serika GIFs, all moving. Trending is there the moment it opens; searches keep what's on screen until the new ones are in. */
@Composable
fun GifSheet(onDismiss: () -> Unit, onPick: (Gif) -> Unit) = Sheet(onDismiss) {
    val store = LocalStore.current
    val haptics = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val state = rememberLazyStaggeredGridState()
    var query by remember { mutableStateOf("") }
    var mine by remember { mutableStateOf(false) }
    val key = if (query.isNotBlank()) "q:${query.trim().lowercase()}" else if (mine) "favorites" else "trending"
    var list by remember { mutableStateOf(store.gifs.known("trending")) }
    var shown by remember { mutableStateOf("trending") }
    var problem by remember { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    val stars = remember { mutableStateListOf<String>() }

    LaunchedEffect(key, tries) {
        problem = null
        val known = store.gifs.known(key)
        if (known != null) {
            list = known
            if (shown != key) state.scrollToItem(0)
            shown = key
            if (key != "favorites" && System.currentTimeMillis() - known.at < 5 * 60_000) return@LaunchedEffect
        } else if (query.isNotBlank()) delay(200)
        try {
            val fresh = store.gifs.load(key)
            list = fresh
            if (shown != key) state.scrollToItem(0)
            shown = key
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (known == null) problem = e.friendly()
        }
    }
    LaunchedEffect(Unit) { runCatching { store.gifs.load("favorites") }.onSuccess { stars.addAll(it.gifs.map(Gif::id)) } }
    val near by remember { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 10 } }
    LaunchedEffect(near, list) {
        val now = list ?: return@LaunchedEffect
        if (!near || more || now.next == null || shown != key) return@LaunchedEffect
        more = true
        runCatching { store.gifs.load(key, now) }.onSuccess { if (shown == key) list = it }
        more = false
    }
    LaunchedEffect(state.isScrollInProgress) { if (state.isScrollInProgress) keyboard?.hide() }

    Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
        Field(query, { query = it }, "Search Serika GIFs", Modifier.padding(horizontal = 14.dp), Icons.Search, round = true, trailing = if (query.isEmpty()) null else ({ IconBtn(Icons.Close, "Clear", Modifier.size(38.dp), C.muted, 17.dp) { query = "" } }))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(7.dp)) {
            Chip("Trending", Icons.Trending, key == "trending") { query = ""; mine = false }
            Chip("Starred", Icons.Star, key == "favorites") { query = ""; mine = true }
            for (m in MOODS) Chip(m, null, query.trim().equals(m, true)) { query = if (query.trim().equals(m, true)) "" else m }
        }
        val gifs = list?.gifs
        when {
            problem != null -> Failed(problem!!) { tries++ }
            gifs == null -> Spinner()
            gifs.isEmpty() && shown == key -> Empty(if (mine && query.isBlank()) Icons.Star else Icons.Search, if (mine && query.isBlank()) "No starred GIFs yet" else "No GIFs found", if (mine && query.isBlank()) "Press and hold a GIF to keep it here and in SerikaCord." else "Try another word.")
            else -> {
                val dim by animateFloatAsState(if (shown == key) 1f else 0.45f, label = "dim")
                LazyVerticalStaggeredGrid(StaggeredGridCells.Fixed(2), Modifier.fillMaxSize().graphicsLayer { alpha = dim }.clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)), state, PaddingValues(10.dp, 0.dp, 10.dp, 20.dp), verticalItemSpacing = 7.dp, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    items(gifs, key = { it.id }) { g ->
                        val touch = remember { MutableInteractionSource() }
                        val starred = g.id in stars
                        Box(
                            Modifier.press(touch, 0.95f).fillMaxWidth().aspectRatio((g.width.toFloat() / g.height.coerceAtLeast(1)).coerceIn(0.55f, 2.2f)).clip(RoundedCornerShape(16.dp)).background(C.raised)
                                .combinedClickable(touch, null, onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (starred) stars.remove(g.id) else stars.add(g.id)
                                    scope.launch { runCatching { store.gifs.star(g, !starred) }.onSuccess { store.say(if (starred) "Removed from starred" else "Starred") }.onFailure { if (starred) stars.add(g.id) else stars.remove(g.id); store.say(it.friendly()) } }
                                }) { onPick(g) },
                        ) {
                            GifMotion(g.url, g.title, Modifier.fillMaxSize())
                            if (starred) Icon(Icons.Star, "Starred", Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp).clip(CircleShape).background(Color(0x99000000)).padding(5.dp), tint = Color(0xFFFCD34D))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Chip(label: String, icon: ImageVector?, on: Boolean, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (on) C.accent else Color.White.copy(alpha = 0.08f), label = "chip")
    Row(Modifier.press(touch, 0.93f).clip(CircleShape).background(fill).clickable(touch, null, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(15.dp), tint = Color.White)
        Text(label, style = T.button, color = if (on) Color.White else C.text)
    }
}

/** The emoji of the viewer's SerikaCord servers. (Standard ones are on the phone's own keyboard.) */
@Composable
fun EmojiSheet(onDismiss: () -> Unit, onPick: (CustomEmoji) -> Unit) = Sheet(onDismiss) {
    val store = LocalStore.current
    var query by remember { mutableStateOf("") }
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        store.loadEmojis()
        waited = true
    }
    Column(Modifier.fillMaxWidth().fillMaxHeight(0.7f)) {
        Field(query, { query = it }, "Search SerikaCord emojis", Modifier.padding(horizontal = 14.dp), Icons.Search, round = true)
        val groups = store.emojiGroups
        val shown = remember(groups, query) {
            val q = query.trim().replace(Regex("[:\\s]+"), "")
            groups?.map { g -> g to if (q.isEmpty()) g.emojis else g.emojis.filter { it.name.contains(q, true) } }?.filter { it.second.isNotEmpty() }
        }
        when {
            shown == null -> if (waited) Empty(Icons.Offline, "Couldn’t reach SerikaCord", "Try again in a moment.") else Spinner()
            shown.isEmpty() -> Empty(Icons.Smile, if (query.isBlank()) "No SerikaCord emojis yet" else "No emojis found", if (query.isBlank()) "Join a SerikaCord server that has its own emojis." else null)
            else -> LazyVerticalGrid(GridCells.Adaptive(46.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp, 4.dp, 14.dp, 28.dp)) {
                for ((group, emojis) in shown) {
                    item(key = group.id, span = { GridItemSpan(maxLineSpan) }) { Text(group.name, Modifier.padding(4.dp, 12.dp, 4.dp, 4.dp), style = T.small.copy(fontWeight = T.name.fontWeight)) }
                    items(emojis, key = { it.id }) { e ->
                        Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).clickable { onPick(e) }, Alignment.Center) { AsyncImage(e.url, e.name, Modifier.size(30.dp), contentScale = ContentScale.Fit) }
                    }
                }
            }
        }
    }
}
