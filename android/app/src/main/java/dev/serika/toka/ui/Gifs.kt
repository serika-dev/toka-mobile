package dev.serika.toka.ui

import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.runtime.LaunchedEffect
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import dev.serika.toka.data.gifStill
import dev.serika.toka.data.gifVideo
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The small videos Serika GIFs keeps next to its GIFs: the same picture for a
 * tenth of the size. Each is downloaded once and then plays from the phone.
 */
private object GifFiles {
    private const val KEEP = 120L * 1024 * 1024
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val coming = ConcurrentHashMap<String, CompletableDeferred<File?>>()

    private fun file(context: Context, url: String) = File(File(context.cacheDir, "gifs").apply { mkdirs() }, url.substringAfter("/gifs/").replace('/', '_'))

    fun ready(context: Context, url: String): File? = file(context, url).takeIf { it.length() > 0 }

    suspend fun get(context: Context, http: OkHttpClient, url: String): File? {
        val target = file(context, url)
        if (target.length() > 0) {
            target.setLastModified(System.currentTimeMillis())
            return target
        }
        val mine = CompletableDeferred<File?>()
        val other = coming.putIfAbsent(url, mine)
        if (other != null) return other.await()
        // Finished even when the tile that asked has scrolled away: it'll be back.
        scope.launch {
            mine.complete(
                runCatching {
                    val part = File(target.path + ".part")
                    http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                        if (!r.isSuccessful) throw IOException("${r.code}")
                        part.outputStream().use { r.body.byteStream().copyTo(it) }
                    }
                    part.renameTo(target)
                    trim(target.parentFile!!)
                    target
                }.getOrNull(),
            )
            coming.remove(url)
        }
        return mine.await()
    }

    private fun trim(dir: File) {
        val files = dir.listFiles().orEmpty()
        var size = files.sumOf { it.length() }
        if (size > KEEP) for (f in files.sortedBy { it.lastModified() }) {
            size -= f.length()
            f.delete()
            if (size < KEEP * 3 / 4) break
        }
    }
}

/** Phones only have so many video decoders. The rest show their still picture until one is free. */
private const val MAX_PLAYING = 10
private var playing by mutableIntStateOf(0)

/**
 * A GIF that starts at once: its first frame straight away (8 KB), then the small
 * video of it. Anything that isn't on Serika GIFs plays as the GIF it is.
 */
@Composable
fun GifMotion(url: String, description: String?, modifier: Modifier = Modifier, scale: ContentScale = ContentScale.Crop, onSize: (Int, Int) -> Unit = { _, _ -> }) {
    val video = remember(url) { gifVideo(url) }
    val still = remember(url) { gifStill(url) }
    if (video == null) {
        AsyncImage(url, description, modifier, contentScale = scale, onSuccess = { onSize(it.result.image.width, it.result.image.height) })
        return
    }
    val context = LocalContext.current
    val http = LocalStore.current.api.http
    var moving by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    val file by produceState(GifFiles.ready(context, video), video) { if (value == null) value = GifFiles.get(context, http, video).also { if (it == null) failed = true } }
    var seen by remember { mutableStateOf(false) }
    Box(modifier.onVisibilityChanged(minFractionVisible = 0.45f) { seen = it }) {
        val f = file
        LaunchedEffect(seen) { if (!seen) moving = false }
        // Only what's really in view moves: every playing one costs a decoder and a redraw of the glass over it.
        if (f != null && !failed && seen) {
            var mine by remember { mutableStateOf(false) }
            DisposableEffect(playing < MAX_PLAYING || mine) {
                if (!mine && playing < MAX_PLAYING) {
                    mine = true
                    playing++
                }
                onDispose { }
            }
            DisposableEffect(Unit) { onDispose { if (mine) playing-- } }
            if (mine) Loop(f, Modifier.fillMaxSize(), { moving = true }, { failed = true })
        }
        // Stays on top until the video has drawn something, so there's never a blink.
        if (still != null) AsyncImage(still, description, Modifier.fillMaxSize().graphicsLayer { alpha = if (moving) 0f else 1f }, contentScale = scale, onSuccess = { onSize(it.result.image.width, it.result.image.height) })
        if (failed) AsyncImage(url, description, Modifier.fillMaxSize(), contentScale = scale)
    }
}

/** Plays a file silently and over and over, filling its place. */
@Composable
private fun Loop(file: File, modifier: Modifier, onStart: () -> Unit, onFail: () -> Unit) {
    val player = remember { arrayOfNulls<MediaPlayer>(1) }
    LifecycleResumeEffect(Unit) {
        runCatching { player[0]?.start() }
        onPauseOrDispose { runCatching { player[0]?.pause() } }
    }
    AndroidView(
        { context ->
            TextureView(context).run {
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    private var shape = 0f

                    private fun fit(width: Int, height: Int) {
                        if (shape <= 0f || width == 0 || height == 0) return
                        val view = width.toFloat() / height
                        setTransform(Matrix().apply { setScale(maxOf(1f, shape / view), maxOf(1f, view / shape), width / 2f, height / 2f) })
                    }

                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                        player[0] = MediaPlayer().apply {
                            setSurface(Surface(texture))
                            setVolume(0f, 0f)
                            isLooping = true
                            setOnVideoSizeChangedListener { _, w, h -> if (h > 0) { shape = w.toFloat() / h; fit(this@run.width, this@run.height) } }
                            setOnPreparedListener { it.start() }
                            setOnErrorListener { _, _, _ -> onFail(); true }
                            runCatching { setDataSource(file.path); prepareAsync() }.onFailure { onFail() }
                        }
                    }

                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = fit(width, height)
                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = onStart()
                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        player[0]?.release()
                        player[0] = null
                        return true
                    }
                }
                this
            }
        },
        modifier,
    )
}
