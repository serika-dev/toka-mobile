package dev.serika.toka.ui.screens

import dev.serika.toka.ui.audienceName
import dev.serika.toka.ui.AudienceSheet
import dev.serika.toka.data.Profile
import dev.serika.toka.ui.Spinner
import dev.serika.toka.ui.Look
import dev.serika.toka.ui.Field
import dev.serika.toka.ui.Failed
import dev.serika.toka.data.enc
import dev.serika.toka.data.Relationships
import dev.serika.toka.data.Related
import androidx.core.net.toUri
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.serika.toka.BuildConfig
import dev.serika.toka.data.EmailPrefs
import dev.serika.toka.data.EmailPrefsBody
import dev.serika.toka.data.friendly
import dev.serika.toka.push.Push
import dev.serika.toka.ui.Avatar
import dev.serika.toka.ui.Btn
import dev.serika.toka.ui.C
import dev.serika.toka.ui.Confirm
import dev.serika.toka.ui.Empty
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.Page
import dev.serika.toka.ui.PostFeed
import dev.serika.toka.ui.T
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

@Composable
fun BookmarksScreen() {
    val store = LocalStore.current
    val nav = LocalNav.current
    Page("Bookmarks", "Only you can see these", nav::back) { room ->
        PostFeed(remember { store.list("/api/bookmarks") }, padding = PaddingValues(top = room.calculateTopPadding(), bottom = 40.dp), empty = { Empty(Icons.Bookmark, "Save posts for later", "Bookmark a post and it shows up here.") })
    }
}

