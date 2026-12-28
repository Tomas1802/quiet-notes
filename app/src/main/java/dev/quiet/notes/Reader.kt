package dev.quiet.notes

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private const val TURN_MS = 620
private const val FLICK = 0.12f // how much of the page a finger must drag for it to turn
private val TurnEasing = CubicBezierEasing(0.35f, 0.1f, 0.25f, 1f)
private val BAR = 56.dp

/** Lines that can't be split, from [top] to [bottom]. One that [leads], a heading, never ends a page. */
data class Block(val top: Float, val bottom: Float, val leads: Boolean = false)

/** Splits [blocks] into pages at most [height] tall. */
fun paginate(blocks: List<Block>, height: Float): List<IntRange> = buildList {
    var first = 0
    while (first < blocks.size) {
        var last = first
        while (last < blocks.lastIndex && blocks[last + 1].bottom - blocks[first].top <= height) last++
        if (last < blocks.lastIndex) last = (last downTo first).find { !blocks[it].leads } ?: last
        add(first..last)
        first = last + 1
    }
}

private class Leaf(val top: Float, val bottom: Float, val words: String)

private val HEADING_START = Regex("""#{1,3} +\S""")

/** The pages of [text], laid out as [layout]. [diagrams] are the places in the layout where one is shown. */
private fun leaves(text: String, layout: TextLayoutResult, original: (Int) -> Int, diagrams: List<Int>, height: Float): List<Leaf> {
    val taken = diagrams.map(layout::linesFor)
    val lines = buildList {
        var line = 0
        while (line < layout.lineCount) {
            add(taken.find { line in it } ?: line..line)
            line = last().last + 1
        }
    }
    val blocks = lines.map {
        val at = original(layout.getLineStart(it.first))
        val heading = HEADING_START.matchAt(text, text.lastIndexOf('\n', at - 1) + 1) != null
        Block(layout.getLineTop(it.first), layout.getLineBottom(it.last), heading)
    }
    return paginate(blocks, height).map { page ->
        val words = layout.layoutInput.text.text.substring(layout.getLineStart(lines[page.first].first), layout.getLineEnd(lines[page.last].last))
        Leaf(blocks[page.first].top, blocks[page.last].bottom, words.replace("\u00A0", "Diagram"))
    }
}

