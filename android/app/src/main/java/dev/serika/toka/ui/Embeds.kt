package dev.serika.toka.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.serika.toka.BuildConfig
import dev.serika.toka.data.EmbedInfo
import dev.serika.toka.data.VideoEmbed
import dev.serika.toka.data.enc
import kotlin.math.abs
import kotlinx.coroutines.launch

private val infos = HashMap<String, EmbedInfo>()

/** A video link as a card. Nothing of the other site runs until it's tapped; then it plays right here in the app. */
@Composable
fun VideoCard(video: VideoEmbed, modifier: Modifier = Modifier) {
    val store = LocalStore.current
    var info by remember(video.page) { mutableStateOf(infos[video.page]) }
    var broken by remember(video.page) { mutableStateOf(false) }
    val spot = remember { Spot() }
    LaunchedEffect(video.page) {
        if (info == null) runCatching { store.api.get<EmbedInfo>("/api/embeds?url=${enc(video.page)}") }.onSuccess { infos[video.page] = it; info = it }
    }
    val picture = info?.thumbnail ?: video.thumbnail
    Box(
        modifier.then(if (video.vertical) Modifier.widthIn(max = 260.dp) else Modifier).spot(spot).fillMaxWidth().aspectRatio(if (video.vertical) 9f / 16 else 16f / 9)
            .clip(CARD).background(C.raised).clickable { FeedVideo.on = null; EmbedPlayer.play(video, info?.title, spot) },
        Alignment.Center,
    ) {
        if (picture != null && !broken) RemoteImage(picture, info?.title ?: "${video.label} video", Modifier.fillMaxSize()) { broken = true }
        else Text(if (video.live) video.id else video.label, style = T.title, color = Color.White.copy(alpha = 0.8f))
        // Dark where words are, clear where the picture is.
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(0f to Color(0x66000000), 0.3f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color(0xD9000000))) })
        Row(Modifier.align(Alignment.TopStart).padding(10.dp).clip(CircleShape).background(Color(0x99000000)).padding(10.dp, 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (video.live) Box(Modifier.size(7.dp).clip(CircleShape).background(C.like))
            Text(video.label, style = T.small.copy(fontWeight = T.name.fontWeight), color = Color.White)
        }
        Box(Modifier.size(60.dp).clip(CircleShape).background(Color.White), Alignment.Center) { Icon(Icons.PlayFilled, "Play", Modifier.size(24.dp).offset(x = 2.dp), tint = C.bg) }
        info?.let {
            if (it.title != null) Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                Text(it.title, style = T.name, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (it.author != null) Text(it.author, style = T.small, color = Color.White.copy(alpha = 0.72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Plays a video from another site over the app. It grows out of the card that was
 * tapped; pull it down, or go back, to close. Drawn outside the pages, because a
 * web view inside a recording for the glass would be drawn twice.
 */
object EmbedPlayer {
    private class Shown(val video: VideoEmbed, val title: String?, val from: Rect?)

    private var shown by mutableStateOf<Shown?>(null)

    fun play(video: VideoEmbed, title: String?, from: Spot? = null) {
        shown = Shown(video, title, from?.bounds)
    }

    @Composable
    fun Host() {
        val now = shown ?: return
        key(now) { Player(now) }
    }

    @Composable
    private fun Player(s: Shown) {
        val nav = LocalNav.current
        val scope = rememberCoroutineScope()
        val open = remember { Animatable(0f) }
        val pull = remember { Animatable(0f) }
        var closing by remember { mutableStateOf(false) }
        var ready by remember { mutableStateOf(false) }
        var full by remember { mutableStateOf<View?>(null) }
        var end by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
        var home by remember { mutableStateOf(Rect.Zero) }
        LaunchedEffect(Unit) { open.animateTo(1f, spring(0.86f, 380f)) }
        fun close() {
            if (closing) return
            closing = true
            scope.launch {
                open.animateTo(0f, spring(1f, 440f))
                shown = null
            }
        }
        BackHandler { if (full != null) end?.onCustomViewHidden() else close() }

        Box(
            Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = (open.value * (1f - abs(pull.value) / (size.height * 0.7f))).coerceIn(0f, 1f)) }
                .tap { close() }
                .draggable(rememberDraggableState { scope.launch { pull.snapTo(pull.value + it) } }, Orientation.Vertical, onDragStopped = { v ->
                    if (abs(pull.value) > 260f || abs(v) > 1600f) close() else scope.launch { pull.animateTo(0f, Move.lively()) }
                }),
            Alignment.Center,
        ) {
            Box(
                Modifier.then(if (s.video.vertical) Modifier.padding(vertical = 90.dp).aspectRatio(9f / 16) else Modifier.fillMaxWidth().aspectRatio(16f / 9))
                    .onGloballyPositioned { if (open.value > 0.99f || home == Rect.Zero) home = Rect(it.positionInRoot(), androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
                    .graphicsLayer {
                        val p = open.value
                        val from = s.from
                        if (from != null && home != Rect.Zero) {
                            scaleX = lerp(from.width / home.width, 1f, p)
                            scaleY = scaleX
                            translationX = lerp(from.center.x - home.center.x, 0f, p)
                            translationY = lerp(from.center.y - home.center.y, pull.value, p)
                        } else {
                            alpha = p.coerceIn(0f, 1f)
                            translationY = pull.value
                        }
                    }
                    .clip(RoundedCornerShape(16.dp)).background(Color.Black),
                Alignment.Center,
            ) {
                Web(s.video, { ready = true }) { view, callback -> full = view; end = callback }
                // The card's own picture until the player is there.
                if (!ready) {
                    s.video.thumbnail?.let { RemoteImage(it, null, Modifier.fillMaxSize()) }
                    Spinner()
                }
            }
            val chrome = Modifier.graphicsLayer { alpha = ((open.value - 0.6f) / 0.4f).coerceIn(0f, 1f) * (1f - abs(pull.value) / 300f).coerceIn(0f, 1f) }
            Row(Modifier.align(Alignment.TopStart).then(chrome).statusBarsPadding().padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                GlassBtn(Icons.Close, "Close", tint = Color.White) { close() }
                if (s.title != null) Text(s.title, Modifier.weight(1f), style = T.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(
                Modifier.align(Alignment.BottomCenter).then(chrome).navigationBarsPadding().padding(20.dp).glass().clickable { close(); nav.web(s.video.page) }.padding(18.dp, 11.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Icon(Icons.External, null, Modifier.size(16.dp), tint = Color.White)
                Text("Open on ${s.video.label}", style = T.button, color = Color.White)
            }
            full?.let { v -> AndroidView({ FrameLayout(it).apply { (v.parent as? ViewGroup)?.removeView(v); addView(v, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) } }, Modifier.fillMaxSize().background(Color.Black)) }
        }
    }

    @SuppressLint("SetJavaScriptEnabled") // Players need it. The page around them is ours, and there's no bridge into the app.
    @Composable
    private fun Web(video: VideoEmbed, onReady: () -> Unit, onFull: (View?, WebChromeClient.CustomViewCallback?) -> Unit) {
        var web by remember { mutableStateOf<WebView?>(null) }
        DisposableEffect(Unit) { onDispose { web?.run { loadUrl("about:blank"); destroy() } } }
        LifecycleResumeEffect(web) {
            web?.onResume()
            onPauseOrDispose { web?.onPause() }
        }
        AndroidView(
            { context ->
                WebView(context).apply {
                    web = this
                    // Without this a web view counts as "as high as its content", and the page's 100% becomes nothing.
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(AndroidColor.BLACK)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) = onReady()

                        // The player stays; anything that wants to leave it opens in the browser.
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return false
                            if (request.hasGesture() && request.url.scheme == "https") runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            return true
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onShowCustomView(view: View, callback: CustomViewCallback) = onFull(view, callback)
                        override fun onHideCustomView() = onFull(null, null)
                    }
                    // As if the player sat on toka.serika.dev: YouTube and Twitch only play where they know the page.
                    loadDataWithBaseURL(
                        BuildConfig.BASE_URL.toUri().buildUpon().path("/").scheme("https").build().toString().let { if ("toka.serika.dev" in it) it else "https://toka.serika.dev/" },
                        """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="referrer" content="strict-origin-when-cross-origin"><style>html,body,iframe{margin:0;width:100%;height:100%;border:0;background:#000;overflow:hidden}</style><iframe src="${video.player.replace("&", "&amp;").replace("\"", "")}" allow="autoplay; encrypted-media; picture-in-picture; fullscreen" allowfullscreen></iframe>""",
                        "text/html", "utf-8", null,
                    )
                }
            },
            Modifier.fillMaxSize(),
        )
    }
}