@Composable
fun SettingsScreen() {
    val store = LocalStore.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val me = store.me
    var pushOn by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    var email by remember { mutableStateOf<EmailPrefs?>(null) }
    var signOut by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    fun save(field: String, value: Any, change: (Profile) -> Profile) = store.scope.launch { runCatching { store.privacy(field, value, change) }.onFailure { store.say(it.friendly()) } }

    fun systemSettings() = context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pushOn = granted
        if (granted) Push.register(store) else systemSettings() // refused for good: only the system's page can change it
    }
    LifecycleResumeEffect(Unit) {
        pushOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) { if (store.signedIn) runCatching { store.api.get<EmailPrefsBody>("/api/profile/email-settings").emailNotifications }.onSuccess { email = it } }

    fun saveEmail(next: EmailPrefs) {
        val before = email
        email = next
        store.scope.launch {
            val fields = mapOf("enabled" to next.enabled, "mentions" to next.mentions, "replies" to next.replies, "follows" to next.follows, "likes" to next.likes, "retweets" to next.retweets)
            runCatching { store.api.send<JsonElement>("PUT", "/api/profile/email-settings", "emailNotifications" to fields) }.onFailure { email = before; store.say(it.friendly()) }
        }
    }

    Page("Settings", onBack = nav::back) { room ->
        Column(Modifier.verticalScroll(rememberScrollState()).padding(room).navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(22.dp)) {
            if (me != null) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.panel).clickable { nav.profile(me.username) }.padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Avatar(me.avatar, me.name, 54.dp)
                Column(Modifier.weight(1f)) {
                    Text(me.name, style = T.heading, maxLines = 1)
                    Text("@${me.username}", style = T.small)
                }
                Icon(Icons.ChevronRight, null, Modifier.size(20.dp), tint = C.faint)
            }
            else Btn("Sign in", Modifier.fillMaxWidth(), tall = true) { store.asking = true }
            if (me?.isPremium == true) Group("Serika+") { Item(Icons.Sparkles, "Serika+ is active", "No ads on Toka. Thank you for supporting Serika.", tint = C.accentBright) { nav.web("${store.config.accountsUrl}/settings") } }
            if (me != null) Group("Push notifications") {
                Toggle(Icons.Bell, "Push notifications", if (pushOn) "On" else "Off", pushOn) { if (it && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else systemSettings() }
                if (pushOn) Item(Icons.Settings, "Choose which ones", "Replies, likes and followers each have their own switch") { systemSettings() }
            }
            email?.let { p ->
                Group("Email notifications") {
                    Toggle(Icons.Mail, "Email me", null, p.enabled) { saveEmail(p.copy(enabled = it)) }
                    if (p.enabled) {
                        Toggle(Icons.Reply, "Replies", null, p.replies) { saveEmail(p.copy(replies = it)) }
                        Toggle(Icons.AtSign, "Mentions", null, p.mentions) { saveEmail(p.copy(mentions = it)) }
                        Toggle(Icons.UserPlus, "New followers", null, p.follows) { saveEmail(p.copy(follows = it)) }
                        Toggle(Icons.Heart, "Likes", null, p.likes) { saveEmail(p.copy(likes = it)) }
                        Toggle(Icons.Repost, "Reposts and quotes", null, p.retweets) { saveEmail(p.copy(retweets = it)) }
                    }
                }
            }
            if (me != null) Group("Privacy") {
                Toggle(Icons.Lock, "Private profile", "You approve who follows you, and only they see your posts. People who follow you now stay until you remove them.", me.isPrivate) { on -> if (on) save("isPrivate", true) { it.copy(isPrivate = true) } else opening = true }
                if (me.isPrivate) Item(Icons.UserPlus, "Follow requests", if (me.followRequests > 0) "${me.followRequests} waiting" else "Nobody is waiting") { nav.go("follow-requests") }
                Item(Icons.Reply, "Who can reply", "${audienceName(me.replyAudience, me.isPrivate)}. You can choose something else for each post.") { choosing = true }
                Toggle(Icons.Heart, "Private likes", "Only you can open the Likes tab on your profile. People still see when you like their post.", me.likesPrivate) { on -> save("likesPrivate", on) { it.copy(likesPrivate = on) } }
                Toggle(Icons.Users, "Private follower lists", "Only you can see who follows you and whom you follow. Others see how many.", me.followsPrivate) { on -> save("followsPrivate", on) { it.copy(followsPrivate = on) } }
                Toggle(Icons.Search, "Let people discover you", "Toka can suggest you under Who to follow, and search engines can show your profile.", !me.unlisted) { on -> save("unlisted", !on) { it.copy(unlisted = !on) } }
            }
            if (me != null) Group("Account") {
                Item(Icons.Bookmark, "Bookmarks") { nav.go("bookmarks") }
                Item(Icons.Shield, "Password, passkeys and two-factor", "In Serika Accounts") { nav.web("${store.config.accountsUrl}/settings?tab=security") }
                Item(Icons.Block, "Blocked and muted people") { nav.go("people-lists") }
                Item(Icons.Trash, "Delete Toka profile", "Or your whole Serika account") { nav.go("delete-profile") }
            }
            Group("About") {
                Item(Icons.Info, "Help") { nav.web("${BuildConfig.BASE_URL}/help") }
                Item(Icons.Lock, "Privacy policy") { nav.web("${BuildConfig.BASE_URL}/privacy") }
                Item(Icons.Info, "Terms of service") { nav.web("${BuildConfig.BASE_URL}/terms") }
                Item(Icons.Shield, "Child safety standards") { nav.web("${BuildConfig.BASE_URL}/child-safety") }
                Item(Icons.Mail, "Contact", "support@serika.dev") { runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, "mailto:support@serika.dev".toUri())) }.onFailure { store.say("Write to support@serika.dev") } }
            }
            if (me != null) Group(null) { Item(Icons.LogOut, "Sign out", tint = C.danger, color = C.danger) { signOut = true } }
            Text("Toka ${BuildConfig.VERSION_NAME}", Modifier.align(Alignment.CenterHorizontally).padding(bottom = 20.dp), style = T.small, color = C.faint)
        }
    }
    if (opening) Confirm("Make your profile public?", "Everyone can see your posts and replies, also the ones from before. Everyone who asked to follow you is accepted.", "Make public", { opening = false }) { save("isPrivate", false) { it.copy(isPrivate = false, followRequests = 0) } }
    if (choosing && me != null) AudienceSheet(me.replyAudience, me.isPrivate, "For new posts. People you mention can always reply.", { choosing = false }) { who -> save("replyAudience", who) { it.copy(replyAudience = who) } }
    if (signOut) Confirm("Sign out?", "You can sign back in with your Serika account any time.", "Sign out", { signOut = false }) { store.scope.launch { store.signOut() } }
}

@Composable
private fun Group(title: String?, content: @Composable () -> Unit) = Column(Modifier.fillMaxWidth()) {
    if (title != null) Text(title, Modifier.padding(start = 6.dp, bottom = 8.dp), style = T.small.copy(fontWeight = T.name.fontWeight))
    Column(Modifier.clip(RoundedCornerShape(20.dp)).background(C.panel)) { content() }
}

@Composable
private fun Item(icon: ImageVector, title: String, body: String? = null, tint: Color = C.muted, color: Color = C.text, onClick: () -> Unit) = Line(icon, title, body, tint, color, Modifier.clickable(onClick = onClick)) {
    if (color == C.text) Icon(Icons.ChevronRight, null, Modifier.size(18.dp), tint = C.faint)
}

@Composable
private fun Toggle(icon: ImageVector, title: String, body: String?, on: Boolean, onChange: (Boolean) -> Unit) = Line(icon, title, body, C.muted, C.text, Modifier.clickable { onChange(!on) }) {
    Switch(on, onChange, colors = SwitchDefaults.colors(checkedTrackColor = C.accent, checkedThumbColor = Color.White, uncheckedTrackColor = C.field, uncheckedThumbColor = C.muted, uncheckedBorderColor = C.lineStrong))
}