/** The note page by page, open at [place]. A tap or a swipe folds the page over to show the next one; [top] stays above the turning paper. */
@Composable
fun Reader(note: Note, place: MutableIntState, modifier: Modifier, top: @Composable () -> Unit) = BoxWithConstraints(modifier.fillMaxSize()) {
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    val dark = darkTheme
    val paper = note.paper
    val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val edges = bars.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val left = edges.calculateStartPadding(direction) + MARGIN
    val width = maxWidth - left - edges.calculateEndPadding(direction) - MARGIN
    val above = edges.calculateTopPadding() + BAR
    val height = maxHeight - above - edges.calculateBottomPadding() - BAR

    val text = remember(note.text) { note.text.trim() }
    val style = note.pageStyle(ink)
    val pictures = pictures(text, style, width, height)
    val room = pictures.map { it.room }
    val styled = remember(text, ink, accent, dark, room) { markdown(text, ink, accent, dark, pictures = room, plain = false) }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    val (widthPx, heightPx) = with(density) { width.roundToPx().coerceAtLeast(1) to height.toPx() }
    val layout = remember(styled, style, widthPx, density) { measurer.measure(styled.text, style, constraints = Constraints.fixedWidth(widthPx)) }
    val places = pictures.map { styled.offsetMapping.originalToTransformed(it.diagram.from) }
    val leaves = remember(layout, places, heightPx) { leaves(text, layout, styled.offsetMapping::transformedToOriginal, places, heightPx) }

    var saved by place
    val page by remember(leaves) { derivedStateOf { saved.coerceAtMost(leaves.lastIndex) } } // read live by the gestures below
    var lifted by remember { mutableStateOf<Int?>(null) } // the page being turned
    var turned by remember { mutableFloatStateOf(0f) } // how far, from 0 to 1
    var moving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // New pages, because of a sync or a picture that got drawn, end a swipe halfway.
    LaunchedEffect(leaves) { if (!moving) { lifted = null; turned = 0f } }

    /** Puts the page that will turn on top. Turning back unfolds the one before. */
    fun lift(side: Int): Boolean {
        val upper = if (side > 0) page else page - 1
        if (moving || upper < 0 || upper >= leaves.lastIndex) return false
        lifted = upper
        turned = if (side > 0) 0f else 1f
        return true
    }
    /** Folds the page the rest of the way to [goal]. It jumps there if the phone has animations turned off. */
    fun settle(goal: Float, next: Int) {
        moving = true
        scope.launch {
            val time = (TURN_MS * maxOf(abs(goal - turned), 0.3f)).roundToInt()
            animate(turned, goal, animationSpec = tween(time, easing = TurnEasing)) { value, _ -> turned = value }
            saved = next
            lifted = null
            turned = 0f
            moving = false
        }
    }
    fun turn(side: Int) { if (lift(side)) settle(if (side > 0) 1f else 0f, page + side) }

    fun DrawScope.draw(leaf: Leaf) {
        drawRect(paper)
        val start = Offset(left.toPx(), above.toPx() - leaf.top)
        clipRect(top = above.toPx(), bottom = above.toPx() + leaf.bottom - leaf.top) {
            drawText(layout, topLeft = start)
            pictures.forEachIndexed { i, picture ->
                val image = picture.image ?: return@forEachIndexed
                val space = layout.roomFor(places[i])
                val size = IntSize(picture.size.width.roundToPx(), picture.size.height.roundToPx())
                val at = start + Offset((widthPx - size.width) / 2f, (space.start + space.endInclusive - size.height) / 2)
                drawImage(image, dstOffset = IntOffset(at.x.roundToInt(), at.y.roundToInt()), dstSize = size)
            }
        }
    }

    Spacer(
        Modifier.fillMaxSize().semantics { contentDescription = leaves[page].words }.pointerInput(leaves) {
            awaitEachGesture {
                val down = awaitFirstDown()
                if (moving) return@awaitEachGesture
                var side = 0
                var still = true
                var moved = 0f
                while (true) {
                    val finger = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                    val path = finger.position - down.position
                    if (!finger.pressed) {
                        if (side != 0) settle(if ((moved > FLICK) == (side > 0)) 1f else 0f, if (moved > FLICK) page + side else page)
                        else if (still && !finger.isConsumed) turn(if (finger.position.x < size.width / 3) -1 else 1)
                        return@awaitEachGesture
                    }
                    if (path.getDistance() > viewConfiguration.touchSlop) still = false
                    if (side == 0 && abs(path.x) > viewConfiguration.touchSlop) {
                        side = if (path.x < 0) 1 else -1
                        if (!lift(side)) return@awaitEachGesture
                    }
                    if (side == 0) continue
                    moved = maxOf(0f, -path.x * side / size.width)
                    turned = (if (side > 0) moved else 1 - moved).coerceIn(0f, 1f)
                    finger.consume()
                }
                if (side != 0) settle(if (side > 0) 0f else 1f, page) // the phone took the gesture over
            }
        }.drawWithCache {
            // Compose draws all of the text even if only a page of it shows, so the two pages are kept as pictures while they turn.
            fun picture(leaf: Leaf?) = leaf?.let { obtainGraphicsLayer().apply { compositingStrategy = CompositingStrategy.Offscreen; record { draw(it) } } }
            val upper = lifted ?: page
            val (over, under) = picture(leaves.getOrNull(upper)) to picture(leaves.getOrNull(upper + 1))
            onDrawBehind {
                val fold = size.width * (1 - turned)
                if (turned > 0) clipRect(left = fold) { under?.let { drawLayer(it) } }
                clipRect(right = fold) { over?.let { drawLayer(it) } }
                if (turned > 0) drawFold(turned, lerp(paper, ink, 0.05f))
            }
        },
    )
    Box(Modifier.windowInsetsPadding(bars)) { top() }
    Row(
        Modifier.align(Alignment.BottomCenter).windowInsetsPadding(bars).fillMaxWidth().padding(vertical = 4.dp),
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        Action(R.drawable.ic_back, "Previous page", ink, page > 0) { turn(-1) }
        Text(
            "${page + 1} of ${leaves.size}", Modifier.widthIn(min = 84.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = NoteFonts[0].style(15f, ink.copy(alpha = 0.8f)).copy(textAlign = TextAlign.Center),
        )
        Action(R.drawable.ic_next, "Next page", ink, page < leaves.lastIndex) { turn(1) }
    }
}

/** The back of the turning page: as wide as what it uncovers, with the light falling off toward the fold. */
private fun DrawScope.drawFold(turned: Float, back: Color) {
    val wide = size.width * turned
    val fold = size.width - wide
    val start = fold - wide
    val shadow = minOf(turned, 1 - turned) * 90.dp.toPx()
    fun shade(from: Float, to: Float, vararg stops: Pair<Float, Color>) {
        if (to > from) drawRect(Brush.horizontalGradient(*stops, startX = from, endX = to), Offset(from, 0f), Size(to - from, size.height))
    }
    shade(start - shadow, start, 0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.2f))
    shade(fold, fold + shadow, 0f to Color.Black.copy(alpha = 0.3f), 1f to Color.Transparent)
    drawRect(back, Offset(start, 0f), Size(wide, size.height))
    shade(start, fold, 0f to Color.White.copy(alpha = 0.19f), 0.3f to Color.Transparent)
    shade(start, fold, 0.7f to Color.Transparent, 0.92f to Color.Black.copy(alpha = 0.12f), 1f to Color.Black.copy(alpha = 0.04f))
}
