package dev.serika.toka.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectTapGestures
import dev.serika.toka.data.Media
import kotlinx.coroutines.delay

/** The one video playing in a feed. Another one, full screen, or scrolling away stops it. */
object FeedVideo {
    var on by mutableStateOf<Spot?>(null)
}

/** A video in a post: tap to play it where it is, and once more to pause. The corner opens it full screen. */
@Composable
fun InlineVideo(item: Media, spot: Spot, modifier: Modifier, onSize: (Int, Int) -> Unit) {
    val frame = rememberFrame(item.url)
    LaunchedEffect(frame) { if (frame != null) onSize(frame.width, frame.height) }
    val here = FeedVideo.on === spot
    Box(
        modifier.background(C.raised).onVisibilityChanged(minFractionVisible = 0.35f) { if (!it && FeedVideo.on === spot) FeedVideo.on = null },
        Alignment.Center,
    ) {
        if (here) Playing(item.url, spot, if (frame != null) frame.width.toFloat() / frame.height else 16f / 9) else {
            if (frame != null) Image(frame, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().clickable(onClickLabel = "Play") { FeedVideo.on = spot }, Alignment.Center) {
                Box(Modifier.size(56.dp).glass(tintAlpha = 0.6f), Alignment.Center) { Icon(Icons.PlayFilled, "Play video", Modifier.size(22.dp).offset(x = 1.5.dp), tint = Color.White) }
            }
        }
    }
}

@Composable
private fun BoxScope.Playing(url: String, spot: Spot, start: Float) {
    val video = rememberVideo(url)
    var shape by remember { mutableFloatStateOf(start) }
    var now by remember { mutableIntStateOf(0) }
    var controls by remember { mutableStateOf(true) }
    LaunchedEffect(video) { while (true) { now = video.position; delay(200) } }
    // Out of the way while it plays.
    LaunchedEffect(controls, video.playing) { if (controls && video.playing) { delay(2_500); controls = false } }
    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) { VideoSurface(video, url, shape, Modifier.fillMaxSize()) { shape = it } }
    val touch = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize().clickable(touch, null, onClickLabel = if (video.playing) "Pause" else "Play") { video.toggle(); controls = true })
    if (!video.playing && video.ready) Icon(Icons.PlayFilled, null, Modifier.size(30.dp).offset(x = 2.dp), tint = Color.White)
    val share = if (video.length > 0) now / video.length.toFloat() else 0f
    if (!controls && video.playing) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).drawBehind { drawRect(Color.White, size = Size(size.width * share, size.height)) })
    else Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000)))).padding(start = 14.dp, end = 4.dp, top = 12.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Text(left(video.length - now), style = T.small, color = Color.White)
        Box(
            Modifier.weight(1f).height(40.dp).pointerInput(video) { detectTapGestures { video.seek(it.x / size.width); controls = true } }.drawBehind {
                val h = 4.dp.toPx()
                val top = Offset(0f, (size.height - h) / 2)
                drawRoundRect(Color.White.copy(alpha = 0.3f), top, Size(size.width, h), CornerRadius(h))
                drawRoundRect(Color.White, top, Size((size.width * share).coerceAtLeast(h), h), CornerRadius(h))
            },
        )
        IconBtn(Icons.Expand, "Full screen", tint = Color.White, size = 18.dp) {
            val at = video.position
            FeedVideo.on = null
            Viewer.play(url, spot, at)
        }
    }
}

/** What's left of it, like "1:05". */
fun left(ms: Int): String = (ms.coerceAtLeast(0) / 1000).let { "%d:%02d".format(it / 60, it % 60) }
