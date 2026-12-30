package dev.serika.toka.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private const val HOLD_MS = 170L
private val INSET = 5.dp

/** Where a highlight is, counted in slots. It follows a swiped pager exactly, and springs when something is tapped. */
@Stable
class Place(start: Int, internal val pager: PagerState? = null) {
    val at = Animatable(start.toFloat())

    /** Outlives the switch it's drawn in: that can leave the screen with its page, halfway. */
    internal var scope: CoroutineScope? = null

    /** Where a tap is taking it. The pager's own way there is ignored until it arrives. */
    internal var bound: Int? = null

    suspend fun go(to: Int) {
        bound = to.takeIf { pager != null && (pager.currentPage != to || pager.currentPageOffsetFraction != 0f) }
        at.animateTo(to.toFloat(), Move.lively())
    }
}

@Composable
fun rememberPlace(pager: PagerState): Place {
    val place = remember(pager) { Place(pager.currentPage, pager) }
    place.scope = rememberCoroutineScope()
    LaunchedEffect(place) {
        launch { pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) place.bound = null } }
        launch { snapshotFlow { pager.isScrollInProgress }.collect { if (!it && place.bound == pager.currentPage) place.bound = null } }
        snapshotFlow { pager.currentPage + pager.currentPageOffsetFraction }.drop(1).collect { if (place.bound == null) launch { place.at.snapTo(it) } else if (it == place.bound?.toFloat()) place.bound = null }
    }
    return place
}

/**
 * A glass pill with a highlight that is always exactly at [place] (1.5 is halfway
 * between the second and third slot). Tap a slot, or hold and slide along it: the
 * highlight lifts, follows the finger, stretches with speed and ticks as it
 * passes each slot.
 */
@Composable
fun GlassPill(
    count: Int,
    place: Animatable<Float, AnimationVector1D>,
    height: Dp,
    modifier: Modifier = Modifier,
    highlight: Color = Color.White.copy(alpha = 0.1f),
    scope: CoroutineScope = rememberCoroutineScope(),
    onSelect: (Int) -> Unit,
    slot: @Composable RowScope.(index: Int, nearness: () -> Float, lift: () -> Float) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val select by rememberUpdatedState(onSelect)
    var held by remember { mutableStateOf(false) }
    val lift = animateFloatAsState(if (held) 1f else 0f, spring(0.6f, Spring.StiffnessMediumLow), label = "lift")

    Box(
        modifier.fillMaxWidth().height(height)
            .graphicsLayer {
                val grow = 1f + 0.025f * lift.value
                scaleX = grow
                scaleY = grow
            }
            .glass()
            .pointerInput(count) {
                awaitEachGesture {
                    // Watched before the slots see it: a plain tap still reaches them,
                    // only a hold or a slide is taken over.
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val inset = INSET.toPx()
                    val wide = (size.width - inset * 2) / count
                    fun toPlace(x: Float) = ((x - inset) / wide - 0.5f).coerceIn(0f, count - 1f)

                    val start = down.position.x
                    var taken = true
                    withTimeoutOrNull(HOLD_MS) {
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                taken = false
                                break
                            }
                            if (abs(change.position.x - start) > viewConfiguration.touchSlop) break
                        }
                    }
                    if (!taken) return@awaitEachGesture

                    held = true
                    var over = toPlace(start).roundToInt()
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    scope.launch { place.animateTo(toPlace(start), Move.follow()) }
                    var x = start
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        x = change.position.x
                        val target = toPlace(x)
                        scope.launch { place.animateTo(target, Move.follow()) }
                        if (target.roundToInt() != over) {
                            over = target.roundToInt()
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                        if (!change.pressed) break
                    }
                    held = false
                    val landing = toPlace(x).roundToInt()
                    scope.launch { place.animateTo(landing.toFloat(), Move.lively()) }
                    select(landing)
                }
            },
    ) {
        Box(
            Modifier.matchParentSize()
                .layout { it, room ->
                    val inset = INSET.roundToPx()
                    val wide = (room.maxWidth - inset * 2).toFloat() / count
                    val spot = it.measure(Constraints.fixed(wide.roundToInt().coerceAtLeast(0), (room.maxHeight - inset * 2).coerceAtLeast(0)))
                    layout(room.maxWidth, room.maxHeight) { spot.place((inset + wide * place.value).roundToInt(), inset) }
                }
                .graphicsLayer {
                    // Speed pulls it long and thin; holding lifts it off the glass.
                    // Reading `isRunning` and `value` has this worked out again on the way, and once more at the end.
                    val pull = if (place.isRunning && !place.value.isNaN()) (abs(place.velocity) * 0.022f).coerceAtMost(0.24f) else 0f
                    scaleX = 1f + pull + 0.07f * lift.value
                    scaleY = 1f - pull * 0.55f + 0.11f * lift.value
                }
                .clip(CircleShape)
                .drawBehind {
                    drawRect(highlight)
                    drawRect(Color.White.copy(alpha = 0.1f * lift.value))
                },
        )
        Row(Modifier.fillMaxSize().padding(horizontal = INSET)) {
            for (i in 0 until count) slot(i, { (1f - abs(place.value - i)).coerceIn(0f, 1f) }, { lift.value })
        }
    }
}

