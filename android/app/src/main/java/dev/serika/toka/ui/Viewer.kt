package dev.serika.toka.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import coil3.compose.AsyncImage
import dev.serika.toka.data.absolute
import kotlin.math.abs
import kotlinx.coroutines.launch

/** Remembers where a picture is on screen, for the viewer to grow out of. */
class Spot {
    internal var at: LayoutCoordinates? = null
    val bounds: Rect? get() = at?.takeIf { it.isAttached }?.boundsInRoot()?.takeIf { it.width > 1f && it.height > 1f }
}

fun Modifier.spot(spot: Spot) = onGloballyPositioned { spot.at = it }

/**
 * Full-screen pictures. They grow out of the one that was tapped and shrink back
 * into it: swipe between them, pinch or double-tap to zoom, tap or pull to close.
 */
object Viewer {
    private class Shown(val urls: List<String>, val start: Int, val from: Rect?, val video: Boolean = false, val at: Int = 0)

    private var shown by mutableStateOf<Shown?>(null)

    fun show(urls: List<String>, start: Int, from: Spot? = null) {
        if (urls.isNotEmpty()) shown = Shown(urls, start.coerceIn(urls.indices), from?.bounds)
    }

    /** Full screen, going on [at] so many milliseconds. */
    fun play(url: String, from: Spot? = null, at: Int = 0) {
        shown = Shown(listOf(url), 0, from?.bounds, video = true, at = at)
    }

    @Composable
    fun Host() {
        val now = shown ?: return
        key(now) { Pictures(now) }
    }

    @Composable
    private fun Pictures(s: Shown) {
        val scope = rememberCoroutineScope()
        val video = if (s.video) rememberVideo(s.urls[0], s.at) else null
        val pager = rememberPagerState(s.start) { s.urls.size }
        val open = remember { Animatable(0f) }
        val pull = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
        var zoomed by remember { mutableStateOf(false) }
        var closing by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { open.animateTo(1f, spring(0.86f, 380f)) }
        fun close() {
            if (closing) return
            closing = true
            scope.launch {
                open.animateTo(0f, spring(1f, 420f))
                shown = null
            }
        }
        BackHandler { close() }

        Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = (open.value * (1f - abs(pull.value.y) / (size.height * 0.7f))).coerceIn(0f, 1f)) }) {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed && !closing) { page ->
                Picture(s.urls[page], video, s.from.takeIf { page == s.start }, { open.value }, { pull.value }, { zoomed = it }, { if (video != null) video.toggle() else close() }, onPull = { scope.launch { pull.snapTo(pull.value + it) } }) { velocity ->
                    if (abs(pull.value.y) > 260f || abs(velocity) > 1600f) close() else scope.launch { pull.animateTo(Offset.Zero, Move.lively()) }
                }
            }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((open.value - 0.6f) / 0.4f).coerceIn(0f, 1f) * (1f - abs(pull.value.y) / 300f).coerceIn(0f, 1f) }) {
                GlassBtn(Icons.Close, "Close", Modifier.align(Alignment.TopStart).statusBarsPadding().padding(14.dp), tint = Color.White) { close() }
                if (video != null) VideoControls(video)
                if (s.urls.size > 1) Text("${pager.currentPage + 1} / ${s.urls.size}", Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(20.dp).glass().padding(14.dp, 6.dp), style = T.small, color = Color.White)
            }
        }
    }

    @Composable
    private fun Picture(url: String, video: VideoState?, from: Rect?, open: () -> Float, pull: () -> Offset, onZoom: (Boolean) -> Unit, onTap: () -> Unit, onPull: (Offset) -> Unit, onRelease: (Float) -> Unit) {
        val scope = rememberCoroutineScope()
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        var shape by remember { mutableFloatStateOf(from?.let { it.width / it.height } ?: 1f) }
        val outline = remember { Path() }

        fun set(s: Float, o: Offset, width: Int, height: Int) {
            scale = s.coerceIn(1f, 5f)
            val (x, y) = width * (scale - 1) / 2 to height * (scale - 1) / 2
            offset = Offset(o.x.coerceIn(-x, x), o.y.coerceIn(-y, y))
            onZoom(scale > 1.01f)
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = if (video != null) null else { tap ->
                            val (s0, o0) = scale to offset
                            val s1 = if (scale > 1f) 1f else 2.6f
                            // Towards what was tapped.
                            val o1 = if (s1 == 1f) Offset.Zero else Offset(size.width / 2f - tap.x, size.height / 2f - tap.y) * (s1 - 1f)
                            scope.launch { animate(0f, 1f, animationSpec = spring(0.9f, 420f)) { t, _ -> set(lerp(s0, s1, t), lerp(o0, o1, t), size.width, size.height) } }
                        },
                        onTap = { onTap() },
                    )
                }
                .pointerInput(Unit) {
                    val tracker = VelocityTracker()
                    detectVerticalDragGestures(
                        onDragStart = { tracker.resetTracking() },
                        onDragEnd = { if (scale <= 1f) onRelease(tracker.calculateVelocity().y) },
                        onDragCancel = { if (scale <= 1f) onRelease(0f) },
                    ) { change, _ ->
                        tracker.addPointerInputChange(change)
                        if (scale <= 1f) onPull(change.position - change.previousPosition)
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            // One finger on an unzoomed picture is a swipe or a pull.
                            if (scale > 1f || event.changes.count { it.pressed } > 1) {
                                val zoom = event.calculateZoom()
                                val next = (scale * zoom).coerceIn(1f, 5f)
                                val centre = event.calculateCentroid().let { if (it == Offset.Unspecified) Offset.Zero else it - Offset(size.width / 2f, size.height / 2f) }
                                set(next, centre + (offset - centre) * (next / scale) + event.calculatePan(), size.width, size.height)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .drawWithContent {
                    // Cropped to the tile it came from, opening up as it grows.
                    val p = open()
                    if (from == null || p >= 0.999f) drawContent() else {
                        val r = lerp(from, Rect(Offset.Zero, size), p.coerceIn(0f, 1f))
                        outline.reset()
                        outline.addRoundRect(RoundRect(r.translate(pull() * p), CornerRadius(16.dp.toPx() * (1f - p.coerceIn(0f, 1f)))))
                        clipPath(outline) { this@drawWithContent.drawContent() }
                    }
                },
        ) {
            val moving = Modifier.fillMaxSize().graphicsLayer {
                    val p = open()
                    val drag = pull()
                    val shrink = 1f - (abs(drag.y) / size.height * 0.5f).coerceAtMost(0.35f)
                    if (from == null) {
                        alpha = p.coerceIn(0f, 1f)
                        scaleX = scale * shrink * lerp(0.9f, 1f, p)
                        translationX = offset.x + drag.x
                        translationY = offset.y + drag.y
                    } else {
                        val fit = if (size.width / size.height > shape) Size(size.height * shape, size.height) else Size(size.width, size.width / shape)
                        scaleX = lerp(maxOf(from.width / fit.width, from.height / fit.height), scale * shrink, p)
                        val home = from.center - Offset(size.width / 2, size.height / 2)
                        translationX = lerp(home.x, offset.x + drag.x, p)
                        translationY = lerp(home.y, offset.y + drag.y, p)
                    }
                    scaleY = scaleX
                }
            if (video != null) VideoSurface(video, url, shape, moving) { shape = it } else AsyncImage(
                absolute(url), "Picture", moving, contentScale = ContentScale.Fit,
                onSuccess = { val i = it.result.image; if (i.height > 0) shape = i.width.toFloat() / i.height },
            )
        }
    }
}
