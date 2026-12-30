package dev.serika.toka.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.serika.toka.data.Trend
import dev.serika.toka.data.TrendFace
import dev.serika.toka.data.TrendStory
import dev.serika.toka.data.compact
import dev.serika.toka.ui.Avatar
import dev.serika.toka.ui.C
import dev.serika.toka.ui.Empty
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.RemoteImage
import dev.serika.toka.ui.Spinner
import dev.serika.toka.ui.T
import dev.serika.toka.ui.divider
import dev.serika.toka.ui.press

private val card = RoundedCornerShape(24.dp)

/** What's happening: the first story big, the others below it. */
@Composable
fun Trends(trends: List<Trend>?, padding: PaddingValues, onPick: (String) -> Unit) {
    if (trends == null) return Spinner(Modifier.padding(padding))
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item { Text("What’s happening", Modifier.padding(16.dp, 14.dp), style = T.title) }
        if (trends.isEmpty()) item { Empty(Icons.Trending, "No trends yet", "They show up when several people post about the same thing.") }
        itemsIndexed(trends, key = { _, t -> t.hashtag }) { i, t ->
            if (i == 0 && t.line.isNotEmpty()) TopStory(t) { onPick(t.hashtag) } else Story(i + 1, t) { onPick(t.hashtag) }
        }
        if (trends.any { it.line.isNotEmpty() }) item { ByAi(Modifier.padding(16.dp, 18.dp)) }
    }
}

@Composable
private fun TopStory(t: Trend, onClick: () -> Unit) {
    var broken by remember(t.picture) { mutableStateOf(false) }
    val touch = remember { MutableInteractionSource() }
    val pictured = t.picture != null && !broken
    Box(
        Modifier.padding(horizontal = 14.dp).padding(bottom = 8.dp).press(touch, 0.97f).fillMaxWidth().clip(card).background(C.raised).border(1.dp, C.line, card).clickable(touch, null, onClick = onClick),
        Alignment.BottomStart,
    ) {
        if (pictured) {
            RemoteImage(t.picture, null, Modifier.fillMaxWidth().aspectRatio(1.05f)) { broken = true }
            // Dark enough under the words, whatever the picture is.
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.25f to Color.Transparent, 0.62f to Color(0xB80A0A0F), 1f to Color(0xF20A0A0F))))
        }
        Column(Modifier.padding(18.dp), Arrangement.spacedBy(6.dp)) {
            Above(t, 1, pictured)
            Text(t.hashtag, style = T.title.copy(fontSize = 25.sp, lineHeight = 30.sp, letterSpacing = (-0.6).sp))
            Text(t.line, style = T.body, color = if (pictured) Color(0xFFD3D3DD) else C.muted)
            Numbers(t, if (pictured) Color(0xFF15151D) else C.raised, if (pictured) Color(0xFFC4C4D0) else C.muted)
        }
    }
}

@Composable
private fun Story(place: Int, t: Trend, onClick: () -> Unit) {
    var broken by remember(t.picture) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).divider().padding(16.dp, 16.dp), Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Above(t, place, false)
            Text(t.hashtag, style = T.heading.copy(lineHeight = 23.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (t.line.isNotEmpty()) Text(t.line, style = T.body.copy(fontSize = 14.sp, lineHeight = 20.sp), color = C.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Numbers(t, C.bg, C.muted)
        }
        if (t.picture != null && !broken) RemoteImage(t.picture, null, Modifier.size(84.dp).clip(RoundedCornerShape(16.dp)).background(C.raised)) { broken = true }
    }
}

@Composable
private fun Above(t: Trend, place: Int, onPicture: Boolean) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("$place · ${t.category.ifEmpty { "Trending" }}", style = T.small, color = if (onPicture) Color(0xFFC4C4D0) else C.muted)
    if (t.isNew) Text("New", Modifier.clip(CircleShape).background(if (onPicture) C.accent else C.accentSoft).padding(horizontal = 8.dp, vertical = 1.dp), style = T.small.copy(fontSize = 11.sp, lineHeight = 16.sp, fontWeight = T.name.fontWeight), color = if (onPicture) Color.White else C.accentBright)
}

@Composable
private fun Numbers(t: Trend, behind: Color, color: Color) = Row(Modifier.padding(top = 5.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    if (t.faces.isNotEmpty()) Faces(t.faces, behind)
    val people = if (t.people > 0) " · ${compact(t.people)} ${if (t.people == 1) "person" else "people"}" else ""
    Text("${compact(t.count)} ${if (t.count == 1) "post" else "posts"}$people", style = T.small, color = color, maxLines = 1)
}

/** Some of who's in it, over each other. */
@Composable
private fun Faces(faces: List<TrendFace>, behind: Color) = Row(horizontalArrangement = Arrangement.spacedBy((-9).dp)) {
    for (f in faces.take(3)) Box(Modifier.clip(CircleShape).background(behind).padding(2.dp)) { Avatar(f.avatar, f.name, 22.dp) }
}

@Composable
private fun ByAi(modifier: Modifier = Modifier) = Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Icon(Icons.Sparkles, null, Modifier.size(14.dp), tint = C.faint)
    Text("Written by Serika, Toka’s AI, from public posts. It can be wrong.", style = T.small.copy(fontSize = 12.sp, lineHeight = 17.sp), color = C.faint)
}

/** Above the posts of a trend that was opened. */
@Composable
fun TrendHead(t: TrendStory) = Column(Modifier.fillMaxWidth().divider().padding(16.dp, 14.dp), Arrangement.spacedBy(4.dp)) {
    Text(if (t.category.isEmpty() || t.category == "Trending") "Trending" else "${t.category} · Trending", style = T.small)
    Text(t.topic, style = T.title.copy(fontSize = 22.sp, lineHeight = 27.sp))
    Text(t.line, style = T.body, color = C.muted)
    ByAi(Modifier.padding(top = 4.dp))
}
