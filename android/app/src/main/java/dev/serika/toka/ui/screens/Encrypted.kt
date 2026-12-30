package dev.serika.toka.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.serika.toka.data.E2ee
import dev.serika.toka.data.Seal
import dev.serika.toka.data.friendly
import dev.serika.toka.ui.Btn
import dev.serika.toka.ui.C
import dev.serika.toka.ui.Confirm
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.Look
import dev.serika.toka.ui.T
import dev.serika.toka.ui.Viewer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Instead of the message field while an encrypted chat is closed: the PIN, or why it can't be opened here. */
@Composable
fun UnlockPanel(webUrl: String) {
    val e2ee = LocalStore.current.e2ee
    val nav = LocalNav.current
    Box(Modifier.fillMaxWidth().padding(12.dp, 8.dp), Alignment.Center) {
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(C.panel).border(1.dp, C.line, RoundedCornerShape(26.dp)).padding(18.dp)) {
            when (e2ee.phase) {
                E2ee.Phase.Checking, E2ee.Phase.Ready -> Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), C.accentBright, 2.dp)
                    Text("Checking encryption…", style = T.body, color = C.muted)
                }
                E2ee.Phase.Locked -> PinEntry()
                else -> {
                    val (title, body) = when (e2ee.phase) {
                        E2ee.Phase.Off -> "Encryption is off on SerikaCord" to "Encrypted chats can’t be opened right now."
                        E2ee.Phase.NotSetUp -> "Set up encryption in SerikaCord first" to "Your account has no encryption keys yet. Open SerikaCord once to create them and a 6-digit PIN."
                        E2ee.Phase.NoPin -> "Create a PIN in SerikaCord" to "Toka opens encrypted chats with your 6-digit SerikaCord PIN. Set one in SerikaCord → Settings → Encryption."
                        E2ee.Phase.PinReset -> "Your PIN backup was reset" to "Too many wrong PINs were entered. Set a new PIN in SerikaCord, then come back."
                        else -> "Couldn’t check encryption" to (e2ee.problem ?: "Try again in a moment.")
                    }
                    Text(title, style = T.name)
                    Text(body, Modifier.padding(top = 4.dp, bottom = 14.dp), style = T.small)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Btn("Try again", Modifier.weight(1f), if (e2ee.phase == E2ee.Phase.Error) Look.Primary else Look.Soft) { e2ee.again() }
                        Btn("Open SerikaCord", Modifier.weight(1f), Look.Outline) { nav.web(webUrl) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PinEntry() {
    val store = LocalStore.current
    val e2ee = store.e2ee
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var ask by remember { mutableStateOf(false) }
    var wait by remember { mutableStateOf(0L) }
    LaunchedEffect(e2ee.waitUntil) {
        while (true) {
            wait = ((e2ee.waitUntil - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0)
            if (wait == 0L) break
            delay(250)
        }
    }
    val left = e2ee.triesLeft
    fun submit(sure: Boolean = false) {
        if (busy || wait > 0 || pin.length != 6) return
        // The last wrong one throws the backup away.
        if (!sure && left != null && left <= 2) { ask = true; return }
        busy = true
        error = null
        store.scope.launch {
            error = e2ee.unlock(pin)
            pin = ""
            busy = false
            if (error == null) store.say("Encrypted messages unlocked")
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(C.accentSoft), Alignment.Center) { Icon(Icons.Lock, null, Modifier.size(18.dp), tint = C.accentBright) }
        Column {
            Text("Unlock encrypted messages", style = T.name)
            Text("Enter your 6-digit SerikaCord PIN. It stays on this phone.", style = T.small)
        }
    }
    BasicTextField(
        pin, { v -> if (!busy && wait == 0L) { val next = v.filter { it in '0'..'9' }.take(6); val done = next.length == 6 && pin.length < 6; pin = next; if (done) submit() } },
        Modifier.padding(top = 16.dp).fillMaxWidth().semantics { contentDescription = "6-digit PIN" },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false), singleLine = true,
        decorationBox = {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                for (i in 0..5) {
                    val here = i == pin.length && !busy && wait == 0L
                    Box(Modifier.size(44.dp, 52.dp).clip(RoundedCornerShape(14.dp)).background(if (here) C.accentSoft else C.field).border(1.5.dp, if (here) C.accent else C.line, RoundedCornerShape(14.dp)), Alignment.Center) {
                        if (i < pin.length) Box(Modifier.size(11.dp).clip(CircleShape).background(if (busy) C.muted else C.text))
                    }
                }
            }
        },
    )
    val (text, tone) = when {
        busy -> "Unlocking… this takes a few seconds" to C.muted
        error != null -> error + (if (wait > 0) " Try again in ${wait}s." else "") to C.danger
        wait > 0 -> "Try again in ${wait}s" to C.muted
        left != null && left <= 3 -> "$left ${if (left == 1) "try" else "tries"} left before your PIN backup is reset" to Color(0xFFFBBF24)
        else -> "Forgot it? You can change it in SerikaCord." to C.faint
    }
    Text(text, Modifier.padding(top = 12.dp).fillMaxWidth(), style = T.small, color = tone, textAlign = TextAlign.Center)
    if (ask) Confirm("Only $left ${if (left == 1) "try" else "tries"} left", "If this PIN is wrong too, SerikaCord resets your PIN backup after the last try. Your devices keep working, but you’ll need to set a new PIN in SerikaCord.", "Try this PIN", { ask = false }) { submit(sure = true) }
}

/** Above the message field: that it's encrypted, and closing it again. */
@Composable
fun EncryptedLine() {
    val store = LocalStore.current
    var ask by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Icon(Icons.Lock, null, Modifier.size(13.dp), tint = C.accentBright)
        Text("End-to-end encrypted", Modifier.weight(1f), style = T.small)
        Text("Lock", Modifier.clip(CircleShape).clickable { ask = true }.padding(12.dp, 5.dp), style = T.small.copy(fontWeight = T.name.fontWeight), color = C.accentBright)
    }
    if (ask) Confirm("Lock encrypted messages?", "Toka forgets your encryption keys on this phone and removes it from your SerikaCord devices. You can unlock again with your PIN.", "Lock", { ask = false }) {
        store.scope.launch { store.e2ee.lock(); store.say("Encrypted messages locked") }
    }
}

