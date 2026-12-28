package dev.quiet.notes

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.LazyHorizontalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val HINT = "# Title\n**bold**, *italic*\n- list\n- [ ] to do"

private val MARGIN = 24.dp
private val TOP_MARGIN = 12.dp
private val PICTURE_MAX_HEIGHT = 420.dp
private val PICTURE_EDGE = 12.dp
private val PICTURE_GAP = 8.dp
private const val SLOW_START_MS = 12_000L

private enum class Panel { None, Font, Color }

@Composable
fun Editor(store: Store, id: Long, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val note = store.find(id)
    val colors = MaterialTheme.colorScheme
    val ink = colors.onSurface
    val dark = darkTheme
    val paper = note.paper
    val board = LocalBoard.current
    val field = remember { mutableStateOf(TextFieldValue(note.text, TextRange(note.text.length))) }
    val scroll = rememberScrollState()
    var canvas by remember { mutableStateOf(false) }

    // Opens a diagram on the canvas, or an empty one that joins the note where the caret is.
    val draw = { diagram: Diagram? ->
        var current = diagram
        board.open(
            diagram?.source.orEmpty(), dark, mapOf("note" to paper, "paper" to colors.surface, "ink" to ink, "accent" to colors.primary),
            onSave = { source ->
                val text = store.find(id).text
                val (changed, now) = putDiagram(text, current, minOf(field.value.selection.end, text.length), source)
                current = now
                store.edit(id) { copy(text = changed) }
            },
            onDone = {
                // Below the diagram, where the person goes on writing or adds the next one.
                val text = store.find(id).text
                current?.let { field.value = skipHidden(field.value, TextFieldValue(text, TextRange(minOf(it.to + 1, text.length)))) }
                canvas = false
            },
        )
        canvas = true
    }
    if (canvas) {
        DiagramCanvas(board, modifier.background(paper))
        return
    }
    Column(modifier.fillMaxSize().background(paper).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Action(R.drawable.ic_arrow_back, "Back", ink, onClose)
            Spacer(Modifier.weight(1f))
            if (!note.archived) {
                val (icon, label) = if (note.pinned) R.drawable.ic_pin_filled to "Unpin" else R.drawable.ic_pin to "Pin"
                Action(icon, label, ink) { store.edit(id) { copy(pinned = !pinned) } }
            }
            val (icon, label) = if (note.archived) R.drawable.ic_notes to "Move back to notes" else R.drawable.ic_drawer to "Archive"
            Action(icon, label, ink) {
                store.edit(id) { copy(archived = !archived, pinned = false) }
                onClose()
            }
        }
        Page(store, note, field, scroll, draw, Modifier.weight(1f))
        Tools(store, note) { draw(null) }
    }
}

@Composable
private fun Action(icon: Int, label: String, tint: Color, onClick: () -> Unit) =
    IconButton(onClick) { Icon(painterResource(icon), label, tint = tint) }

@Composable
private fun DiagramCanvas(board: DrawingBoard, modifier: Modifier) {
    var slow by remember { mutableStateOf(false) }
    BackHandler { board.finish() }
    LaunchedEffect(Unit) {
        delay(SLOW_START_MS)
        slow = true
    }
    Box(modifier.fillMaxSize().safeDrawingPadding(), Alignment.Center) {
        val page = board.page()
        if (page != null) AndroidView({ page.also { (it.parent as? ViewGroup)?.removeView(it) } }, Modifier.fillMaxSize())
        if (!board.ready) Text(
            if (slow || page == null) "The canvas isn't starting. Update \"Android System WebView\" in the Play Store and try again." else "Opening the canvas…",
            Modifier.padding(MARGIN), style = NoteFonts[0].style(16f, MaterialTheme.colorScheme.onSurface),
        )
    }
}

