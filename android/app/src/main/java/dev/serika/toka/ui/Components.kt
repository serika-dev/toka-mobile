package dev.serika.toka.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.Stable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.serika.toka.data.absolute

/** A hairline under a row. Drawn, not laid out: long lists stay cheap. */
fun Modifier.divider(color: Color = C.line) = drawBehind {
    drawLine(color, Offset(0f, size.height), Offset(size.width, size.height), 1f)
}

/** Clicks without a ripple, for places where the change itself is the feedback. */
@Composable
fun Modifier.tap(onClick: () -> Unit) = clickable(remember { MutableInteractionSource() }, null, onClick = onClick)

@Composable
fun Avatar(url: String?, name: String, size: Dp, modifier: Modifier = Modifier) {
    var failed by remember(url) { mutableStateOf(false) }
    val src = absolute(url)
    Box(modifier.size(size).clip(CircleShape).background(Color(0xFF1B1B28)), Alignment.Center) {
        if (src == null || failed) {
            Text(name.trim().take(1).uppercase().ifEmpty { "?" }, style = T.name.copy(fontSize = T.name.fontSize * (size.value / 40f)), color = C.accentBright)
        } else {
            AsyncImage(src, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
        }
    }
}

@Composable
fun RemoteImage(url: String?, description: String?, modifier: Modifier, scale: ContentScale = ContentScale.Crop, onError: () -> Unit = {}) {
    val context = LocalContext.current
    val request = remember(url) { ImageRequest.Builder(context).data(absolute(url)).crossfade(120).build() }
    AsyncImage(request, description, modifier, contentScale = scale, onError = { onError() })
}

@Composable
fun IconBtn(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = C.text, size: Dp = 22.dp, enabled: Boolean = true, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Box(
        modifier.press(touch, 0.84f).size(44.dp).clip(CircleShape).clickable(touch, null, enabled, label, Role.Button, onClick),
        Alignment.Center,
    ) { Icon(icon, label, Modifier.size(size), tint = if (enabled) tint else C.faint) }
}

enum class Look { Primary, Outline, Light, Danger, Soft }

@Composable
fun Btn(text: String, modifier: Modifier = Modifier, look: Look = Look.Primary, enabled: Boolean = true, busy: Boolean = false, tall: Boolean = false, icon: ImageVector? = null, onClick: () -> Unit) {
    val (bg, fg) = when (look) {
        Look.Primary -> C.accent to Color.White
        Look.Outline -> Color.Transparent to C.text
        Look.Light -> C.text to C.bg
        Look.Danger -> Color(0xFFDC2626) to Color.White
        Look.Soft -> C.accentSoft to C.accentBright
    }
    val touch = remember { MutableInteractionSource() }
    Row(
        modifier.press(touch, 0.95f).heightIn(min = if (tall) 52.dp else 38.dp)
            .graphicsLayer { alpha = if (enabled || busy) 1f else 0.45f }
            .clip(CircleShape).background(bg)
            .then(if (look == Look.Outline) Modifier.border(1.dp, C.lineStrong, CircleShape) else Modifier)
            .clickable(touch, null, enabled && !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (tall) 24.dp else 18.dp),
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), fg, 2.dp)
        } else {
            if (icon != null) {
                Icon(icon, null, Modifier.size(17.dp), tint = fg)
                Spacer(Modifier.width(7.dp))
            }
            Text(text, style = if (tall) T.button.copy(fontSize = T.body.fontSize) else T.button, color = fg, maxLines = 1)
        }
    }
}

@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Box(modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(size), C.accentBright, 2.5.dp) }
}

/**
 * A page whose controls float over it in glass. The content runs the full height
 * and gets the room to leave for them as padding. [edge]: darken what passes
 * under the status bar.
 */
