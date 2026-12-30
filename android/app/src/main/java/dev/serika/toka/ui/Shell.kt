package dev.serika.toka.ui

import dev.serika.toka.ui.screens.FollowRequestsScreen
import dev.serika.toka.ui.screens.DeleteProfileScreen
import dev.serika.toka.ui.screens.PeopleListsScreen
import dev.serika.toka.ui.screens.NewMessageSheet
import dev.serika.toka.ui.screens.MembersScreen
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.core.animateFloatAsState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.serika.toka.BuildConfig
import dev.serika.toka.data.Store
import dev.serika.toka.ui.screens.BookmarksScreen
import dev.serika.toka.ui.screens.ComposeScreen
import dev.serika.toka.ui.screens.ConversationScreen
import dev.serika.toka.ui.screens.EditProfileScreen
import dev.serika.toka.ui.screens.ExploreScreen
import dev.serika.toka.ui.screens.FollowListsScreen
import dev.serika.toka.ui.screens.HomeScreen
import dev.serika.toka.ui.screens.MessagesScreen
import dev.serika.toka.ui.screens.NotificationsScreen
import dev.serika.toka.ui.screens.ProfileScreen
import dev.serika.toka.ui.screens.SettingsScreen
import dev.serika.toka.ui.screens.SignInScreen
import dev.serika.toka.ui.screens.ThreadScreen
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/** The tab that's already open was tapped again. */
object Reselect {
    val flow = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    fun fire(tab: String) {
        flow.tryEmit(tab)
    }
}

private val TABS = listOf(
    Tab("home", "Home", Icons.Home), Tab("explore", "Explore", Icons.Search), Tab("notifications", "Notifications", Icons.Bell),
    Tab("messages", "Messages", Icons.Mail), Tab("me", "Profile", Icons.User),
)

/** Room under a tab's own content for the floating bar. */
val TAB_ROOM = 116.dp

/** The whole app: tabs, pages over them, sheets, the picture viewer and the snackbar. */
@Composable
fun Shell(store: Store, open: String?, onOpened: () -> Unit) {
    val context = LocalContext.current
    val controller = rememberNavController()
    val nav = remember { Nav(context, controller, store::mayWrite) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val glass = rememberGlassBackdrop()

    LaunchedEffect(Unit) {
        store.notices.collect { message ->
            snackbar.currentSnackbarData?.dismiss()
            scope.launch { snackbar.showSnackbar(message) }
        }
    }

    // Whoever signs in next starts at home, not where the last person was.
    val wasIn = remember { booleanArrayOf(store.signedIn) }
    LaunchedEffect(store.signedIn) {
        if (wasIn[0] && !store.signedIn) nav.tab("home")
        wasIn[0] = store.signedIn
    }

    CompositionLocalProvider(LocalStore provides store, LocalNav provides nav) {
        Box(Modifier.fillMaxSize().background(C.bg)) {
            // Only recorded while a sheet needs something to see through to.
            Box(Modifier.fillMaxSize().then(if (Sheets.any) Modifier.glassSource(glass).background(C.bg) else Modifier)) {
                val door = !store.signedIn && (!store.guest || store.asking)
                AnimatedContent(door, transitionSpec = { fadeIn(tween(260)) + scaleIn(tween(320, easing = OUT), 0.96f) togetherWith fadeOut(tween(160)) }, label = "door") { closed ->
                    if (closed) SignInScreen() else {
                        Screens(controller, nav)
                        LaunchedEffect(open) {
                            if (open != null) {
                                if (open != "/" && !nav.path(open)) nav.web(BuildConfig.BASE_URL + open)
                                onOpened()
                            }
                        }
                    }
                }
            }
            if (store.terms != null) TermsSheet()
            if (store.signedIn) store.me?.legalUpdate?.let { LegalUpdateDialog(it) }
            CompositionLocalProvider(LocalGlassBackdrop provides glass) { Sheets.Host() }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 78.dp)) {
                Text(it.visuals.message, Modifier.padding(16.dp).widthIn(max = 480.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xF0262633)).padding(18.dp, 13.dp), style = T.body)
            }
            Viewer.Host()
            EmbedPlayer.Host()
        }
    }
}

private val OUT = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private const val MS = 420

