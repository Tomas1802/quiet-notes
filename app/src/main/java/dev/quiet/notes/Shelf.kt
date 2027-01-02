package dev.quiet.notes

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSupported
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.time.LocalTime

private val WIDEST = 780.dp
private val GUTTER = 20.dp
private val BOARD = 23.dp
private val LEAST_PITCH = 212.dp
private val MOST_PITCH = 290.dp
private const val LEAST_SHELVES = 2
private const val FADE_MS = 900
private const val BEYOND = 3000f // light falls past the shelves too, up to the edges of the screen

private val Glow = arrayOf(0f to Color(0xC7FFC980), 0.42f to Color(0x5CE8925C), 1f to Color(0x00E8925C))
private val Dusk = Color(0x571C0C18)
private val Dark = Color(0x57121630)
private val Moonlight = Color(0x9EF2F6FF)

/**
 * All books, on as many shelves as they need. While [picking], choosing one starts a note in it. [top] is the row of buttons
 * above, and [bookModifier] and [pageModifier] tie the books and the blank page to what they grow into.
 */
@Composable
fun Bookshelf(
    books: List<Book>, settings: Settings, picking: Boolean, blank: Note,
    onBook: (String) -> Unit, onNew: () -> Unit, onWrite: () -> Unit,
    bookModifier: @Composable (String) -> Modifier, pageModifier: Modifier, top: @Composable () -> Unit,
) {
    val theme = currentTheme
    val scene = theme.scene
    val wall by animateColorAsState(scene.wall, tween(FADE_MS), label = "wall")
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    BoxWithConstraints(Modifier.fillMaxSize().drawWithContent { drawRect(wall); drawContent() }) {
        val inset = maxOf(safe.calculateStartPadding(direction), safe.calculateEndPadding(direction)) + GUTTER
        val room = minOf(WIDEST, maxWidth - inset * 2)
        val rows = remember(books, room, scene.figure) { shelve(books.map { it.thickness } + NEW_BOOK_WIDTH, room.value.toInt(), scene.figure.corner) }
        val small = rows.size > LEAST_SHELVES
        val free = maxHeight - safe.calculateTopPadding() - safe.calculateBottomPadding() - 240.dp
        val pitch = if (small) LEAST_PITCH else (free / 2).coerceIn(LEAST_PITCH, MOST_PITCH)
        val side = (maxWidth - room) / 2
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            MaterialTheme(theme.wallScheme, typography = MaterialTheme.typography) {
                Column(Modifier.padding(horizontal = inset - 4.dp).padding(top = 12.dp + safe.calculateTopPadding())) { top() }
                Column(Modifier.padding(horizontal = side).padding(bottom = 10.dp)) {
                    Text(if (picking) "Which book is it for?" else greeting(scene.figure, settings.lit), style = bookStyle(scene, 31f, scene.ink))
                    if (books.isEmpty()) Text("Your first note starts your first book.", style = bookStyle(scene, 17f, scene.soft, bold = false))
                }
            }
            Box(Modifier.zIndex(-1f)) {
                Column(Modifier.light(scene.figure, settings.lit, pitch, side, if (small) 0.76f else 1f)) {
                    repeat(maxOf(LEAST_SHELVES, rows.size)) { i ->
                        Row(
                            Modifier.fillMaxWidth().height(if (i == 0) pitch else pitch - BOARD).padding(horizontal = side), spacedBy(4.dp), Alignment.Bottom,
                        ) {
                            for (at in rows.getOrElse(i) { emptyList() }) {
                                val book = books.getOrNull(at)
                                if (book == null) NewBook(pitch, small, onNew)
                                else Spine(book, pitch, small, if (picking) 12.dp else 0.dp, bookModifier(book.name)) { onBook(book.name) }
                            }
                        }
                        Board(scene)
                    }
                }
                Box(Modifier.fillMaxWidth().height(pitch)) { Figure(scene.figure, settings, side, small) } // in front of the light
            }
            Spacer(Modifier.height(PEEK + 40.dp + safe.calculateBottomPadding()))
        }
        val rise by animateDpAsState(if (picking) 32.dp else 0.dp, label = "blank page")
        NextPage(
            blank, theme.page, onWrite, Modifier.align(Alignment.BottomCenter).then(pageModifier).heightIn(min = PEEK + rise + safe.calculateBottomPadding()), picking,
        )
    }
}

private const val BREATHS = 12 // a minute, and then the screen can rest too

