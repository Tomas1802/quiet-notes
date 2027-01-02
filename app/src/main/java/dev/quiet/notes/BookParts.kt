package dev.quiet.notes

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.window.Dialog

const val NEW_BOOK_WIDTH = 48
private const val FULL_PITCH = 290f
private val SpineShape = RoundedCornerShape(6.dp, 6.dp, 2.dp, 2.dp)
private val ChipShape = RoundedCornerShape(4.dp, 12.dp, 12.dp, 4.dp)
private val Settle = CubicBezierEasing(0.3f, 0.8f, 0.3f, 1f)

fun counted(count: Int) = if (count == 1) "1 note" else "$count notes"

fun bookStyle(scene: Scene, size: Float, color: Color, bold: Boolean = true) =
    NoteFonts[scene.font].style(size, color).copy(lineHeight = 1.25.em, fontWeight = if (bold) FontWeight.Medium else FontWeight.Normal)

/** The little drawing on a book. */
@Composable
fun Mark(name: String, color: Color, modifier: Modifier = Modifier) {
    val lines = LocalLibrary.current.marks[name].orEmpty()
    val path = remember(lines) { PathParser().parsePathString(lines).toPath() }
    Canvas(modifier) {
        scale(size.width / 24, Offset.Zero) { drawPath(path, color, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
}

/** Light on the left of a cover, and shade where it bends away. */
private fun Modifier.rounded() = drawWithContent {
    drawContent()
    drawRect(Brush.horizontalGradient(listOf(Color(0x59FFFFFF), Color.Transparent), 0f, 7.dp.toPx()))
    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color(0x730B0610)), size.width - 10.dp.toPx(), size.width))
}

@Composable
fun Spine(book: Book, pitch: Dp, small: Boolean, lift: Dp, modifier: Modifier, onClick: () -> Unit) {
    val cover = LocalLibrary.current.cover(book, currentTheme.scene)
    val rise by animateDpAsState(lift, tween(450, easing = Settle), label = "lift")
    Box(
        Modifier.offset { IntOffset(0, -rise.roundToPx()) }.then(modifier).clip(SpineShape).background(cover.color).rounded()
            .drawBehind {
                for (y in listOf(9.dp.toPx(), size.height - 14.dp.toPx())) drawRect(cover.ink, Offset(0f, y), Size(size.width, 2.dp.toPx()), alpha = 0.6f)
            }
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = "${book.name}, ${counted(book.count)}" },
    ) { Lettering(book.name, book.letters, book.thickness.dp, pitch * (book.height / FULL_PITCH), small, cover.ink) { Mark(book.mark, cover.ink, it) } }
}

@Composable
fun NewBook(pitch: Dp, small: Boolean, onClick: () -> Unit) {
    val ink = currentTheme.scene.ink
    Box(
        Modifier.clip(SpineShape).drawBehind {
            val line = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
            drawRoundRect(ink, Offset(1.dp.toPx(), 1.dp.toPx()), Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()), CornerRadius(5.dp.toPx()), line, 0.6f)
        }.clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = "New book" },
    ) { Lettering("New book", "New book".length, NEW_BOOK_WIDTH.dp, pitch * 0.64f, small, ink) { Icon(painterResource(R.drawable.ic_plus), null, it, ink) } }
}

/** A mark with the name below it, turned sideways and as large as fits. It is measured in dp, as the book doesn't grow with the phone's font size. */
@Composable
private fun Lettering(name: String, letters: Int, width: Dp, height: Dp, small: Boolean, ink: Color, mark: @Composable (Modifier) -> Unit) {
    val long = letters < name.length
    val (top, gap) = if (small) 15.dp to 4.dp else 20.dp to 8.dp
    val room = height - top * 2 - gap - 26.dp
    val letterWidth = if (currentTheme.scene.font == DEFAULT_FONT) 0.66f else 0.57f // of its height; Shantell Sans is a wide one
    val size = (room.value / (letters * letterWidth)).coerceIn(11f, 23f)
    Column(Modifier.size(width, height).clearAndSetSemantics {}.padding(top = top), spacedBy(gap), Alignment.CenterHorizontally) {
        mark(Modifier.size(24.dp))
        Box(Modifier.size(width, room), Alignment.Center) {
            Box(Modifier.requiredSize(room, width).rotate(90f), Alignment.Center) {
                val style = TextStyle(
                    ink, with(LocalDensity.current) { size.dp.toSp() }, FontWeight.Bold, fontFamily = NoteFonts[currentTheme.scene.font].family,
                    lineHeight = 1.1.em, textAlign = TextAlign.Center,
                )
                Text(name, style = style, softWrap = long, maxLines = if (long) 2 else 1)
            }
        }
    }
}

