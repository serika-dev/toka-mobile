package dev.serika.toka.ui.screens

import dev.serika.toka.ui.PrivateMark
import dev.serika.toka.ui.VerifiedBadge
import dev.serika.toka.ui.ReportSheet
import dev.serika.toka.ui.AiChip
import dev.serika.toka.ui.BotChip
import dev.serika.toka.ui.OrgBadge
import dev.serika.toka.data.Peer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.serika.toka.data.ApiException
import dev.serika.toka.data.Profile
import dev.serika.toka.data.ProfileResponse
import dev.serika.toka.data.compact
import dev.serika.toka.data.enc
import dev.serika.toka.data.friendly
import dev.serika.toka.data.monthYear
import dev.serika.toka.ui.Avatar
import dev.serika.toka.ui.Btn
import dev.serika.toka.ui.C
import dev.serika.toka.ui.settling
import dev.serika.toka.ui.Confirm
import dev.serika.toka.ui.Empty
import dev.serika.toka.ui.Failed
import dev.serika.toka.ui.Field
import dev.serika.toka.ui.GlassBtn
import dev.serika.toka.ui.GlassPage
import dev.serika.toka.ui.GlassSegments
import dev.serika.toka.ui.IconBtn
import dev.serika.toka.ui.Icons
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.Look
import dev.serika.toka.ui.MenuItem
import dev.serika.toka.ui.MenuSheet
import dev.serika.toka.ui.Move
import dev.serika.toka.ui.Page
import dev.serika.toka.ui.Reselect
import dev.serika.toka.ui.least
import dev.serika.toka.ui.rememberLanes
import dev.serika.toka.ui.rememberPlace
import dev.serika.toka.ui.PostFeed
import dev.serika.toka.ui.PostSkeletons
import dev.serika.toka.ui.RemoteImage
import dev.serika.toka.ui.RichText
import dev.serika.toka.ui.Spot
import dev.serika.toka.ui.T
import dev.serika.toka.ui.TAB_ROOM
import dev.serika.toka.ui.Viewer
import dev.serika.toka.ui.glass
import dev.serika.toka.ui.spot
import dev.serika.toka.ui.tap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

private val TABS = listOf("tweets" to "Posts", "replies" to "Replies", "media" to "Media", "likes" to "Likes")
private val BANNER = Brush.linearGradient(listOf(Color(0xFF2A1B55), Color(0xFF16112A), Color(0xFF0D0D14)))

/** `username` null: the viewer's own, as a tab. */
@Composable
fun ProfileScreen(username: String?) {
    val store = LocalStore.current
    val name = username ?: store.me?.username ?: return PostSkeletons()
    key(name) { ProfilePage(name, username == null) }
}