@Composable
fun GlassPage(
    bar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    barHeight: Dp = 60.dp,
    edge: Boolean = true,
    foot: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val glass = rememberGlassBackdrop()
    val density = LocalDensity.current
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + barHeight
    var below by remember { mutableStateOf(0.dp) }
    Box(modifier.fillMaxSize().background(C.bg)) {
        Box(Modifier.fillMaxSize().glassSource(glass).background(C.bg)) { content(PaddingValues(top = top, bottom = below)) }
        if (edge) Box(Modifier.fillMaxWidth().height(top + 18.dp).drawBehind { drawRect(Brush.verticalGradient(0f to C.bg.copy(alpha = 0.94f), 0.45f to C.bg.copy(alpha = 0.72f), 1f to Color.Transparent)) })
        CompositionLocalProvider(LocalGlassBackdrop provides glass) {
            Box(Modifier.statusBarsPadding().fillMaxWidth()) { bar() }
            if (foot != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { below = with(density) { it.height.toDp() } }) { foot() }
        }
    }
}

/** How far a floating bar has been scrolled out of the way: 0 is all there, 1 is gone. */
@Stable
class BarHide {
    internal val at = Animatable(0f)
    val value get() = at.value

    suspend fun show() = at.animateTo(0f, Move.page()).let { }
}

/** Slides a bar up as the content under it is scrolled down, and back as soon as it's scrolled up. */
@Composable
fun rememberBarHide(range: Dp = 72.dp): Pair<BarHide, NestedScrollConnection> {
    val scope = rememberCoroutineScope()
    val px = with(LocalDensity.current) { range.toPx() }
    return remember(px) {
        val hide = BarHide()
        hide to object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y != 0f) scope.launch { hide.at.snapTo((hide.at.value - consumed.y / px).coerceIn(0f, 1f)) }
                // Pulled at the top: it has to be there.
                else if (available.y > 0f && hide.at.value > 0f) scope.launch { hide.show() }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                // Never left halfway.
                if (hide.at.value > 0f && hide.at.value < 1f) scope.launch { hide.at.animateTo(if (hide.at.value > 0.5f) 1f else 0f, Move.page()) }
                return Velocity.Zero
            }
        }
    }
}

/**
 * A tab with a [BigTitle] as its list's first item. Once that has scrolled away,
 * the same title shows small in glass.
 */
@Composable
fun TitledPage(title: String, state: LazyListState, content: @Composable (PaddingValues) -> Unit) {
    val small by remember(state) { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 90 } }
    GlassPage({
        AnimatedVisibility(small, Modifier.padding(14.dp, 8.dp), enter = fadeIn() + scaleIn(Move.lively(), 0.8f), exit = fadeOut() + scaleOut(Move.page(), 0.8f)) {
            Box(Modifier.height(44.dp).glass().padding(horizontal = 18.dp), Alignment.Center) { Text(title, style = T.heading) }
        }
    }, barHeight = 8.dp, edge = small, content = content)
}

/** The big title a tab opens with. It scrolls away with the page. */
@Composable
fun BigTitle(text: String, subtitle: String? = null, modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 6.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, style = T.big, maxLines = 1)
            if (subtitle != null) Text(subtitle, style = T.small)
        }
        end()
    }
}

/** The usual page: a back button, a title and maybe some actions. */
@Composable
fun Page(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}, foot: (@Composable () -> Unit)? = null, content: @Composable (PaddingValues) -> Unit) =
    GlassPage({ TopBar(title, subtitle, onBack, actions) }, modifier, foot = foot, content = content)

@Composable
fun TopBar(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (onBack != null) GlassBtn(Icons.Back, "Back", onClick = onBack)
        Box(Modifier.weight(1f)) { Column(Modifier.heightIn(min = 44.dp).glass().padding(horizontal = 18.dp), Arrangement.Center) {
            Text(title, style = T.heading, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = T.small.copy(fontSize = T.small.fontSize * 0.88f, lineHeight = T.small.lineHeight * 0.82f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        } }
        actions()
    }
}

@Composable
fun Empty(icon: ImageVector, title: String, body: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(60.dp).clip(RoundedCornerShape(20.dp)).background(C.accentSoft), Alignment.Center) { Icon(icon, null, Modifier.size(26.dp), tint = C.accentBright) }
        Text(title, Modifier.padding(top = 18.dp), style = T.title, textAlign = TextAlign.Center)
        if (body != null) Text(body, Modifier.padding(top = 6.dp), style = T.body, color = C.muted, textAlign = TextAlign.Center)
        if (action != null) Box(Modifier.padding(top = 20.dp)) { action() }
    }
}

