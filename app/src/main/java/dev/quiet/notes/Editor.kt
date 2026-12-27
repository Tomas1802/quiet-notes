package dev.quiet.notes

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

private const val HINT = "# Title\n**bold**, *italic*\n- list\n- [ ] to do"

private val MARGIN = 24.dp
private val TOP_MARGIN = 12.dp

private enum class Panel { None, Font, Color }

@Composable
fun Editor(store: Store, id: Long, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val note = store.find(id)
    val ink = MaterialTheme.colorScheme.onSurface
    Column(modifier.fillMaxSize().background(note.paper).safeDrawingPadding()) {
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
        Page(store, note, Modifier.weight(1f))
        Tools(store, note)
    }
}

@Composable
private fun Action(icon: Int, label: String, tint: Color, onClick: () -> Unit) =
    IconButton(onClick) { Icon(painterResource(icon), label, tint = tint) }

@Composable
private fun Page(store: Store, note: Note, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    var field by remember { mutableStateOf(TextFieldValue(note.text, TextRange(note.text.length))) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val styled by remember(ink, accent) { derivedStateOf { markdown(field.text, ink, accent, field.selection.takeIf { focused }) } }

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
                inner()
            },
            modifier = Modifier
                .verticalScroll(rememberScrollState())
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

@Composable
private fun Tools(store: Store, note: Note) {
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
    }
}