/** Pages slide in over the one below, which drifts aside and dims. Under a finger they move with it. */
@Composable
private fun Screens(controller: NavHostController, nav: Nav) {
    fun <T> back(): FiniteAnimationSpec<T> = if (nav.dragging) tween(320, easing = LinearEasing) else tween(MS, easing = OUT)
    NavHost(
        controller, "tabs", Modifier.fillMaxSize(),
        enterTransition = { slideInHorizontally(tween(MS, easing = OUT)) { it } },
        exitTransition = { slideOutHorizontally(tween(MS, easing = OUT)) { -it / 4 } + fadeOut(tween(MS, easing = OUT), 0.45f) },
        popEnterTransition = { slideInHorizontally(back()) { -it / 4 } + fadeIn(back(), 0.45f) },
        popExitTransition = { slideOutHorizontally(back()) { it } },
    ) {
        composable("tabs") { Tabs(nav) }
        composable("tweet/{id}") { Pushed { ThreadScreen("tweet", it.arguments!!.getString("id")!!) } }
        composable("reply/{id}") { Pushed { ThreadScreen("reply", it.arguments!!.getString("id")!!) } }
        composable("user/{name}") { Pushed { ProfileScreen(it.arguments!!.getString("name")!!) } }
        composable("search?q={q}") { Pushed { ExploreScreen(it.arguments!!.getString("q").orEmpty()) } }
        composable("dm/{kind}/{id}") { Pushed { ConversationScreen(it.arguments!!.getString("kind")!!, it.arguments!!.getString("id")!!) } }
        composable("people/{name}/{which}") { Pushed { if (it.arguments?.getString("which") == "members") MembersScreen(it.arguments?.getString("name").orEmpty()) else FollowListsScreen(it.arguments?.getString("name").orEmpty(), it.arguments?.getString("which") == "following") } }
        composable("follow-requests") { Pushed { FollowRequestsScreen() } }
        composable("bookmarks") { Pushed { BookmarksScreen() } }
        composable("settings") { Pushed { SettingsScreen() } }
        composable("people-lists") { Pushed { PeopleListsScreen() } }
        composable("delete-profile") { Pushed { DeleteProfileScreen() } }
        composable("edit-profile") { Pushed { EditProfileScreen() } }
        composable(
            "compose?reply={reply}&quote={quote}&edit={edit}&text={text}",
            listOf("reply", "quote", "edit", "text").map { navArgument(it) { type = NavType.StringType; defaultValue = "" } },
            enterTransition = { slideInVertically(tween(MS, easing = OUT)) { it } },
            popExitTransition = { slideOutVertically(tween(320, easing = CubicBezierEasing(0.4f, 0f, 0.8f, 0.4f))) { it } },
        ) { e ->
            fun arg(name: String) = e.arguments?.getString(name)?.ifEmpty { null }
            Pushed(swipe = false) { ComposeScreen(arg("reply"), arg("quote"), arg("edit"), arg("text").orEmpty()) }
        }
    }
}

/** A page over the tabs: rounded while it moves, and swiped right to go back. */
@Composable
private fun AnimatedContentScope.Pushed(swipe: Boolean = true, content: @Composable () -> Unit) {
    val round = transition.animateDp(label = "round") { if (it == EnterExitState.Visible) 0.dp else 34.dp }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            if (round.value > 0.5.dp) {
                clip = true
                shape = RoundedCornerShape(round.value)
            }
        }.then(if (swipe) Modifier.swipeBack() else Modifier),
    ) { content() }
}

