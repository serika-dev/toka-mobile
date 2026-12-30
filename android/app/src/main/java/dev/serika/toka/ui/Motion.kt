package dev.serika.toka.ui

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Velocity

/** Springs, so anything can be caught or redirected halfway without a jump. */
object Move {
    /** Whole pages and sheets: quick, no overshoot. */
    fun <T> page() = spring<T>(dampingRatio = 0.95f, stiffness = 420f)

    /** Small things that may bounce a little. */
    fun <T> lively() = spring<T>(dampingRatio = 0.66f, stiffness = 380f)

    /** Something under a finger. */
    fun <T> follow() = spring<T>(dampingRatio = 0.82f, stiffness = 900f)
}

/** Gives a little under the finger. Runs in the draw phase only. */
@Composable
fun Modifier.press(touch: MutableInteractionSource, down: Float = 0.9f): Modifier {
    val pressed by touch.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) down else 1f, spring(0.55f, Spring.StiffnessMediumLow), label = "press")
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** Feeds a drag into the same back gesture the system's edge swipe uses, so the page follows the finger. */
private class BackDrag(private val dispatcher: OnBackPressedDispatcher, private val nav: Nav) {
    var width = 1f
    var active = false
        private set
    private var x = 0f

    private fun event() = BackEventCompat(x, 0f, (x / width).coerceIn(0f, 1f), BackEventCompat.EDGE_LEFT)

    fun start() {
        if (active) return
        active = true
        x = 0f
        nav.dragging = true
        dispatcher.dispatchOnBackStarted(event())
    }

    fun move(dx: Float) {
        if (!active) return
        x = (x + dx).coerceIn(0f, width)
        dispatcher.dispatchOnBackProgressed(event())
    }

    fun end(velocity: Float) {
        if (!active) return
        active = false
        // Far enough, or flicked. A flick back to the left always cancels.
        if (velocity > 900f || (x > width * 0.38f && velocity > -300f)) dispatcher.onBackPressed() else dispatcher.dispatchOnBackCancelled()
    }
}

/**
 * Swipe right anywhere on a page to go back. Rows and pagers inside it get the
 * drag first; once a pager is at its first page, the rest of the drag comes here.
 */
@Composable
fun Modifier.swipeBack(): Modifier {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher ?: return this
    val nav = LocalNav.current
    val drag = remember(dispatcher) { BackDrag(dispatcher, nav) }
    val nested = remember(drag) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!drag.active) return Offset.Zero
                drag.move(available.x)
                return available
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.x <= 0f || consumed.x != 0f) return Offset.Zero
                drag.start()
                drag.move(available.x)
                return Offset(available.x, 0f)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!drag.active) return Velocity.Zero
                drag.end(available.x)
                return available
            }
        }
    }
    return onSizeChanged { drag.width = it.width.toFloat().coerceAtLeast(1f) }
        .nestedScroll(nested)
        .pointerInput(drag) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val tracker = VelocityTracker()
                var over = 0f
                val begun = awaitHorizontalTouchSlopOrCancellation(down.id) { change, slop ->
                    if (slop > 0f) {
                        change.consume()
                        over = slop
                    }
                } ?: return@awaitEachGesture
                drag.start()
                drag.move(over)
                tracker.addPointerInputChange(begun)
                val finished = horizontalDrag(begun.id) { change ->
                    drag.move(change.position.x - change.previousPosition.x)
                    tracker.addPointerInputChange(change)
                    change.consume()
                }
                drag.end(if (finished) tracker.calculateVelocity().x else -1000f)
            }
        }
}