@Composable
private fun Page(
    store: Store, note: Note, state: MutableState<TextFieldValue>, scroll: ScrollState, onDraw: (Diagram) -> Unit, modifier: Modifier,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    var field by state
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }

    fun change(next: TextFieldValue) {
        field = next
        store.edit(note.id) { copy(text = next.text) }
    }
    fun toggle(offset: Int): Boolean {
        val text = toggleTask(field.text, offset) ?: return false
        change(field.copy(text = text))
        return true
    }
    // A sync can bring a newer version of the open note.
    LaunchedEffect(note.text) {
        val latest = store.find(note.id).text
        if (latest != field.text) field = skipHidden(field, TextFieldValue(latest, TextRange(minOf(field.selection.end, latest.length))))
    }
    LaunchedEffect(Unit) { if (note.text.isEmpty()) focus.requestFocus() }

    BoxWithConstraints(modifier) {
        val style = note.look.style(18f, ink)
        val diagrams = remember(field.text) { findDiagrams(field.text) }
        val pictures = diagrams.map { picture(it.source) }
        val density = LocalDensity.current
        val sizes = pictures.map { it.fit(maxWidth - MARGIN * 2, density) }
        // A line with its own height is a paragraph of its own, and Compose adds an empty line where paragraphs meet.
        val room = with(density) {
            diagrams.mapIndexed { i, d ->
                val meetings = listOf(d.from > 0, d.to < field.text.length).count { it }
                val height = sizes[i].height + PICTURE_EDGE * 2 + PICTURE_GAP * 2 - (style.fontSize * style.lineHeight.value * meetings).toDp()
                height.coerceAtLeast(1.dp).toSp()
            }
        }
        val styled by remember(ink, accent, room) { derivedStateOf { markdown(field.text, ink, accent, field.selection.takeIf { focused }, room) } }
        BasicTextField(
            value = field,
            onValueChange = { change(smartEdit(field, it)) },
            textStyle = style,
            cursorBrush = SolidColor(accent),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            visualTransformation = styled.let { now -> remember(now) { VisualTransformation { now } } },
            onTextLayout = { layout = it },
            decorationBox = { inner ->
                if (field.text.isEmpty()) Text(HINT, style = style.copy(color = ink.copy(alpha = 0.4f)))
                Box {
                    inner()
                    diagrams.forEachIndexed { i, diagram ->
                        val picked = field.selection.min <= diagram.from && field.selection.max >= diagram.to
                        Picture(pictures[i], sizes[i], picked, { onDraw(diagram) }, Modifier.offset {
                            IntOffset(0, layout?.placeFor(styled.offsetMapping.originalToTransformed(diagram.from), (sizes[i].height + PICTURE_EDGE * 2).roundToPx()) ?: 0)
                        })
                    }
                }
            },
            modifier = Modifier
                .verticalScroll(scroll)
                .pointerInput(Unit) {
                    // Taps on a checkbox (or the margin beside it) flip it before the field can open the keyboard.
                    val margin = Offset(MARGIN.toPx(), TOP_MARGIN.toPx())
                    awaitEachGesture {
                        val down = awaitFirstDown(pass = PointerEventPass.Initial)
                        val spot = layout?.offsetAt(down.position - margin) ?: return@awaitEachGesture
                        val offset = styled.offsetMapping.transformedToOriginal(spot)
                        if (toggleTask(field.text, offset) == null) return@awaitEachGesture
                        down.consume()
                        val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
                        up.consume()
                        toggle(offset)
                    }
                }
                .padding(horizontal = MARGIN, vertical = TOP_MARGIN)
                .fillMaxWidth()
                .heightIn(min = maxHeight - TOP_MARGIN * 2)
                .focusRequester(focus)
                .onFocusChanged { focused = it.isFocused }
                .semantics {
                    // ponytail: Compose crashes at 32 actions, so TalkBack toggles the first 31 checkboxes of a note.
                    customActions = tasks(field.text).take(31).map { (at, label) -> CustomAccessibilityAction("Toggle $label") { toggle(at) } }
                },
        )
    }
}

/** The character under [position], or null below the last line. */
private fun TextLayoutResult.offsetAt(position: Offset): Int? =
    if (position.y !in 0f..size.height.toFloat()) null else getOffsetForPosition(position)

