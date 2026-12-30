package dev.serika.toka.ui.screens

import dev.serika.toka.ui.audienceName
import dev.serika.toka.ui.AudienceSheet
import androidx.compose.runtime.toMutableStateList
import dev.serika.toka.data.findVideo
import dev.serika.toka.ui.VideoCard
import dev.serika.toka.ui.GifView
import dev.serika.toka.ui.MediaGrid
import dev.serika.toka.ui.withoutLinks
import dev.serika.toka.ui.linkedImages
import dev.serika.toka.ui.Reselect
import dev.serika.toka.ui.GifMotion
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import dev.serika.toka.ui.insert
import dev.serika.toka.ui.draftSaver
import dev.serika.toka.ui.EmojiField
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import dev.serika.toka.ui.keepSideways
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.serika.toka.data.Api
import dev.serika.toka.data.ApiException
import dev.serika.toka.data.Gif
import dev.serika.toka.data.MAX_POST
import dev.serika.toka.data.Post
import dev.serika.toka.data.friendly
import dev.serika.toka.data.visibleLength
import dev.serika.toka.ui.Avatar
import dev.serika.toka.ui.Btn
import dev.serika.toka.ui.C
import dev.serika.toka.ui.Confirm
import dev.serika.toka.ui.Field
import dev.serika.toka.ui.GlassBtn
import dev.serika.toka.ui.IconBtn
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.MentionBar
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.QuoteCard
import dev.serika.toka.ui.RichText
import dev.serika.toka.ui.T
import dev.serika.toka.ui.divider
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
private data class Created(val tweet: Post? = null, val reply: Post? = null, val post: Post? = null)

@Serializable
data class Uploaded(val media: List<Item> = emptyList()) {
    @Serializable
    data class Item(val id: String = "", val url: String = "")
}

private const val MAX_IMAGE = 5 * 1024 * 1024
private const val MAX_VIDEO = 100L * 1024 * 1024
private val AS_IS = setOf("image/jpeg", "image/png", "image/gif", "image/webp")
private val VIDEOS = setOf("video/mp4", "video/webm", "video/ogg")

/** Read a picked photo. Photos over the limit (or in a format Toka doesn't take) are scaled to a good JPEG. */
private fun prepare(context: Context, uri: Uri): Pair<String, ByteArray> {
    val type = context.contentResolver.getType(uri).orEmpty()
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Could not read that file")
    if (type in AS_IS && bytes.size <= MAX_IMAGE) return type to bytes
    if (type.startsWith("video/")) throw dev.serika.toka.data.ApiException(0, "Only MP4, WebM and Ogg videos work")
    if (android.os.Build.VERSION.SDK_INT < 28) throw dev.serika.toka.data.ApiException(0, "Pictures can be up to 5 MB")
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > 2560) decoder.setTargetSize(info.size.width * 2560 / longest, info.size.height * 2560 / longest)
    }
    return "image/jpeg" to ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
}

/** Again when the connection or the server hiccups, not when the answer is no. */
private suspend fun <T> patiently(run: suspend () -> T): T {
    var tries = 0
    while (true) {
        try {
            return run()
        } catch (e: IOException) {
            val status = (e as? dev.serika.toka.data.ApiException)?.status ?: 0
            if (status in 400..499 && status != 408 && status != 429 || tries >= 4) throw e
            delay(500L shl tries++)
        }
    }
}

@Serializable
private data class VideoStart(val id: String = "", val partSize: Int = 0, val parts: Int = 0)

