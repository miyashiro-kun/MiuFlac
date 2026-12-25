package com.ian.miuflac

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.*
import kotlinx.coroutines.launch

/** How far past both edges a list keeps composing, so the cards behind a pile exist. */
internal val Overscan = 220.dp

private val Peek = 10.dp      // visible sliver of each card in a pile
private const val LAYERS = 2  // cards showing behind the front one
private val BottomGap = 12.dp // space under the bottom pile
private val Collapsed = 96.dp // taller cards scroll this much before they pin

/** Makes a list taller than its slot by [Overscan] on both ends. Pair it with the same content padding. */
internal fun Modifier.overscan() = clipToBounds().layout { measurable, constraints ->
    val extra = Overscan.roundToPx()
    val height = constraints.maxHeight + 2 * extra
    val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(placeable.width, constraints.maxHeight) { placeable.place(0, -extra) }
}

private class Place(val shift: Float = 0f, val depth: Float = 0f, val top: Boolean = false, val index: Int = 0)

private fun Density.place(state: LazyListState, key: Any, first: Int, gap: Dp): Place {
    val info = state.layoutInfo
    val me = info.visibleItemsInfo.find { it.key == key } ?: return Place()
    val extra = Overscan.roundToPx()
    val origin = info.viewportStartOffset + extra
    val height = info.viewportSize.height - 2 * extra
    val y = (me.offset - origin).toFloat()
    val pad = (Peek * LAYERS).toPx()
    val step = min(me.size.toFloat(), Collapsed.toPx()) + gap.toPx()
    val tall = max(0f, me.size - Collapsed.toPx())

    val above = pad - tall - y
    if (above > 0) {
        val depth = above / step
        val target = pad - tall - min(depth, LAYERS.toFloat()) * Peek.toPx()
        return Place(target - y, depth, true, me.index)
    }
    val line = height - pad - BottomGap.toPx() + tall
    val below = y + me.size - line
    if (below > 0) {
        val depth = below / step
        val peek = min(depth, LAYERS.toFloat()) * Peek.toPx()
        var target = line + peek - me.size
        // never pull a card up over whatever sits above the list's first card
        info.visibleItemsInfo.find { it.index == first }?.let { target = max(target, it.offset - origin + peek) }
        val shift = min(0f, target - y)
        if (shift < 0f) return Place(shift, depth, false, me.index)
    }
    return Place()
}

/**
 * A list card that piles up at the top and bottom edges instead of leaving the screen.
 * [first] is the list index of the first card. [content] gets false while the card is in a pile.
 */
@Composable
internal fun Stacked(state: LazyListState, key: Any, first: Int, gap: Dp, shape: Shape,
                     modifier: Modifier = Modifier, content: @Composable (front: Boolean) -> Unit) {
    val density = LocalDensity.current
    val order by remember(key, first, density) {
        derivedStateOf {
            val p = density.place(state, key, first, gap)
            // the closer to the readable cards, the higher it is drawn
            if (p.depth == 0f) 0f else if (p.top) p.index - 10_000f else -p.index - 10_000f
        }
    }
    // a card that is still mostly uncovered can be swiped
    val front by remember(key, first, density) { derivedStateOf { density.place(state, key, first, gap).depth < 0.5f } }
    Box(modifier.zIndex(order)
        .graphicsLayer {
            val p = place(state, key, first, gap)
            val d = min(p.depth, LAYERS.toFloat())
            translationY = p.shift
            scaleX = 1f - 0.05f * d
            scaleY = scaleX
            transformOrigin = TransformOrigin(0.5f, if (p.top) 0f else 1f)
            alpha = (LAYERS + 1 - p.depth).coerceIn(0f, 1f)
        }
        .drawWithContent {
            drawContent()
            // shade and outline, so cards of the same colour stay apart
            val d = min(place(state, key, first, gap).depth, 1f)
            if (d > 0f) {
                val outline = shape.createOutline(size, layoutDirection, this)
                drawOutline(outline, Color.Black, alpha = 0.2f * d)
                drawOutline(outline, Color.White, alpha = 0.15f * d, style = Stroke(1.dp.toPx()))
            }
        }) { content(front) }
}

/**
 * Swipe either way to remove. Only a clearly sideways drag counts, and the card must travel
 * almost half its width: a quick flick or a slanted scroll does nothing.
 */
@Composable
internal fun Swipeable(enabled: Boolean, shape: Shape, onDismiss: () -> Unit, modifier: Modifier = Modifier,
                       content: @Composable () -> Unit) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    val side by remember { derivedStateOf { sign(offset.value) } }
    LaunchedEffect(enabled) { if (!enabled) offset.animateTo(0f) }
    Box(modifier.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var moved = Offset.Zero
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!change.pressed || change.isConsumed) return@awaitEachGesture
                moved += change.positionChange()
                val x = abs(moved.x)
                val y = abs(moved.y)
                if (y > viewConfiguration.touchSlop && y * 2 > x) return@awaitEachGesture // a scroll
                if (x > viewConfiguration.touchSlop * 2 && x > y * 2) { change.consume(); break }
            }
            var x = 0f
            val released = horizontalDrag(down.id) { change ->
                x += change.positionChange().x
                change.consume()
                val now = x
                scope.launch { offset.snapTo(now) }
            }
            val width = size.width.toFloat()
            scope.launch {
                if (released && abs(x) > width * 0.45f) {
                    offset.animateTo(sign(x) * width)
                    dismiss()
                } else offset.animateTo(0f)
            }
        }
    }) {
        if (side != 0f) Box(
            Modifier.matchParentSize().clip(shape).background(MaterialTheme.colorScheme.errorContainer)
                .padding(horizontal = 24.dp),
            if (side > 0) Alignment.CenterStart else Alignment.CenterEnd
        ) { Text("Hapus", color = MaterialTheme.colorScheme.onErrorContainer) }
        Box(Modifier.offset { IntOffset(offset.value.roundToInt(), 0) }) { content() }
    }
}