@Composable
private fun ProfilePage(name: String, root: Boolean) {
    val store = LocalStore.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val profile = store.profiles[name.lowercase()]
    var problem by remember(name) { mutableStateOf<String?>(null) }
    var missing by remember(name) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    // Private likes: that tab is only there for the person themself.
    // A private profile the viewer doesn't follow has none.
    val tabs = if (profile?.closed == true) TABS.take(1) else if (profile?.likesPrivate == true && !profile.isSelf) TABS.dropLast(1) else TABS
    val density = LocalDensity.current
    val top = with(density) { (WindowInsets.statusBars.getTop(this) + 60.dp.toPx()).toInt() }
    val lanes = rememberLanes(listOf(rememberLazyListState(), rememberLazyListState(), rememberLazyListState(), rememberLazyListState()), pinAt = top) { tabs.size }
    val pager = lanes.pager
    val place = rememberPlace(pager)
    if (root) LaunchedEffect(Unit) { Reselect.flow.collect { if (it == "me") lanes.state.animateScrollToItem(0) } }

    LaunchedEffect(name, attempt) {
        problem = null
        try {
            val loaded = store.api.get<ProfileResponse>("/api/users/${enc(name)}").user
            // Let in, or no longer: what was in the lists isn't what belongs there now.
            val before = store.profiles[name.lowercase()]?.closed
            if (before != null && before != loaded.closed) store.scope.launch { store.reopen(loaded.username) }
            // Keep what only /api/profile knows about yourself.
            store.profiles[name.lowercase()] = if (loaded.isSelf) loaded.copy(email = store.me?.email, isPremium = store.me?.isPremium) else loaded
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ApiException && e.status == 404) missing = true else problem = e.friendly()
        }
    }

    Box(Modifier.fillMaxSize().background(C.bg)) {
        when {
            missing -> Page("Profile", onBack = nav::back) { Empty(Icons.User, "This account doesn’t exist", "We couldn’t find @$name.", Modifier.padding(it)) }
            profile == null && problem != null -> Page("Profile", onBack = nav::back) { Failed(problem!!, Modifier.padding(it)) { attempt++ } }
            profile == null -> Page("@$name", onBack = if (!root) nav::back else null) { Box(Modifier.padding(it)) { PostSkeletons() } }
            else -> {
                // The choices scroll with the page until they reach the buttons, then stay there in glass.
                val pinned by remember(lanes) { derivedStateOf { lanes.pinned } }
                val named by remember(lanes) { derivedStateOf { lanes.state.firstVisibleItemIndex > 0 || lanes.state.firstVisibleItemScrollOffset > with(density) { 300.dp.toPx() } } }
                val choices = @Composable { GlassSegments(tabs.map { it.second }, place, pager.currentPage, Modifier.padding(horizontal = 14.dp).fillMaxWidth()) { scope.launch { pager.animateScrollToPage(it, animationSpec = Move.page()) } } }
                GlassPage({
                    Column {
                        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            if (!root) GlassBtn(Icons.Back, "Back", onClick = nav::back)
                            Box(Modifier.weight(1f)) {
                                androidx.compose.animation.AnimatedVisibility(named, enter = fadeIn() + scaleIn(Move.lively(), 0.8f), exit = fadeOut() + scaleOut(Move.page(), 0.8f)) {
                                    Box(Modifier.height(44.dp).glass().padding(horizontal = 18.dp), Alignment.Center) { Text(profile.name, style = T.heading, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                            }
                            if (profile.isSelf) {
                                GlassBtn(Icons.Bookmark, "Bookmarks") { nav.go("bookmarks") }
                                GlassBtn(Icons.Settings, "Settings") { nav.go("settings") }
                            } else ProfileMenu(profile)
                        }
                        if (pinned && !profile.closed) choices()
                    }
                }, barHeight = if (pinned && !profile.closed) 112.dp else 60.dp, edge = named) {
                    HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }, flingBehavior = settling(pager)) { page ->
                        val state = lanes.states[page]
                        PostFeed(
                            remember { store.list("/api/users/${enc(profile.username)}/${TABS[page].first}") }, Modifier.clipToBounds(), state,
                            ads = !profile.isSelf && !profile.isBlocked, padding = PaddingValues(bottom = TAB_ROOM), least = lanes.least(with(density) { top.toDp() } + 54.dp, TAB_ROOM),
                            empty = {
                                if (profile.closed) Empty(Icons.Lock, "This profile is private", if (profile.requested) "You asked to follow @${profile.username}. Their posts show up here once they accept." else "Follow @${profile.username} to see their posts. They decide who can.")
                                else if (profile.isBlocked) Empty(Icons.Block, "You blocked @${profile.username}", "Unblock them to see their posts.")
                                else Empty(Icons.Feather, listOf("No posts yet", "No replies yet", "No photos or videos yet", "No likes yet")[page])
                            },
                            header = {
                                item(key = "header") { Box(lanes.still(page)) { Header(profile) { if (state.firstVisibleItemIndex == 0) state.firstVisibleItemScrollOffset else 0 } } }
                                item(key = "tabs") { Box(lanes.choices(page).padding(bottom = 10.dp)) { if (!profile.closed) choices() } }
                                if (page == 3 && profile.isSelf && profile.likesPrivate) item(key = "private") { Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp, 16.dp, 10.dp), Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { Icon(Icons.Lock, null, Modifier.size(14.dp), tint = C.muted); Text("Only you can see your likes", style = T.small) } }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileMenu(profile: Profile) {
    val store = LocalStore.current
    val nav = LocalNav.current
    var menu by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf(false) }
    fun run(kind: String, on: Boolean) = store.scope.launch { runCatching { store.relate(profile.username, kind, on) }.onFailure { store.say(it.friendly()) } }
    GlassBtn(Icons.More, "More") { menu = true }
    if (menu) MenuSheet(
        listOf(MenuItem("Share profile", Icons.Share) { nav.share("/@${profile.username}") }) + if (!store.signedIn) emptyList() else listOfNotNull(
            if (!profile.followsYou) null else MenuItem("Remove follower", Icons.Close) { store.scope.launch { runCatching { store.removeFollower(profile.username) }.onSuccess { store.say("${profile.name} no longer follows you") }.onFailure { store.say(it.friendly()) } } },
            MenuItem(if (profile.isMuted) "Unmute @${profile.username}" else "Mute @${profile.username}", Icons.Mute) { run("mute", !profile.isMuted) },
            MenuItem(if (profile.isBlocked) "Unblock @${profile.username}" else "Block @${profile.username}", Icons.Block, danger = !profile.isBlocked) { if (profile.isBlocked) run("block", false) else ask = true },
            MenuItem("Report @${profile.username}", Icons.Flag, danger = true) { report = true },
        ) + if (profile.isMember) listOf(MenuItem("Leave ${profile.name}", Icons.Close, danger = true) { store.scope.launch { runCatching { store.membership(profile.username, "leave") }.onSuccess { store.say("You left ${profile.name}") }.onFailure { store.say(it.friendly()) } } }) else emptyList(),
    ) { menu = false }
    if (ask) Confirm("Block @${profile.username}?", "They can’t message you and you won’t see their posts. Blocks are shared with SerikaCord.", "Block", { ask = false }) { run("block", true) }
    if (report) ReportSheet("user", profile.username, { report = false })
}

/** On an organisation's profile, for someone it invited. */
@Composable
private fun OrgInvite(p: Profile) {
    val store = LocalStore.current
    var busy by remember { mutableStateOf(false) }
    fun answer(action: String) {
        busy = true
        store.scope.launch {
            runCatching { store.membership(p.username, action) }.onSuccess { if (action == "accept") store.say("You’re part of ${p.name}") }.onFailure { store.say(it.friendly()) }
            busy = false
        }
    }
    Column(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(C.accentSoft).padding(16.dp)) {
        Text("${p.name} invited you", style = T.name)
        Text("If you accept, their logo shows behind your name everywhere on Toka, and you’re in their list of members. You can leave at any time.", Modifier.padding(top = 4.dp), style = T.small)
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            Btn("Accept", enabled = !busy) { answer("accept") }
            Btn("Decline", look = Look.Outline, enabled = !busy) { answer("decline") }
        }
    }
}

/** The picture up top, and a rounded page that slides over it with who it is. */
@Composable
private fun Header(p: Profile, scrolled: () -> Int) {
    val store = LocalStore.current
    val nav = LocalNav.current
    var leave by remember { mutableStateOf(false) }
    if (leave) Confirm("Unfollow @${p.username}?", "This profile is private, so you have to ask again to see their posts.", "Unfollow", { leave = false }) { store.follow(p.username, false) }
    Box(Modifier.fillMaxWidth()) {
        val spot = remember { Spot() }
        val face = remember { Spot() }
        // The banner drifts slower than the page and grows a little darker on its way out.
        Box(Modifier.fillMaxWidth().height(BANNER_HEIGHT).clipToBounds().graphicsLayer { translationY = scrolled() * 0.5f }.background(BANNER)) {
            if (p.banner != null) RemoteImage(p.banner, null, Modifier.spot(spot).fillMaxSize().clickable { Viewer.show(listOf(p.banner), 0, spot) })
            Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = (scrolled() / size.height).coerceIn(0f, 0.6f)) })
        }
        Column(
            Modifier.padding(top = BANNER_HEIGHT - 34.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp)).background(C.bg).padding(start = 20.dp, end = 20.dp, top = 62.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, Modifier.weight(1f, false), style = T.big.copy(fontSize = T.big.fontSize * 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p.isVerified) VerifiedBadge(p.verifiedAs, Modifier.padding(start = 7.dp), 23.dp)
                if (p.isAssistant) AiChip(Modifier.padding(start = 6.dp))
                if (p.isBot) BotChip(Modifier.padding(start = 6.dp))
                if (p.isPrivate) PrivateMark(Modifier.padding(start = 7.dp), 18.dp)
                OrgBadge(p.org, Modifier.padding(start = 7.dp), 23.dp, p.org?.let { { nav.profile(it.username) } })
            }
            Text(if (p.followsYou) "@${p.username} · Follows you" else "@${p.username}", style = T.body, color = C.muted)
            p.org?.let { Text("Part of ${it.name}", Modifier.padding(top = 4.dp).tap { nav.profile(it.username) }, style = T.small, color = C.text.copy(alpha = 0.8f)) }
            if (p.orgInvite) OrgInvite(p)
            VERIFIED_AS[p.verifiedAs]?.let { if (p.isVerified) Text(it, Modifier.padding(top = 4.dp), style = T.small, color = C.text.copy(alpha = 0.8f)) }
            if (p.bio.isNotBlank()) RichText(p.bio, Modifier.padding(top = 12.dp), style = T.body.copy(textAlign = TextAlign.Center))
            Row(Modifier.padding(top = 18.dp).fillMaxWidth(), Arrangement.SpaceEvenly) {
                for ((n, label, list) in listOf(Triple(p.tweetsCount, if (p.tweetsCount == 1) "Post" else "Posts", null), Triple(p.followersCount, if (p.followersCount == 1) "Follower" else "Followers", "followers"), Triple(p.followingCount, "Following", "following"))) Column(
                    if (list == null || p.followsHidden) Modifier else Modifier.clip(RoundedCornerShape(12.dp)).clickable { if (store.mayAct()) nav.people(p.username, list) }.padding(horizontal = 10.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(compact(n), style = T.title)
                    Text(label, style = T.small)
                }
            }
            p.membersCount?.takeIf { it > 0 }?.let { n ->
                Text(if (n == 1) "1 member" else "${compact(n)} members", Modifier.padding(top = 12.dp).clip(RoundedCornerShape(12.dp)).clickable { nav.people(p.username, "members") }.padding(12.dp, 6.dp), style = T.button, color = C.accentBright)
            }
            Row(Modifier.padding(top = 18.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                when {
                    p.isSelf -> Btn("Edit profile", Modifier.weight(1f), Look.Soft, tall = true) { nav.go("edit-profile") }
                    p.isBlocked -> Btn("Unblock", Modifier.weight(1f), Look.Outline, tall = true) { store.scope.launch { runCatching { store.relate(p.username, "block", false) }.onFailure { store.say(it.friendly()) } } }
                    else -> {
                        val on = p.isFollowing || p.requested
                        Btn(if (p.isFollowing) "Following" else if (p.requested) "Requested" else "Follow", Modifier.weight(1f), if (on) Look.Outline else Look.Light, tall = true) { if (p.isPrivate && p.isFollowing) leave = true else store.follow(p.username, !on) }
                        if (!p.isAssistant && !p.isBot) Btn("Message", Modifier.weight(1f), Look.Soft, tall = true, icon = Icons.Mail) {
                            if (store.mayAct()) store.scope.launch {
                                runCatching { store.api.get<Peer>("/api/messages/peer?username=${enc(p.username)}") }
                                    .onSuccess { if (it.available && it.recipientId != null) nav.conversation("dm", it.recipientId) else store.say("@${p.username} isn’t on SerikaCord yet, so they can’t get messages") }
                                    .onFailure { store.say(it.friendly()) }
                            }
                        } else if (p.isAssistant) Btn("Ask something", Modifier.weight(1f), Look.Soft, tall = true, icon = Icons.Sparkles) { nav.compose(text = "@${p.username} ") }
                    }
                }
            }
            Text("Joined ${monthYear(p.createdAt)}", Modifier.padding(top = 14.dp), style = T.small, color = C.faint)
        }
        Avatar(
            p.avatar, p.name, 104.dp,
            Modifier.align(Alignment.TopCenter).padding(top = BANNER_HEIGHT - 34.dp - 52.dp).spot(face).border(5.dp, C.bg, CircleShape).tap { p.avatar?.let { Viewer.show(listOf(it), 0, face) } },
        )
    }
}

private val BANNER_HEIGHT = 236.dp
private val VERIFIED_AS = mapOf("brand" to "Verified brand", "politics" to "Verified political figure", "news" to "Verified news outlet")

@Composable
fun EditProfileScreen() {
    val store = LocalStore.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val me = store.me ?: return
    var name by rememberSaveable { mutableStateOf(me.name) }
    var bio by rememberSaveable { mutableStateOf(me.bio) }
    var avatar by rememberSaveable { mutableStateOf(me.avatar) }
    var banner by rememberSaveable { mutableStateOf(me.banner) }
    var uploading by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    fun upload(uri: android.net.Uri?, done: (String) -> Unit) {
        if (uri == null) return
        uploading = true
        store.scope.launch {
            runCatching { store.api.upload(context.applicationContext, listOf(uri)).first().url }.onSuccess(done).onFailure { store.say(it.friendly("Upload failed")) }
            uploading = false
        }
    }
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { upload(it) { url -> avatar = url } }
    val pickBanner = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { upload(it) { url -> banner = url } }
    val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    Page("Edit profile", onBack = nav::back, modifier = Modifier.imePadding(), actions = {
            Btn("Save", Modifier, enabled = name.isNotBlank() && !uploading, busy = saving) {
                saving = true
                store.scope.launch {
                    try {
                        val changes = listOfNotNull(
                            ("name" to name.trim()).takeIf { name.trim() != me.name }, ("bio" to bio.trim()).takeIf { bio.trim() != me.bio },
                            ("avatar" to avatar).takeIf { avatar != me.avatar }, ("banner" to banner).takeIf { banner != me.banner },
                        )
                        if (changes.isNotEmpty()) store.api.send<JsonElement>("PATCH", "/api/profile/update", *changes.toTypedArray())
                        store.updateMe(me.copy(name = name.trim(), bio = bio.trim(), avatar = avatar, banner = banner))
                        nav.back()
                    } catch (e: Exception) {
                        store.say(e.friendly("Could not save your profile"))
                    }
                    saving = false
                }
            }
    }) { room ->
        Column(Modifier.verticalScroll(rememberScrollState()).padding(room)) {
            Box(Modifier.fillMaxWidth().height(170.dp).background(BANNER).clickable { pickBanner.launch(images) }, Alignment.Center) {
                if (banner != null) RemoteImage(banner, null, Modifier.fillMaxSize())
                Box(Modifier.size(46.dp).clip(CircleShape).background(Color(0x99000000)), Alignment.Center) { Icon(Icons.Camera, "Change banner", Modifier.size(20.dp), tint = Color.White) }
            }
            Box(Modifier.padding(start = 16.dp).offset(y = (-40).dp).clip(CircleShape).clickable { pickAvatar.launch(images) }, Alignment.Center) {
                Avatar(avatar, name, 88.dp, Modifier.border(4.dp, C.bg, CircleShape))
                Box(Modifier.size(38.dp).clip(CircleShape).background(Color(0x99000000)), Alignment.Center) { Icon(Icons.Camera, "Change picture", Modifier.size(17.dp), tint = Color.White) }
            }
            Column(Modifier.offset(y = (-20).dp).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                Text("Name", style = T.small)
                Field(name, { name = it.take(50) }, "Your name")
                Text("Bio  ${bio.codePointCount(0, bio.length)}/160", Modifier.padding(top = 8.dp), style = T.small)
                Field(bio, { if (it.codePointCount(0, it.length) <= 160) bio = it }, "Say something about yourself", singleLine = false)
                Text("Your @username comes from your Serika account.", Modifier.padding(top = 8.dp), style = T.small)
            }
        }
    }
}
