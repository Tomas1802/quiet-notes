package dev.quiet.notes

import android.content.ClipData
import android.content.ClipboardManager
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val HINT = "# Title\n**bold**, *italic*\n- list\n- [ ] to do"

val MARGIN = 24.dp
private val TOP_MARGIN = 12.dp
private const val SLOW_START_MS = 12_000L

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
    val place = rememberSaveable { mutableIntStateOf(0) } // the page being read
    var reading by rememberSaveable { mutableStateOf(note.paged && note.text.isNotBlank()) }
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
    val top = @Composable {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Action(R.drawable.ic_arrow_back, "Back", ink, onClick = onClose)
            Spacer(Modifier.weight(1f))
            val (icon, label) = if (reading) R.drawable.ic_pen to "Write" else R.drawable.ic_book to "Read by pages"
            if (note.paged) Action(icon, label, ink) { reading = !reading }
        }
    }
    if (reading && note.paged) { // a sync can turn pages off
        Reader(note, place, modifier.background(paper), top)
        return
    }
    Column(modifier.fillMaxSize().background(paper).safeDrawingPadding()) {
        top()
        Page(store, note, field, scroll, draw, Modifier.weight(1f))
        Tools(store, note, field) { draw(null) }
    }
}

@Composable
fun Action(icon: Int, label: String, tint: Color, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick, enabled = enabled) { Icon(painterResource(icon), label, tint = if (enabled) tint else tint.copy(alpha = 0.3f)) }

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

/**
 * A text field copies the text as it's stored, where a selection can hold half of a hidden color marker. Compose crashes with
 * a clipboard that isn't its own, so this mends the copy right after.
 */