/** The five tabs side by side. Swiping goes to the next one, with the highlight in the bar under your finger. */
@Composable
private fun Tabs(nav: Nav) {
    val store = LocalStore.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState { TABS.size }
    val place = rememberPlace(pager)
    val glass = rememberGlassBackdrop()

    // A tapped tab doesn't slide past the ones between: the old one slips out, the new one in.
    val shift = remember { Animatable(0f) }
    var side by remember { mutableFloatStateOf(1f) }
    val job = remember { arrayOfNulls<Job>(1) }
    var writing by remember { mutableStateOf(false) }
    fun go(i: Int) {
        job[0]?.cancel()
        job[0] = scope.launch {
            launch { place.go(i) }
            if (i != pager.currentPage) {
                side = if (i > pager.currentPage) 1f else -1f
                shift.animateTo(1f, tween(70, easing = LinearEasing))
                pager.scrollToPage(i)
                shift.snapTo(-1f)
            } else if (pager.currentPageOffsetFraction != 0f) pager.animateScrollToPage(i)
            shift.animateTo(0f, Move.page())
        }
    }
    LaunchedEffect(Unit) { for (route in nav.tabs) go(TABS.indexOfFirst { it.route == route }.coerceAtLeast(0)) }
    BackHandler(pager.currentPage != 0) { go(0) }

    Box(Modifier.fillMaxSize().background(C.bg)) {
        Box(Modifier.fillMaxSize().glassSource(glass).background(C.bg)) {
            HorizontalPager(
                pager,
                Modifier.fillMaxSize().graphicsLayer {
                    alpha = 1f - abs(shift.value)
                    translationX = -side * shift.value * 40.dp.toPx()
                },
                key = { it }, flingBehavior = settling(pager),
            ) { page ->
                val active = pager.settledPage == page
                when (TABS[page].route) {
                    "home" -> HomeScreen()
                    "explore" -> ExploreScreen()
                    "notifications" -> if (store.signedIn) NotificationsScreen(active) else SignInWall(Icons.Bell, "Your notifications", "Sign in to see likes, replies and new followers.")
                    "messages" -> if (store.signedIn) MessagesScreen(active) else SignInWall(Icons.Mail, "Your messages", "Sign in to read and send your SerikaCord DMs.")
                    else -> if (store.signedIn) ProfileScreen(null) else SignInWall(Icons.User, "Your profile", "Sign in to post, follow people and set up your profile.")
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(130.dp).drawBehind { drawRect(Brush.verticalGradient(listOf(Color.Transparent, C.bg.copy(alpha = 0.85f)))) })
        if (writing) NewMessageSheet { writing = false }
        CompositionLocalProvider(LocalGlassBackdrop provides glass) {
            Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = 8.dp).widthIn(max = 520.dp), verticalAlignment = Alignment.CenterVertically) {
                TabPill(TABS, place, pager.currentPage, { when (it.route) { "notifications" -> store.unreadNotifications; "messages" -> store.unreadMessages; else -> 0 } }, Modifier.weight(1f)) { i ->
                    if (i == pager.currentPage && place.at.targetValue == i.toFloat()) Reselect.fire(TABS[i].route)
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    go(i)
                }
                // One button that turns with the tab: a post, or in Messages a message.
                val messages = TABS[pager.currentPage].route == "messages"
                val touch = remember { MutableInteractionSource() }
                Box(
                    Modifier.padding(start = 10.dp).press(touch).size(58.dp).glass(C.accent, tintAlpha = 0.82f)
                        .clickable(touch, null, true, if (messages) "New message" else "New post", Role.Button) { if (!messages) nav.compose() else if (store.mayAct()) writing = true },
                    Alignment.Center,
                ) {
                    val turn by animateFloatAsState(if (messages) 1f else 0f, Move.lively(), label = "turn")
                    Icon(Icons.Feather, if (messages) null else "New post", Modifier.size(24.dp).graphicsLayer { val t = turn.coerceIn(0f, 1f); alpha = 1f - t; rotationZ = 50f * turn; scaleX = 1f - 0.5f * t; scaleY = scaleX }, tint = Color.White)
                    Icon(Icons.FeatherPlus, if (messages) "New message" else null, Modifier.size(25.dp).graphicsLayer { val t = turn.coerceIn(0f, 1f); alpha = t; rotationZ = -50f * (1f - turn); scaleX = 0.5f + 0.5f * t; scaleY = scaleX }, tint = Color.White)
                }
            }
        }
    }
}

/** Asked once, before the first post, reply or message. */
@Composable
private fun TermsSheet() {
    val store = LocalStore.current
    val nav = LocalNav.current
    Sheet({ store.terms = null }) {
        Column(Modifier.navigationBarsPadding().padding(24.dp, 4.dp, 24.dp, 16.dp)) {
            Text("Before you post", style = T.title)
            Text("Be kind, and only share what you have the right to share. No harassment, no hate, nothing illegal, and never anything that endangers a child. You can report or block anyone.", Modifier.padding(top = 8.dp), style = T.body, color = C.muted)
            Row(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(20.dp)) {
                Text("Terms of service", Modifier.tap { nav.web("${BuildConfig.BASE_URL}/terms") }.padding(vertical = 6.dp), style = T.button, color = C.accentBright)
                Text("Child safety", Modifier.tap { nav.web("${BuildConfig.BASE_URL}/child-safety") }.padding(vertical = 6.dp), style = T.button, color = C.accentBright)
            }
            Btn("I agree to the terms", Modifier.fillMaxWidth(), tall = true) { store.acceptTerms() }
        }
    }
}

@Composable
private fun SignInWall(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String) {
    val store = LocalStore.current
    Box(Modifier.fillMaxSize(), Alignment.Center) { Empty(icon, title, body) { Btn("Sign in") { store.asking = true } } }
}