/** The cover of the open book, at the left of its notes. */
@Composable
fun CoverEdge(cover: Cover, onBack: () -> Unit, modifier: Modifier) = Box(
    modifier.fillMaxHeight().width(EDGE).background(cover.color).rounded().clickable(onClickLabel = "Back to the shelf", role = Role.Button, onClick = onBack),
    Alignment.Center,
) {
    Text(
        "Back to the shelf", Modifier.requiredSize(200.dp, 24.dp).rotate(90f), maxLines = 1,
        style = bookStyle(currentTheme.scene, 15f, cover.ink).copy(fontSize = with(LocalDensity.current) { 15.dp.toSp() }, textAlign = TextAlign.Center),
    )
}
val EDGE = 44.dp

/** The books to choose from for a note. The last one doesn't exist yet. */
@Composable
fun BookChoices(store: Store, chosen: String, onNew: () -> Unit, onBook: (String) -> Unit) {
    val library = LocalLibrary.current
    val scene = currentTheme.scene
    val ink = MaterialTheme.colorScheme.onSurface
    val books = remember(store.notes, chosen) {
        val all = library.books(store.notes)
        if (all.any { it.name == chosen }) all else all + listOfNotNull(library.named(chosen, store.notes)) // it only has archived notes
    }
    FlowRow(Modifier.selectableGroup(), spacedBy(8.dp), spacedBy(8.dp)) {
        for (book in books) {
            val cover = library.cover(book, scene)
            val selected = book.name == chosen
            val ring = if (selected) Modifier.drawBehind {
                val out = 4.dp.toPx()
                drawRoundRect(ink, Offset(-out, -out), Size(size.width + out * 2, size.height + out * 2), CornerRadius(12.dp.toPx()), Stroke(2.dp.toPx()))
            } else Modifier
            Row(
                ring.clip(ChipShape).background(cover.color).selectable(selected, role = Role.RadioButton) { onBook(book.name) }.chip(),
                spacedBy(6.dp), Alignment.CenterVertically,
            ) {
                Mark(book.mark, cover.ink, Modifier.size(20.dp))
                Text(book.name, style = NoteFonts[0].style(15f, cover.ink))
            }
        }
        Row(
            Modifier.clip(ChipShape).background(ink.copy(alpha = 0.07f)).clickable(role = Role.Button, onClick = onNew).chip(),
            spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(20.dp), ink)
            Text("New book", style = NoteFonts[0].style(15f, ink))
        }
    }
}

private fun Modifier.chip() = heightIn(min = 44.dp).padding(start = 10.dp, end = 14.dp)

/** Asks for the name of a book, or for a new one for the book [name], on the cover that the book would get. */
@Composable
fun NameBook(store: Store, action: String, name: String = "", onDismiss: () -> Unit, onDone: (String) -> Unit) = Dialog(onDismiss) {
    val library = LocalLibrary.current
    val scene = currentTheme.scene
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    val others = remember(store.notes) { store.notes.filter { it.shelf != name } } // it may only change its capitals
    val book = remember(field.text, others) { library.named(field.text, others) }
    val joins = name.isNotEmpty() && others.any { it.text.isNotBlank() && it.shelf == book?.name }
    val cover = library.cover(book ?: Book("", 0, 0, "feather", 0), scene)
    val focus = remember { FocusRequester() }
    fun done() { if (book != null) onDone(book.name) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        Modifier.widthIn(max = 360.dp).fillMaxWidth().clip(RoundedCornerShape(6.dp, 20.dp, 20.dp, 6.dp)).background(cover.color)
            .drawBehind { drawRect(Brush.horizontalGradient(listOf(Color(0x590B0610), Color.Transparent), 0f, 16.dp.toPx())) }
            .verticalScroll(rememberScrollState()).padding(start = 40.dp, top = 28.dp, end = 24.dp, bottom = 22.dp),
        spacedBy(8.dp),
    ) {
        Mark(book?.mark ?: "feather", cover.ink, Modifier.size(40.dp))
        Text("Name of the book", style = bookStyle(scene, 16f, cover.ink, bold = false))
        BasicTextField(
            field, { if (it.text.length <= NAME_LENGTH) field = it }, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Name of the book" },
            textStyle = bookStyle(scene, 25f, cover.ink), singleLine = true, cursorBrush = SolidColor(cover.ink),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { done() },
        ) { input ->
            Box {
                if (field.text.isEmpty()) Text("Journal, recipes, work", style = bookStyle(scene, 20f, cover.ink.copy(alpha = 0.6f), bold = false), maxLines = 1)
                input()
            }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(cover.ink))
        FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), spacedBy(8.dp, Alignment.End)) {
            CoverButton("Not now", cover.ink, Color.Transparent, onDismiss)
            CoverButton(if (joins) "Join the books" else action, cover.color, cover.ink, ::done)
        }
    }
}

@Composable
private fun CoverButton(label: String, ink: Color, back: Color, onClick: () -> Unit) = Box(
    Modifier.clip(NoteShape).background(back).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 18.dp),
    Alignment.Center,
) { Text(label, style = bookStyle(currentTheme.scene, 16f, ink)) }
