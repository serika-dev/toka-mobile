package dev.serika.toka.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Lists a swipe apart, under one header. Every page starts with that header: item 0 is what
 * scrolls away, item 1 the choices that stay once they reach [pinAt] pixels from where the
 * list begins. [still] holds both in place while the pages move under them, so it looks like
 * one header, and every finger lands in an ordinary list in an ordinary pager.
 */
@Stable
class Lanes(val pager: PagerState, val states: List<LazyListState>, private val pinAt: () -> Int) {
    /** The list being looked at. */
    val state get() = states[pager.currentPage]

    /** Whether the choices have reached their place at the top. */
    val pinned get() = pinned(state)

    /** A page with little on it is made long enough to have its header where the others have it. */
    internal var stretch by mutableStateOf(false)

    // Which pages were left with their choices pinned, so somewhere down the list.
    private val deep = HashSet<Int>()

    private fun pinned(s: LazyListState) = s.firstVisibleItemIndex > 1 || (s.layoutInfo.visibleItemsInfo.find { it.index == 1 }?.offset ?: Int.MAX_VALUE) <= pinAt()

    /** Before another page comes into view: its header where this one's is. Further down it keeps its place. */
    internal fun align(from: Int) {
        val s = states[from]
        val pin = pinned(s)
        stretch = pin || s.firstVisibleItemIndex > 0 || s.firstVisibleItemScrollOffset > 0
        if (pin) deep += from else deep.clear()
        for (i in states.indices) if (i != from && i !in deep) {
            if (pin) states[i].requestScrollToItem(1, -pinAt()) else states[i].requestScrollToItem(s.firstVisibleItemIndex, s.firstVisibleItemScrollOffset)
            if (pin) deep += i
        }
    }

    // Made once per page. A new one with every recomposition can be left behind with an old
    // position, when that happens while the page is only just coming into view.
    private val titles = states.indices.map { page -> Modifier.graphicsLayer { translationX = aside(page) * size.width } }
    private val rows = states.indices.map { page ->
        Modifier.graphicsLayer {
            translationX = aside(page) * size.width
            alpha = if (pinned) 0f else 1f
        }
    }

    private fun aside(page: Int) = pager.currentPage - page + pager.currentPageOffsetFraction

    /** For what scrolls away, on [page]. */
    fun still(page: Int): Modifier = titles[page]

    /** For the choices on [page]: gone while the ones at the top are there instead. */
    fun choices(page: Int): Modifier = rows[page]
}

@Composable
fun rememberLanes(states: List<LazyListState>, first: Int = 0, pinAt: Int = 0, count: () -> Int = { states.size }): Lanes {
    val pager = rememberPagerState(first, pageCount = count)
    val pin by rememberUpdatedState(pinAt)
    val lanes = remember(pager) { Lanes(pager, states) { pin } }
    LaunchedEffect(lanes) { snapshotFlow { pager.isScrollInProgress }.collect { if (it) lanes.align(pager.settledPage) } }
    return lanes
}

/** How tall what comes after the header has to be, so a short page lines up with a long one. */
@Composable
fun Lanes.least(top: Dp, bottom: Dp): Dp = if (!stretch) 0.dp else (with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } - top - bottom).coerceAtLeast(0.dp)

/** A row that scrolls sideways keeps the whole drag, also at its ends: the page around it doesn't turn. */
@Composable
fun Modifier.keepSideways(row: ScrollState): Modifier = nestedScroll(remember(row) {
    object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = if (row.maxValue > 0) Offset(available.x, 0f) else Offset.Zero

        override suspend fun onPostFling(consumed: Velocity, available: Velocity) = if (row.maxValue > 0) Velocity(available.x, 0f) else Velocity.Zero
    }
})

/**
 * How every pager here settles. Whenever something inside a pager stops scrolling, Compose has the
 * pager settle too, even when it never moved. A finger that lands in those few frames is taken for
 * catching the pager, so the wrong page turns. This one has nothing to do then, and does nothing.
 */
@Composable
fun settling(pager: PagerState): TargetedFlingBehavior {
    val usual = PagerDefaults.flingBehavior(pager)
    return remember(pager, usual) {
        object : TargetedFlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float, onRemainingDistanceUpdated: (Float) -> Unit): Float =
                if (abs(initialVelocity) < 1f && pager.currentPageOffsetFraction == 0f) initialVelocity else with(usual) { performFling(initialVelocity, onRemainingDistanceUpdated) }
        }
    }
}