@Composable
private fun Line(icon: ImageVector, title: String, body: String?, tint: Color, color: Color, modifier: Modifier, end: @Composable () -> Unit) = Row(modifier.fillMaxWidth().padding(16.dp, 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(20.dp), tint = tint)
    Column(Modifier.weight(1f)) {
        Text(title, style = T.body, color = color)
        if (body != null) Text(body, style = T.small)
    }
    end()
}

/** Who the viewer blocked or muted. The lists are SerikaCord's, so changes count there too. */
@Composable
fun PeopleListsScreen() {
    val store = LocalStore.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<Relationships?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        problem = null
        runCatching { store.api.get<Relationships>("/api/relationships") }.onSuccess { data = it }.onFailure { problem = it.friendly() }
    }
    LaunchedEffect(Unit) { load() }

    fun undo(kind: String, r: Related) {
        val before = data ?: return
        data = if (kind == "block") before.copy(blocked = before.blocked - r) else before.copy(muted = before.muted - r)
        store.scope.launch {
            runCatching { if (r.user != null) store.relate(r.user.username, kind, false) else { store.api.call("DELETE", "/api/relationships/${enc(r.cordId)}/$kind", null); store.say(if (kind == "block") "Unblocked ${r.name}" else "Unmuted ${r.name}") } }
                .onFailure { data = before; store.say(it.friendly()) }
        }
    }
    Page("Blocked and muted", "Shared with SerikaCord", nav::back) { room ->
        val d = data
        when {
            problem != null -> Failed(problem!!, Modifier.padding(room)) { scope.launch { load() } }
            d == null -> Spinner(Modifier.padding(room))
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = room.calculateTopPadding() + 8.dp, bottom = 40.dp)) {
                for ((kind, title, people) in listOf(Triple("block", "Blocked", d.blocked), Triple("mute", "Muted", d.muted))) {
                    item(key = kind) { Text(title, Modifier.padding(18.dp, 14.dp, 18.dp, 6.dp), style = T.heading) }
                    if (people.isEmpty()) item(key = "$kind-none") { Text(if (kind == "block") "You haven’t blocked anyone." else "You haven’t muted anyone.", Modifier.padding(18.dp, 4.dp), style = T.body, color = C.muted) }
                    items(people, key = { "$kind-${it.cordId}" }) { r ->
                        Row(Modifier.animateItem().fillMaxWidth().clickable(enabled = r.user != null) { nav.profile(r.user!!.username) }.padding(18.dp, 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Avatar(r.avatar, r.name, 44.dp)
                            Column(Modifier.weight(1f)) {
                                Text(r.name, style = T.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("@${r.user?.username ?: r.cordUsername}", style = T.small, maxLines = 1)
                            }
                            Btn(if (kind == "block") "Unblock" else "Unmute", look = Look.Outline) { undo(kind, r) }
                        }
                    }
                }
            }
        }
    }
}

/** Erase the Toka profile here, or go on to delete the whole Serika account. */
@Composable
fun DeleteProfileScreen() {
    val store = LocalStore.current
    val nav = LocalNav.current
    val me = store.me ?: return
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val matches = typed.trim().removePrefix("@").equals(me.username, true)
    Page("Delete profile", onBack = nav::back, modifier = Modifier.imePadding()) { room ->
        Column(Modifier.verticalScroll(rememberScrollState()).padding(room).navigationBarsPadding().padding(20.dp), Arrangement.spacedBy(14.dp)) {
            Text("Delete your Toka profile", style = T.big.copy(fontSize = T.big.fontSize * 0.86f))
            Text("Your profile, posts, replies, pictures, likes, bookmarks and followers are erased at once. This can’t be undone.", style = T.body)
            Text("Your Serika account and your other Serika apps stay. Reports you sent, and moderation decisions, are kept for up to two years to keep Toka safe.", style = T.body, color = C.muted)
            Text("Type @${me.username} to confirm", Modifier.padding(top = 10.dp), style = T.name)
            Field(typed, { typed = it }, "@${me.username}")
            Btn("Delete everything", Modifier.fillMaxWidth(), Look.Danger, enabled = matches, busy = busy, tall = true) {
                busy = true
                store.scope.launch {
                    runCatching { store.deleteProfile(typed.trim()) }.onSuccess { store.say("Your Toka profile is deleted") }.onFailure { busy = false; store.say(it.friendly()) }
                }
            }
            Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(1.dp).background(C.line))
            Text("Delete your whole Serika account", style = T.heading)
            Text("That removes you from every Serika app. Delete your Toka profile first, so your posts go with it.", style = T.body, color = C.muted)
            Btn("Continue in Serika Accounts", Modifier.fillMaxWidth(), Look.Outline, tall = true) { nav.web("${store.config.accountsUrl}/settings?tab=privacy") }
        }
    }
}
