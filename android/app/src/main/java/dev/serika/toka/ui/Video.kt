package dev.serika.toka.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.util.LruCache
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.serika.toka.data.absolute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request

private val frames = LruCache<String, ImageBitmap>(24)
private val twoAtATime = Semaphore(2)

/** A video's first frame, read without downloading the rest of it. */
@Composable
fun rememberFrame(url: String): ImageBitmap? {
    val frame by produceState(frames[url], url) {
        if (value != null) return@produceState
        value = twoAtATime.withPermit {
            withContext(Dispatchers.IO) {
                val reader = MediaMetadataRetriever()
                runCatching {
                    reader.setDataSource(absolute(url), emptyMap())
                    val bitmap = reader.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    bitmap?.let { b ->
                        val small = if (b.width > 1080) android.graphics.Bitmap.createScaledBitmap(b, 1080, b.height * 1080 / b.width, true) else b
                        small.asImageBitmap()
                    }
                }.getOrNull().also { runCatching { reader.release() } }
            }
        }?.also { frames.put(url, it) }
    }
    return frame
}

/** Plays one video in a texture, so it can shrink, slide and fade like a picture. */
@Stable
class VideoState(private val context: Context, private val url: String, private val from: Int = 0) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val sound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(sound).build()
    private var player: MediaPlayer? = null

    var playing by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    var drawn by mutableStateOf(false)
        internal set
    var failed by mutableStateOf(false)
        internal set
    var length by mutableIntStateOf(0)
        private set
    val position get() = if (ready) player?.currentPosition ?: 0 else 0

    fun start(surface: Surface, onShape: (Float) -> Unit) {
        player = MediaPlayer().apply {
            setAudioAttributes(sound)
            setSurface(surface)
            isLooping = true
            setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) onShape(w.toFloat() / h) }
            setOnPreparedListener {
                ready = true
                length = it.duration
                if (from in 1 until length) it.seekTo(from.toLong(), MediaPlayer.SEEK_CLOSEST)
                play()
            }
            setOnErrorListener { _, _, _ -> failed = true; true }
            runCatching {
                setDataSource(context, absolute(url)!!.toUri())
                prepareAsync()
            }.onFailure { failed = true }
        }
    }

    fun play() {
        if (!ready) return
        audio.requestAudioFocus(focus)
        player?.start()
        playing = true
    }

    fun pause() {
        if (playing) player?.pause()
        playing = false
    }

    fun toggle() = if (playing) pause() else play()

    fun seek(share: Float) {
        if (ready) player?.seekTo((share.coerceIn(0f, 1f) * length).toLong(), MediaPlayer.SEEK_CLOSEST)
    }

    fun stop() {
        player?.release()
        player = null
        ready = false
        playing = false
        audio.abandonAudioFocusRequest(focus)
    }
}

@Composable
fun rememberVideo(url: String, from: Int = 0): VideoState {
    val context = LocalContext.current
    val state = remember(url) { VideoState(context.applicationContext, url, from) }
    DisposableEffect(state) { onDispose { state.stop() } }
    LifecycleResumeEffect(state) { onPauseOrDispose { state.pause() } }
    return state
}

@Composable
fun VideoSurface(video: VideoState, url: String, shape: Float, modifier: Modifier, onShape: (Float) -> Unit) {
    val http = LocalStore.current.api.http
    // The player keeps retrying a file that's gone for half a minute; asking first is quicker.
    LaunchedEffect(url) {
        val status = withContext(Dispatchers.IO) { runCatching { http.newCall(Request.Builder().url(absolute(url)!!).head().build()).execute().use { it.code } }.getOrDefault(0) }
        if (status in listOf(401, 403, 404, 410)) video.failed = true
    }
    Box(modifier, Alignment.Center) {
        val fit = Modifier.aspectRatio(shape)
        AndroidView(
            { context ->
                TextureView(context).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = video.start(Surface(texture), onShape)
                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
                            if (video.playing) video.drawn = true
                        }

                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                            video.stop()
                            return true
                        }
                    }
                }
            },
            fit,
        )
        // Its first frame, until the video itself is moving.
        if (!video.drawn) rememberFrame(url)?.let { Image(it, null, fit, contentScale = ContentScale.Crop) }
        if (video.failed) Text("This video isn’t available any more", style = T.body, color = Color.White) else if (!video.ready) Spinner()
    }
}

/** Time and a bar to drag, in glass. */
@Composable
fun BoxScope.VideoControls(video: VideoState) {
    var now by remember { mutableIntStateOf(0) }
    var held by remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(video) { while (true) withFrameMillis { now = video.position } }
    val share = { if (held >= 0f) held else if (video.length > 0) now / video.length.toFloat() else 0f }
    fun clock(ms: Int) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
    Row(
        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(14.dp).widthIn(max = 560.dp).fillMaxWidth().height(54.dp).glass().padding(start = 6.dp, end = 18.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        IconBtn(if (video.playing) Icons.Pause else Icons.Play, if (video.playing) "Pause" else "Play", tint = Color.White, size = 20.dp) { video.toggle() }
        Box(
            Modifier.weight(1f).height(44.dp)
                .pointerInput(video) { detectTapGestures { video.seek(it.x / size.width) } }
                .pointerInput(video) {
                    detectHorizontalDragGestures(
                        onDragStart = { held = it.x / size.width },
                        onDragEnd = { video.seek(held); held = -1f },
                        onDragCancel = { held = -1f },
                    ) { change, _ ->
                        change.consume()
                        held = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
                }
                .drawBehind {
                    val h = (if (held >= 0f) 8.dp else 5.dp).toPx()
                    val top = Offset(0f, (size.height - h) / 2)
                    drawRoundRect(Color.White.copy(alpha = 0.22f), top, Size(size.width, h), CornerRadius(h))
                    drawRoundRect(Color.White, top, Size((size.width * share()).coerceAtLeast(h), h), CornerRadius(h))
                },
        )
        Text("${clock(if (held >= 0f) (held * video.length).toInt() else now)} / ${clock(video.length)}", style = T.small, color = Color.White)
    }
}