/** Piece by piece, so a bad moment on the train costs one piece and not the whole video, and never all of it in memory. */
private suspend fun Api.uploadVideo(context: Context, uri: Uri, type: String, size: Long, sent: (Long) -> Unit): Uploaded.Item {
    val start = parse<VideoStart>(call("POST", "/api/upload/video", """{"type":"$type","size":$size}""".toRequestBody("application/json".toMediaType())))
    val path = "/api/upload/video/${start.id}"
    try {
        withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri) ?: throw IOException("Could not read that file") }.use { file ->
            for (n in 1..start.parts) {
                val piece = ByteArray(minOf(start.partSize.toLong(), size - (n - 1L) * start.partSize).toInt())
                withContext(Dispatchers.IO) { java.io.DataInputStream(file).readFully(piece) }
                patiently { call("PUT", "$path?part=$n", piece.toRequestBody("application/octet-stream".toMediaType())) }
                sent(piece.size.toLong())
            }
        }
        return parse<Uploaded>(patiently { call("POST", path, ByteArray(0).toRequestBody()) }).media.first()
    } catch (e: Exception) {
        withContext(NonCancellable) { runCatching { withTimeout(5_000) { call("DELETE", path, null) } } }
        throw e
    }
}

/** How big a picked file is. Some apps don't say, so then it's counted. */
private fun sizeOf(context: Context, uri: Uri): Long =
    runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()?.takeIf { it > 0 }
        ?: context.contentResolver.openInputStream(uri)?.use { s -> val b = ByteArray(1 shl 16); var n = 0L; while (true) { val r = s.read(b); if (r < 0) break; n += r }; n }
        ?: throw IOException("Could not read that file")

/** One request per file, videos in pieces, in the same order. [progress] goes from 0 to 1. */
suspend fun Api.upload(context: Context, uris: List<Uri>, progress: (Float) -> Unit = {}): List<Uploaded.Item> {
    val files = withContext(Dispatchers.IO) { uris.map { Triple(it, context.contentResolver.getType(it).orEmpty(), sizeOf(context, it)) } }
    if (files.any { (_, type, size) -> type in VIDEOS && size > MAX_VIDEO }) throw dev.serika.toka.data.ApiException(0, "Videos can be up to 100 MB")
    val total = files.sumOf { it.third }.coerceAtLeast(1)
    var sent = 0L
    val count = { n: Long -> sent += n; progress((sent.toFloat() / total).coerceAtMost(1f)) }
    return files.mapIndexed { i, (uri, type, size) ->
        if (type in VIDEOS) uploadVideo(context, uri, type, size, count)
        else {
            val body = withContext(Dispatchers.IO) {
                val (kind, bytes) = prepare(context, uri)
                MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("files", "upload-$i.${kind.substringAfter('/')}", bytes.toRequestBody(kind.toMediaType())).build()
            }
            parse<Uploaded>(call("POST", "/api/upload", body)).media.first().also { count(size) }
        }
    }
}