@Composable
fun Failed(message: String, modifier: Modifier = Modifier, onRetry: () -> Unit) =
    Empty(Icons.Offline, "Couldn’t load this", message, modifier) { Btn("Try again", look = Look.Outline, icon = Icons.Refresh, onClick = onRetry) }

/** Grey shapes while a list loads for the very first time. */
@Composable
fun PostSkeletons(count: Int = 6) {
    val alpha by rememberInfiniteTransition(label = "skeleton").animateFloat(0.45f, 1f, infiniteRepeatable(tween(750), RepeatMode.Reverse), label = "alpha")
    Column(Modifier.graphicsLayer { this.alpha = alpha }.semantics { contentDescription = "Loading" }) {
        repeat(count) { i ->
            Row(Modifier.fillMaxWidth().divider().padding(16.dp), Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(C.raised))
                Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
                    Bone(0.42f)
                    Bone(1f)
                    Bone(if (i % 2 == 0) 0.7f else 0.5f)
                    if (i % 3 == 1) Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(16.dp)).background(C.raised))
                }
            }
        }
    }
}

@Composable
private fun Bone(width: Float) = Box(Modifier.fillMaxWidth(width).height(12.dp).clip(CircleShape).background(C.raised))

@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    singleLine: Boolean = true,
    round: Boolean = false,
    glass: Boolean = false,
    options: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    transformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    val shape = if (round) CircleShape else RoundedCornerShape(16.dp)
    BasicTextField(
        value, onChange, modifier.fillMaxWidth(),
        textStyle = T.body, singleLine = singleLine, maxLines = if (singleLine) 1 else 6, keyboardOptions = options, keyboardActions = actions,
        visualTransformation = transformation, cursorBrush = SolidColor(C.accentBright),
        decorationBox = { inner ->
            Row(
                Modifier.heightIn(min = if (round) 44.dp else 54.dp).then(if (glass) Modifier.glass() else Modifier.clip(shape).background(C.field)).padding(PaddingValues(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) Icon(icon, null, Modifier.padding(end = 10.dp).size(18.dp), tint = C.muted)
                Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                    if (value.isEmpty()) Placeholder(placeholder)
                    inner()
                }
                trailing?.invoke()
            }
        },
    )
}

@Composable
fun Placeholder(text: String, style: TextStyle = T.body) = Text(text, style = style, color = C.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** `keep`: leave the menu to the item, which shows something else in its place. */
data class MenuItem(val label: String, val icon: ImageVector, val danger: Boolean = false, val keep: Boolean = false, val onClick: () -> Unit)

/** A menu as a bottom sheet, within reach of the thumb. */
@Composable
fun MenuSheet(items: List<MenuItem>, onDismiss: () -> Unit) {
    Sheet(onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 10.dp)) {
            for (item in items) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(18.dp)).clickable { if (!item.keep) onDismiss(); item.onClick() }.padding(horizontal = 16.dp, vertical = 15.dp),
                    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
                ) {
                    val tint = if (item.danger) C.danger else C.text
                    Icon(item.icon, null, Modifier.size(21.dp), tint = if (item.danger) C.danger else C.muted)
                    Text(item.label, style = T.body.copy(fontWeight = T.name.fontWeight), color = tint)
                }
            }
        }
    }
}

@Composable
fun Confirm(title: String, body: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = Sheet(onDismiss) {
    Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
        Text(title, style = T.title)
        Text(body, Modifier.padding(top = 8.dp, bottom = 22.dp), style = T.body, color = C.muted)
        Btn(action, Modifier.fillMaxWidth(), Look.Danger, tall = true) { onDismiss(); onConfirm() }
        Spacer(Modifier.height(10.dp))
        Btn("Cancel", Modifier.fillMaxWidth(), Look.Outline, tall = true, onClick = onDismiss)
    }
}