/** Something about the keys that has to be looked at before anything is sent. */
@Composable
fun KeyWarning(text: String, action: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(12.dp, 6.dp).clip(RoundedCornerShape(20.dp)).background(Color(0x1FFBBF24)).padding(16.dp, 13.dp)) {
        Text(text, style = T.small, color = Color(0xFFFDE9B8))
        Btn(action, Modifier.padding(top = 10.dp), Look.Outline, onClick = onClick)
    }
}

/* ------------------------------------------------------------------- files */

private const val TOO_BIG = 60L * 1024 * 1024

/** Opened files, for as long as their chat is on screen. Only the app itself can read them. */
object OpenedFiles {
    private fun dir(context: Context) = File(context.cacheDir, "opened")

    suspend fun get(context: Context, e2ee: E2ee, f: Seal.File): File {
        val ending = f.name.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.take(8).lowercase()
        val at = File(dir(context), Seal.name(f) + if (ending.isEmpty()) "" else ".$ending")
        if (!at.exists()) {
            val data = e2ee.file(f)
            withContext(Dispatchers.IO) { dir(context).mkdirs(); File(at.path + ".tmp").run { writeBytes(data); renameTo(at) } }
        }
        return at
    }

    fun clear(context: Context) { dir(context).deleteRecursively() }
}

@Composable
fun EncryptedFile(f: Seal.File) {
    val picture = f.type.startsWith("image/") && !f.type.contains("svg")
    val video = f.type == "video/mp4" || f.type == "video/webm"
    if (f.size <= TOO_BIG && (picture || video)) SeenFile(f, video) else SavedFile(f)
}

/** Shown in the chat itself. */
@Composable
private fun SeenFile(f: Seal.File, video: Boolean) {
    val store = LocalStore.current
    val context = LocalContext.current
    val file by produceState<Result<File>?>(null, f.sha256) { value = runCatching { OpenedFiles.get(context, store.e2ee, f) } }
    var shape by remember(f.sha256) { mutableFloatStateOf(1.33f) }
    val at = file?.getOrNull()
    if (file?.isFailure == true) return Text("Couldn’t open ${f.name}", Modifier.padding(6.dp, 4.dp), style = T.small, color = C.danger)
    val url = at?.let { Uri.fromFile(it).toString() }
    Box(
        Modifier.padding(top = 3.dp).widthIn(max = 260.dp).fillMaxWidth().aspectRatio(shape).clip(RoundedCornerShape(16.dp)).background(C.raised)
            .clickable(enabled = url != null) { if (video) Viewer.play(url!!) else Viewer.show(listOf(url!!), 0) }.semantics { contentDescription = f.name },
        Alignment.Center,
    ) {
        when {
            url == null -> CircularProgressIndicator(Modifier.size(20.dp), C.accentBright, 2.dp)
            video -> Box(Modifier.size(54.dp).clip(CircleShape).background(Color(0x99000000)), Alignment.Center) { Icon(Icons.PlayFilled, "Play video", Modifier.size(22.dp), tint = Color.White) }
            else -> AsyncImage(url, f.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { val i = it.result.image; if (i.height > 0) shape = (i.width.toFloat() / i.height).coerceIn(0.6f, 2f) })
        }
    }
}

/** Anything else: opened when it's asked for, and saved where they say. */
@Composable
private fun SavedFile(f: Seal.File) {
    val store = LocalStore.current
    val context = LocalContext.current.applicationContext
    var busy by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(f.type.ifEmpty { "application/octet-stream" })) { to ->
        if (to == null) return@rememberLauncherForActivityResult
        busy = true
        store.scope.launch {
            try {
                val data = store.e2ee.file(f)
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(to)!!.use { it.write(data) } }
                store.say("Saved ${f.name}")
            } catch (e: Exception) {
                store.say(e.friendly("Couldn’t open this file"))
            }
            busy = false
        }
    }
    Row(
        Modifier.padding(top = 3.dp).widthIn(max = 280.dp).heightIn(min = 54.dp).clip(RoundedCornerShape(18.dp)).background(C.raised)
            .clickable(enabled = !busy) { if (f.size > TOO_BIG) store.say("This file is too big for the app. Open it in SerikaCord.") else save.launch(f.name) }.padding(14.dp, 9.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), C.accentBright, 2.dp) else Icon(Icons.ArrowDown, null, Modifier.size(18.dp), tint = C.accentBright)
        Column {
            Text(f.name, style = T.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Encrypted file · tap to save", style = T.small, maxLines = 1)
        }
    }
}