/** Write a post, a reply or a quote, or edit one. */
@Composable
fun ComposeScreen(replyTo: String?, quote: String?, edit: String?, start: String = "") {
    val store = LocalStore.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val target = (replyTo ?: quote)?.let { store.posts[it] }
    val editing = edit?.let { store.posts[it] }
    val drafts = store.drafts
    // A GIF or picture that's a link shows as itself, not as its address.
    val linked = remember { editing?.takeIf { it.mediaFiles.isEmpty() && it.gifUrl == null }?.let { linkedImages(it.content) }.orEmpty() }
    val links = remember { linked.toMutableStateList() }
    val original = remember { editing?.let { drafts.fromTokens(withoutLinks(it.content, linked), it.customEmojis) }.orEmpty() }

    var text by rememberSaveable(stateSaver = draftSaver(drafts)) { (original + start).let { mutableStateOf(TextFieldValue(it, TextRange(it.length))) } }
    val files = remember { mutableStateListOf<Uri>() }
    var gif by remember { mutableStateOf<Gif?>(null) }
    val poll = remember { mutableStateListOf<String>() }
    var pollHours by remember { mutableIntStateOf(24) }
    var sensitive by remember { mutableStateOf(false) }
    // What they always want, until they choose something for this one.
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val audience = chosen ?: store.me?.replyAudience ?: "everyone"
    var busy by remember { mutableStateOf(false) }
    // How much of what's attached is up, in percent, while a video is on its way.
    var uploaded by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var panel by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf(false) }
    // Something private of theirs is in it: what, and the media that is up already.
    var asking by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    val focus = remember { FocusRequester() }

    val media = files.isNotEmpty() || gif != null
    val content = (listOf(drafts.toTokens(text.text.trim())) + links).filter { it.isNotEmpty() }.joinToString(" ")
    val left = MAX_POST - visibleLength(content)
    val keepsMedia = editing != null && (editing.mediaFiles.isNotEmpty() || editing.gifUrl != null)
    val pollReady = poll.isEmpty() || (poll.count { it.isNotBlank() } >= 2 && content.isNotEmpty())
    val ready = !busy && left >= 0 && (content.isNotEmpty() || media || keepsMedia) && pollReady && (editing == null || text.text != original || links.size != linked.size)
    val dirty = text.text.trim() != (original + start).trim() || links.size != linked.size || media || poll.any { it.isNotBlank() }

    fun leave() {
        if (dirty && !busy) discard = true else nav.back()
    }

    /** `confirmed`: they were asked and want to post it; the media that went up before that. */
    fun send(confirmed: List<String>? = null) {
        if (!ready) return
        busy = true
        error = null
        // The store's scope: it still sends if the screen goes away.
        store.scope.launch {
            var ids = confirmed.orEmpty()
            try {
                if (editing != null) {
                    val r = store.api.send<Created>("PUT", "${editing.api}/edit", "content" to content, "askPrivate" to true, "confirmed" to (confirmed != null))
                    r.post?.let { store.put(listOf(it)) }
                    store.say("Post updated")
                } else {
                    if (confirmed == null) ids = store.api.upload(context.applicationContext, files.toList()) { uploaded = (it * 100).toInt().takeIf { p -> p < 100 && files.any { f -> context.contentResolver.getType(f) in VIDEOS } } }.map { it.id }
                    val path = when {
                        replyTo != null -> "${target?.api ?: "/api/tweets/$replyTo"}/replies"
                        quote != null -> "/api/tweets/$quote/quote"
                        else -> "/api/tweets"
                    }
                    val r = store.api.send<Created>(
                        "POST", path, "content" to content, "relatedMedia" to ids, "gifUrl" to gif?.url, "sensitive" to (media && sensitive), "replyAudience" to audience.takeIf { replyTo == null },
                        "askPrivate" to true, "confirmed" to (confirmed != null),
                        "poll" to if (poll.isEmpty()) null else mapOf("options" to poll.map { it.trim() }.filter { it.isNotEmpty() }, "durationMinutes" to pollHours * 60),
                    )
                    (r.reply ?: r.tweet)?.let(store::created)
                    store.say(if (replyTo != null) "Reply sent" else "Posted")
                    if (replyTo == null) Reselect.fire("home")
                }
                nav.back()
            } catch (e: Exception) {
                if ((e as? ApiException)?.code == "PRIVATE_INFO") asking = e.friendly() to ids else error = e.friendly("Could not post. Try again.")
                busy = false
                uploaded = null
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(4)) { picked ->
        files.addAll(picked.take(4 - files.size))
        if (files.isNotEmpty()) {
            gif = null
            poll.clear()
        }
    }

    BackHandler { if (panel != null) panel = null else leave() }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        store.loadEmojis()
        store.gifs.warm()
    }

    Column(Modifier.fillMaxSize().background(C.bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            GlassBtn(Icons.Close, "Close", onClick = ::leave)
            Btn(uploaded?.let { "$it%" } ?: if (editing != null) "Save" else if (replyTo != null) "Reply" else "Post", Modifier, enabled = ready, busy = busy && uploaded == null) { send() }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (replyTo != null && target != null) Row(Modifier.padding(bottom = 14.dp), Arrangement.spacedBy(12.dp)) {
                Avatar(target.user.avatar, target.user.name, 42.dp)
                Column {
                    Text("${target.user.name}  @${target.user.username}", style = T.name, maxLines = 1)
                    RichText(target.content, Modifier.padding(top = 2.dp), target.customEmojis, color = C.muted, maxLines = 4)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar(store.me?.avatar, store.me?.name.orEmpty(), 42.dp)
                Column(Modifier.weight(1f).padding(top = 8.dp)) {
                    EmojiField(
                        text, { if (!busy) text = it }, if (replyTo != null) "Post your reply" else if (quote != null) "Add a comment" else "What’s happening?",
                        Modifier.fillMaxWidth().focusRequester(focus), T.large,
                    )
                    val row = rememberScrollState()
                    if (files.isNotEmpty()) Row(Modifier.padding(top = 14.dp).keepSideways(row).horizontalScroll(row), Arrangement.spacedBy(10.dp)) {
                        for (uri in files.toList()) Picked(uri) { files.remove(uri) }
                    }
                    gif?.let { g ->
                        Box(Modifier.padding(top = 14.dp).fillMaxWidth().heightIn(max = 380.dp).aspectRatio((g.width.toFloat() / g.height.coerceAtLeast(1)).coerceIn(0.6f, 2.4f), matchHeightConstraintsFirst = g.height > g.width).clip(RoundedCornerShape(20.dp)).background(C.raised)) {
                            GifMotion(g.url, g.title, Modifier.fillMaxSize())
                            Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(34.dp).clip(CircleShape).background(Color(0xB3000000)).clickable { gif = null }, Alignment.Center) { Icon(Icons.Close, "Remove GIF", Modifier.size(18.dp), tint = Color.White) }
                        }
                    }
                    if (editing != null) Attached(editing, content) { url ->
                        links.remove(url)
                        withoutLinks(text.text, listOf(url)).let { if (it != text.text.trim()) text = TextFieldValue(it, TextRange(it.length)) }
                    }
                    if (poll.isNotEmpty()) PollEditor(poll, pollHours) { pollHours = it }
                    if (quote != null && target != null) QuoteCard(target, clickable = false)
                    error?.let { Text(it, Modifier.padding(top = 14.dp), style = T.body, color = C.danger) }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
        MentionBar(text) { if (!busy) text = it }
        if (editing == null && replyTo == null) Row(Modifier.padding(horizontal = 10.dp).clip(CircleShape).clickable { panel = "audience" }.padding(10.dp, 7.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Icon(Icons.Reply, null, Modifier.size(15.dp), tint = C.accentBright)
            Text("${audienceName(audience, store.me?.isPrivate == true)} can reply", style = T.small.copy(fontWeight = T.name.fontWeight), color = C.accentBright)
        }
        if (editing == null || store.emojiGroups != null) Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (editing == null) {
                IconBtn(Icons.Image, "Add pictures or a video", tint = C.accentBright, enabled = files.size < 4 && poll.isEmpty()) { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled = files.isEmpty() && poll.isEmpty()) { panel = "gif" }, Alignment.Center) {
                    val tint = if (files.isEmpty() && poll.isEmpty()) C.accentBright else C.faint
                    Text("GIF", Modifier.border(1.6.dp, tint, RoundedCornerShape(5.dp)).padding(4.dp, 1.dp), style = T.small.copy(fontWeight = T.name.fontWeight, fontSize = T.small.fontSize * 0.82f), color = tint)
                }
                if (replyTo == null && quote == null) IconBtn(Icons.Poll, "Add a poll", tint = C.accentBright, enabled = !media) { if (poll.isEmpty()) poll.addAll(listOf("", "")) else poll.clear() }
            }
            IconBtn(Icons.Smile, "SerikaCord emojis", tint = C.accentBright) { panel = "emoji" }
            if (media) IconBtn(Icons.Warning, "Mark as sensitive", tint = if (sensitive) Color(0xFFFBBF24) else C.muted) { sensitive = !sensitive }
            Spacer(Modifier.weight(1f))
            if (text.text.isNotEmpty()) Ring(left)
        }
    }
    when (panel) {
        "gif" -> GifSheet({ panel = null }) { gif = it; files.clear(); poll.clear(); panel = null }
        "emoji" -> EmojiSheet({ panel = null }) { text = text.insert(drafts.char(it)) }
        "audience" -> AudienceSheet(audience, store.me?.isPrivate == true, onDismiss = { panel = null }) { chosen = it }
    }
    if (discard) Confirm("Discard this?", "It hasn’t been sent.", "Discard", { discard = false }, nav::back)
    asking?.let { (why, ids) -> Confirm("Are you sure you wish to post this?", why, "Post anyway", { asking = null }) { send(confirmed = ids) } }
}

@Composable
private fun Ring(left: Int) {
    val tone = if (left < 0) C.danger else if (left <= 20) Color(0xFFFBBF24) else C.accent
    Row(Modifier.padding(end = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (left <= 20) Text("$left", style = T.small, color = tone)
        CircularProgressIndicator({ (1f - left / MAX_POST.toFloat()).coerceIn(0f, 1f) }, Modifier.size(22.dp), tone, 2.5.dp, C.lineStrong)
    }
}

/** What's in the post besides its text, while it's edited. Follows what's typed; linked pictures can be taken out. */
@Composable
private fun Attached(post: Post, content: String, onRemove: (String) -> Unit) {
    val bare = post.mediaFiles.isEmpty() && post.gifUrl == null
    val linked = remember(content, bare) { if (bare) linkedImages(content) else emptyList() }
    val video = remember(content, bare) { if (bare && linked.isEmpty()) findVideo(content) else null }
    Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
        when {
            post.mediaFiles.isNotEmpty() -> MediaGrid(post.mediaFiles)
            post.gifUrl != null -> GifView(post.gifUrl)
            video != null -> VideoCard(video)
        }
        for (url in linked) Box {
            GifView(url, badge = url.contains(".gif", true))
            Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(34.dp).clip(CircleShape).background(Color(0xB3000000)).clickable { onRemove(url) }, Alignment.Center) { Icon(Icons.Close, "Remove", Modifier.size(18.dp), tint = Color.White) }
        }
        post.quotedTweet?.let { QuoteCard(it, clickable = false) }
    }
}

@Composable
private fun Picked(model: Any, onRemove: () -> Unit) = Box {
    AsyncImage(model, "Attachment", Modifier.size(150.dp, 180.dp).clip(RoundedCornerShape(16.dp)).background(C.raised), contentScale = ContentScale.Crop)
    Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(30.dp).clip(CircleShape).background(Color(0xB3000000)).clickable(onClick = onRemove), Alignment.Center) { Icon(Icons.Close, "Remove", Modifier.size(16.dp), tint = Color.White) }
}

@Composable
private fun PollEditor(options: MutableList<String>, hours: Int, onHours: (Int) -> Unit) {
    Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, option ->
            Field(option, { options[i] = it.take(25) }, "Choice ${i + 1}", trailing = if (i < 2) null else ({ IconBtn(Icons.Close, "Remove choice", tint = C.muted, size = 17.dp) { options.removeAt(i) } }))
        }
        Row(Modifier.fillMaxWidth().divider(Color.Transparent), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            if (options.size < 4) Text("+ Add choice", Modifier.clip(CircleShape).clickable { options.add("") }.padding(8.dp), style = T.button, color = C.accentBright)
            Spacer(Modifier.weight(1f))
            for ((h, label) in listOf(1 to "1h", 24 to "1d", 72 to "3d", 168 to "7d")) Text(
                label, Modifier.clip(CircleShape).background(if (h == hours) C.accentSoft else Color.Transparent).clickable { onHours(h) }.padding(10.dp, 6.dp),
                style = T.button, color = if (h == hours) C.accentBright else C.muted,
            )
        }
        Text("Your post is the question.", style = T.small)
    }
}