@Composable
private fun CleanCopies(field: TextFieldValue) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val selected = remember { mutableStateOf(field) } // after Cut, the selection is gone already
    SideEffect { if (!field.selection.collapsed) selected.value = field }
    DisposableEffect(clipboard) {
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            val stored = selected.value.run { text.substring(selection.min, selection.max) }
            val clean = copied(selected.value)
            val now = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
            if (now == stored && clean != stored) clipboard.setPrimaryClip(ClipData.newPlainText(null, clean))
        }
        clipboard.addPrimaryClipChangedListener(listener)
        onDispose { clipboard.removePrimaryClipChangedListener(listener) }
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
        val was = field.text
        field = next
        store.edit(note.id) { copy(text = joinTexts(was, next.text, text)) } // another device's change may have come in just now
    }
    fun toggle(offset: Int): Boolean {
        val text = toggleTask(field.text, offset) ?: return false
        change(field.copy(text = text))
        return true
    }
    // A sync can bring a newer version of the open note.
    LaunchedEffect(note.text) {
        val latest = store.find(note.id).text
        if (latest != field.text) field = skipHidden(field, TextFieldValue(latest, TextRange(caretAfter(field.selection.end, field.text, latest))))
    }
    LaunchedEffect(Unit) { if (note.text.isEmpty()) focus.requestFocus() }
    CleanCopies(field)

    BoxWithConstraints(modifier) {
        // Compose places the caret as if the text weren't justified, so it's justified only until someone writes in it.
        val stretched = note.justified && !focused
        val style = note.copy(justified = stretched).pageStyle(ink)
        val dark = darkTheme
        val pictures = pictures(field.text, style, maxWidth - MARGIN * 2)
        val room = pictures.map { it.room }
        val styled by remember(ink, accent, dark, room) {
            derivedStateOf { markdown(field.text, ink, accent, dark, field.selection.takeIf { focused }, room) }
        }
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
                    for (picture in pictures) {
                        val diagram = picture.diagram
                        val picked = field.selection.min <= diagram.from && field.selection.max >= diagram.to
                        PictureInNote(picture, picked, { onDraw(diagram) }, Modifier.offset {
                            val height = (picture.size.height + PICTURE_EDGE * 2).toPx()
                            val place = layout?.roomFor(styled.offsetMapping.originalToTransformed(diagram.from))
                            IntOffset(0, place?.let { (it.start + it.endInclusive - height) / 2 }?.roundToInt() ?: 0)
                        })
                    }
                }
            },
            modifier = Modifier
                .verticalScroll(scroll)
                .pointerInput(stretched) {
                    // Taps on a checkbox (or the margin beside it) flip it before the field can open the keyboard.
                    // The field would put the caret on the wrong word of a justified line, so the first tap is handled here too.
                    val margin = Offset(MARGIN.toPx(), TOP_MARGIN.toPx())
                    awaitEachGesture {
                        val down = awaitFirstDown(pass = PointerEventPass.Initial)
                        val spot = layout?.offsetAt(down.position - margin)
                        val box = spot?.let(styled.offsetMapping::transformedToOriginal)?.takeIf { toggleTask(field.text, it) != null }
                        val y = down.position.y - margin.y
                        val onDiagram = findDiagrams(field.text).any { d -> layout?.roomFor(styled.offsetMapping.originalToTransformed(d.from))?.contains(y) == true }
                        if (box == null && (!stretched || onDiagram)) return@awaitEachGesture
                        down.consume()
                        val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
                        up.consume()
                        if (box != null) {
                            toggle(box)
                            return@awaitEachGesture
                        }
                        val caret = layout?.stretchedOffsetAt(up.position - margin)?.let(styled.offsetMapping::transformedToOriginal) ?: field.text.length
                        field = skipHidden(field, field.copy(selection = TextRange(caret)))
                        focus.requestFocus()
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

/** The same for justified text, whose spaces are wider than the layout says. */
private fun TextLayoutResult.stretchedOffsetAt(position: Offset): Int? {
    val near = offsetAt(position) ?: return null
    val text = layoutInput.text.text
    val line = getLineForVerticalPosition(position.y)
    val (start, end) = getLineStart(line) to getLineEnd(line, visibleEnd = true)
    val lastOfParagraph = getLineEnd(line).let { it == text.length || text[it - 1] == '\n' }
    val gaps = text.substring(start, end).count { it == ' ' }
    if (lastOfParagraph || gaps == 0 || getParagraphDirection(start) == ResolvedTextDirection.Rtl) return near
    val extra = (size.width - getHorizontalPosition(end - 1, true) - getBoundingBox(end - 1).width) / gaps
    return (start until end).minBy { abs(getHorizontalPosition(it, true) + extra * text.substring(start, it).count { c -> c == ' ' } - position.x) }
}

@Composable
private fun Tools(store: Store, note: Note, state: MutableState<TextFieldValue>, onDraw: () -> Unit) {
    var field by state
    var picking by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val current = remember(field) { inkAt(field.text, field.selection.end) }
    AnimatedVisibility(picking) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text("Select words, or tap one, then pick a color.", Modifier.padding(horizontal = 8.dp), style = NoteFonts[0].style(14f, colors.onSurface.copy(alpha = 0.75f)))
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup()) {
                for (ink in listOf(null) + Inks) {
                    val selected = current == ink?.name
                    Box(
                        Modifier.size(48.dp).padding(2.dp).clip(RoundedCornerShape(14.dp))
                            .background(colors.onSurface.copy(alpha = if (selected) 0.13f else 0f))
                            .selectable(selected, role = Role.RadioButton) {
                                colorWords(field, ink?.name)?.let {
                                    val was = field.text
                                    field = it
                                    store.edit(note.id) { copy(text = joinTexts(was, it.text, text)) }
                                }
                            }
                            .clearAndSetSemantics { contentDescription = ink?.name ?: "no color" },
                        Alignment.Center,
                    ) { Text("A", style = NoteFonts[0].style(21f, ink?.now ?: colors.onSurface).copy(fontWeight = FontWeight.Bold)) }
                }
            }
        }
    }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ picking = !picking }) {
            val now = Inks.find { it.name == current }?.now
            Column(Modifier.clearAndSetSemantics { contentDescription = "Word color" }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("A", style = NoteFonts[0].style(20f, now ?: colors.onSurface).copy(fontWeight = FontWeight.Medium, lineHeight = 1.1.em))
                Row(Modifier.size(15.dp, 3.dp)) {
                    for (i in listOf(0, 2, 3)) Box(Modifier.weight(1f).fillMaxHeight().background(now ?: Inks[i].now)) // red, green, blue
                }
            }
        }
        Action(R.drawable.ic_diagram, "Add a diagram", colors.onSurface, onClick = onDraw)
    }
}