class Tab(val route: String, val label: String, val icon: ImageVector)

/** The app's tabs. Icons light up as the highlight slides across them. */
@Composable
fun TabPill(tabs: List<Tab>, place: Place, selected: Int, badge: (Tab) -> Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val me = LocalStore.current.me
    GlassPill(tabs.size, place.at, 58.dp, modifier, C.accent.copy(alpha = 0.24f), onSelect = onSelect) { i, near, lift ->
        val tab = tabs[i]
        val touch = remember { MutableInteractionSource() }
        Box(
            Modifier.weight(1f).fillMaxHeight().press(touch, 0.86f)
                .selectable(i == selected, touch, null, role = Role.Tab) { onSelect(i) },
            Alignment.Center,
        ) {
            val grow = Modifier.graphicsLayer {
                val s = 1f + near() * (0.05f + 0.14f * lift())
                scaleX = s
                scaleY = s
            }
            if (tab.route == "me" && me?.avatar != null) {
                Box(grow.semantics { contentDescription = tab.label }.size(30.dp).clip(CircleShape).drawBehind { drawRect(C.accentBright.copy(alpha = near())) }, Alignment.Center) { Avatar(me.avatar, me.name, 26.dp) }
            } else {
                Icon(tab.icon, tab.label, grow.size(25.dp).graphicsLayer { alpha = 1f - near() }, tint = Color.White.copy(alpha = 0.66f))
                Icon(tab.icon, null, grow.size(25.dp).graphicsLayer { alpha = near() }, tint = Color(0xFFC9B8FF))
            }
            val n = badge(tab)
            if (n > 0) Text(
                if (n > 99) "99+" else "$n", Modifier.offset(13.dp, (-11).dp).clip(CircleShape).background(C.accent).padding(5.dp, 0.dp),
                style = T.small.copy(fontSize = T.small.fontSize * 0.78f, lineHeight = T.small.lineHeight * 0.88f, fontWeight = T.name.fontWeight), color = Color.White,
            )
        }
    }
}

/** A few choices in glass. */
@Composable
fun GlassSegments(labels: List<String>, place: Place, selected: Int, modifier: Modifier = Modifier, height: Dp = 44.dp, onSelect: (Int) -> Unit) {
    val scope = place.scope ?: rememberCoroutineScope()
    val pick = { i: Int ->
        scope.launch { place.go(i) }
        onSelect(i)
    }
    GlassPill(labels.size, place.at, height, modifier, scope = scope, onSelect = pick) { i, near, _ ->
        val touch = remember { MutableInteractionSource() }
        Box(Modifier.weight(1f).fillMaxHeight().press(touch, 0.94f).selectable(selected == i, touch, null, role = Role.Tab) { pick(i) }, Alignment.Center) {
            Text(labels[i], Modifier.graphicsLayer { alpha = 0.6f + 0.4f * near() }, style = T.button, maxLines = 1)
        }
    }
}
