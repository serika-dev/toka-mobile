package dev.serika.toka.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Glass sheets from the bottom. Drawn over the app, not in their own window, so they can see through to it. */
object Sheets {
    @Stable
    internal class Entry {
        var content by mutableStateOf<@Composable () -> Unit>({})
        var dismiss: () -> Unit = {}
        var open by mutableStateOf(true)
    }

    internal val entries = mutableStateListOf<Entry>()
    val any get() = entries.isNotEmpty()

    @Composable
    fun Host() {
        for (e in entries.toList()) key(e) { One(e) }
    }

    @Composable
    private fun One(e: Entry) {
        val scope = rememberCoroutineScope()
        val keyboard = LocalSoftwareKeyboardController.current
        // How much of it is still below the edge: 1 is all of it.
        val hidden = remember { Animatable(1f) }
        var height by remember { mutableIntStateOf(4_000) }
        LaunchedEffect(e.open) {
            if (e.open) {
                keyboard?.hide()
                hidden.animateTo(0f, spring(0.82f, 420f))
            } else {
                hidden.animateTo(1f, Move.page())
                entries.remove(e)
            }
        }
        if (e.open) BackHandler { e.dismiss() }

        fun drag(dy: Float) = scope.launch {
            // Pulled up past the top it resists.
            val by = dy / height
            hidden.snapTo((hidden.value + if (hidden.value <= 0f && by < 0) by * 0.25f else by).coerceIn(-0.05f, 1f))
        }
        fun release(velocity: Float) {
            if (velocity > 1400f || (hidden.value > 0.3f && velocity > -500f)) e.dismiss() else scope.launch { hidden.animateTo(0f, Move.lively(), velocity / height) }
        }
        val nested = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (available.y >= 0 || hidden.value <= 0f) return Offset.Zero
                    drag(available.y)
                    return Offset(0f, available.y)
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (available.y <= 0 || source != NestedScrollSource.UserInput) return Offset.Zero
                    drag(available.y)
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (hidden.value <= 0.001f) return Velocity.Zero
                    release(available.y)
                    return available
                }
            }
        }

        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = 0.5f * (1f - hidden.value).coerceIn(0f, 1f)) }
                    .then(if (e.open) Modifier.tap { e.dismiss() } else Modifier),
            )
            Box(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)).padding(8.dp), Alignment.BottomCenter) {
                Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().onSizeChanged { height = it.height.coerceAtLeast(1) }
                        .offset { IntOffset(0, (hidden.value * (height + 60.dp.toPx())).roundToInt()) }
                        .glass(C.panel, 32.dp, 22.dp, 0.74f)
                        .pointerInput(Unit) {} // Taps between things don't reach the page behind.
                        .nestedScroll(nested)
                        .draggable(rememberDraggableState { drag(it) }, Orientation.Vertical, onDragStopped = { release(it) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.padding(top = 10.dp, bottom = 12.dp).size(38.dp, 5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.26f)))
                    e.content()
                }
            }
        }
    }
}

/** Shows [content] in a sheet for as long as this is part of the screen; it slides away by itself afterwards. */
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val entry = remember { Sheets.Entry() }
    SideEffect {
        entry.content = content
        entry.dismiss = onDismiss
    }
    DisposableEffect(entry) {
        Sheets.entries.add(entry)
        onDispose { entry.open = false }
    }
}