private fun greeting(figure: Figure, lit: Boolean): String {
    val hour = LocalTime.now().hour
    return when {
        figure == Figure.Cat || figure == Figure.Lamp && !lit || hour < 5 || hour >= 22 -> "Good night"
        hour < 12 -> "Good morning"
        hour < 18 -> "Good afternoon"
        else -> "Good evening"
    }
}

@Composable
private fun Board(scene: Scene) {
    val board by animateColorAsState(scene.board, tween(FADE_MS), label = "board")
    Column(Modifier.fillMaxWidth().height(BOARD)) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(scene.edge))
        Box(Modifier.fillMaxWidth().weight(1f).background(board))
        Box(Modifier.fillMaxWidth().height(7.dp).background(scene.under))
    }
}

@Composable
private fun BoxScope.Figure(figure: Figure, settings: Settings, side: Dp, small: Boolean) {
    val size = if (small) 0.76f else 1f
    when (figure) {
        Figure.None -> Unit
        Figure.Lamp -> Image(
            painterResource(if (settings.lit) R.drawable.art_lamp_on else R.drawable.art_lamp_off), null,
            Modifier.align(Alignment.BottomEnd).padding(end = side).size(110.dp * size, 190.dp * size)
                .toggleable(settings.lit, remember { MutableInteractionSource() }, indication = null, role = Role.Switch) { settings.switchLamp() }
                .semantics { contentDescription = "Lamp" },
        )
        Figure.Cat -> {
            val breath = remember { Animatable(1f) }
            LaunchedEffect(Unit) {
                repeat(BREATHS) { for (size in listOf(1.035f, 1f)) breath.animateTo(size, tween(2500)) }
            }
            // It lies on the board, 69 of its 150 dp above its feet, and its tail hangs over the edge.
            val place = Modifier.align(Alignment.BottomEnd).padding(end = side - 12.dp).offset(y = 69.dp * size).size(176.dp * size, 150.dp * size)
            Image(
                painterResource(R.drawable.art_cat_body), null,
                place.graphicsLayer { scaleY = breath.value; transformOrigin = TransformOrigin(0.5f, 0.54f) },
            )
            Image(painterResource(R.drawable.art_cat), "A cat asleep on the shelf", place)
        }
    }
}

/** What the lamp, or the moon through a window, does to the wall and the books. */
@Composable
private fun Modifier.light(figure: Figure, lit: Boolean, pitch: Dp, side: Dp, size: Float): Modifier {
    val glow by animateFloatAsState(if (lit) 1f else 0f, tween(FADE_MS), label = "glow")
    return when (figure) {
        Figure.None -> this
        Figure.Lamp -> drawWithContent {
            val lamp = Offset(this.size.width - side.toPx() - 55.dp.toPx() * size, pitch.toPx() - 120.dp.toPx() * size)
            drawCircle(Brush.radialGradient(*Glow, center = lamp, radius = 355.dp.toPx()), 355.dp.toPx(), lamp, alpha = glow)
            drawContent()
            val reach = maxOf(520.dp.toPx(), this.size.width * 0.7f)
            val dusk = Brush.radialGradient(110.dp.toPx() / reach to Dusk.copy(alpha = 0f), 1f to Dusk, center = lamp, radius = reach)
            drawRect(dusk, Offset(0f, -BEYOND), Size(this.size.width, this.size.height + 2 * BEYOND), alpha = glow)
            drawRect(Dark, Offset(0f, -BEYOND), Size(this.size.width, this.size.height + 2 * BEYOND), alpha = 1 - glow)
        }
        Figure.Cat -> drawWithContent {
            drawContent()
            drawWindow(Offset(this.size.width - side.toPx() - 152.dp.toPx(), 0f))
        }
    }
}

/** The moon shines through a window with six panes. */
private fun DrawScope.drawWindow(at: Offset) {
    val lean = 0.306f // 17 degrees
    val panes = Path()
    for (left in listOf(0f, 116f)) for ((top, height) in listOf(0f to 150f, 162f to 190f, 364f to 190f)) {
        fun point(x: Float, y: Float) = Offset(at.x + (x - y * lean).dp.toPx(), at.y + y.dp.toPx())
        val corners = listOf(point(left, top), point(left + 104, top), point(left + 104, top + height), point(left, top + height))
        panes.moveTo(corners[0].x, corners[0].y)
        for (corner in corners.drop(1)) panes.lineTo(corner.x, corner.y)
        panes.close()
    }
    // Phones from before 2019 can't mix light that way.
    if (BlendMode.Softlight.isSupported()) drawPath(panes, Moonlight, blendMode = BlendMode.Softlight) else drawPath(panes, Moonlight, alpha = 0.2f)
}