/** Where a picture [height] tall starts, in the middle between the lines above and below the diagram at [offset]. */
private fun TextLayoutResult.placeFor(offset: Int, height: Int): Int {
    val end = layoutInput.text.length
    val top = if (offset == 0) 0f else getLineBottom(getLineForOffset(minOf(offset - 1, end)))
    val bottom = if (offset + 2 > end) size.height.toFloat() else getLineTop(getLineForOffset(offset + 2))
    return ((top + bottom - height) / 2).roundToInt()
}

/** At its own size, or smaller if that's too wide or too tall. A picture that isn't drawn yet gets a place to appear in. */
private fun ImageBitmap?.fit(width: Dp, density: Density): DpSize = with(density) {
    if (this@fit == null) return DpSize(width - PICTURE_EDGE * 2, 120.dp)
    val inside = width - PICTURE_EDGE * 2
    val scale = minOf(1f, inside / this@fit.width.toDp(), PICTURE_MAX_HEIGHT / this@fit.height.toDp())
    DpSize(this@fit.width.toDp() * scale, this@fit.height.toDp() * scale)
}

/** A diagram in the note, drawn over the room the text leaves for it. */
@Composable
private fun Picture(picture: ImageBitmap?, size: DpSize, picked: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val edge = if (picked) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, NoteShape) else Modifier
    Box(
        modifier.fillMaxWidth().clip(NoteShape).background(ink.copy(alpha = 0.04f)).then(edge)
            .clickable(onClickLabel = "Edit the diagram", role = Role.Button, onClick = onClick).padding(PICTURE_EDGE),
        Alignment.Center,
    ) {
        if (picture == null) Box(Modifier.size(size).semantics { contentDescription = "Diagram" })
        else Image(picture, "Diagram", Modifier.size(size))
    }
}

@Composable
private fun Tools(store: Store, note: Note, onDraw: () -> Unit) {
    var panel by remember { mutableStateOf(Panel.None) }
    fun toggle(target: Panel) { panel = if (panel == target) Panel.None else target }
    val ink = MaterialTheme.colorScheme.onSurface
    val edges = PaddingValues(horizontal = 16.dp)
    AnimatedContent(panel, label = "panel") { shown ->
        when (shown) {
            Panel.None -> Spacer(Modifier.fillMaxWidth())
            Panel.Font -> LazyHorizontalStaggeredGrid(
                StaggeredGridCells.Fixed(2),
                Modifier.fillMaxWidth().height(100.dp),
                rememberLazyStaggeredGridState(FontOrder.indexOf(NoteFonts.indexOf(note.look))),
                contentPadding = edges, horizontalItemSpacing = 4.dp, verticalArrangement = spacedBy(4.dp),
            ) {
                items(FontOrder) { i ->
                    val font = NoteFonts[i]
                    val selected = note.look === font
                    Box(
                        Modifier.clip(RoundedCornerShape(16.dp)).background(ink.copy(alpha = if (selected) 0.12f else 0f))
                            .selectable(selected, role = Role.RadioButton) { store.edit(note.id) { copy(font = i) } }
                            .padding(horizontal = 14.dp),
                        Alignment.CenterStart,
                    ) { Text(font.name, style = font.style(18f, ink), maxLines = 1) }
                }
            }
            Panel.Color -> LazyRow(Modifier.fillMaxWidth(), contentPadding = edges, horizontalArrangement = spacedBy(6.dp)) {
                itemsIndexed(NoteColors) { i, color ->
                    val selected = note.color == i
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .selectable(selected, role = Role.RadioButton) { store.edit(note.id) { copy(color = i) } }
                            .semantics { contentDescription = color.name }
                            .padding(5.dp).background(color.now, CircleShape)
                            .border(if (selected) 2.5.dp else 1.dp, ink.copy(alpha = if (selected) 1f else 0.25f), CircleShape),
                    )
                }
            }
        }
    }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ toggle(Panel.Font) }) {
            Text("Aa", Modifier.semantics { contentDescription = "Font" }, style = note.look.style(20f, ink))
        }
        IconButton({ toggle(Panel.Color) }) {
            Box(
                Modifier.size(24.dp).semantics { contentDescription = "Background color" }
                    .background(note.paper, CircleShape).border(2.dp, ink, CircleShape),
            )
        }
        Action(R.drawable.ic_diagram, "Add a diagram", ink, onDraw)
    }
}
