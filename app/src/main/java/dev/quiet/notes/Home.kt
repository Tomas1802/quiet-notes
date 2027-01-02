package dev.quiet.notes

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyStaggeredGridState

/** How much of the next blank page shows. */
val PEEK = 84.dp

/** The notes of [book], or the archived ones if that's null. [top] is the row of buttons above them. */
@Composable
fun Home(
    store: Store,
    settings: Settings,
    next: Long,
    book: Book?,
    onRename: () -> Unit,
    onOpen: (Long) -> Unit,
    onWrite: () -> Unit,
    top: @Composable () -> Unit,
    modifier: Modifier,
    cardModifier: @Composable (Long) -> Modifier,
) {
    val name = book?.name
    val shown = remember(store.notes, name) {
        store.notes.filter { it.text.isNotBlank() && if (name == null) it.archived else !it.archived && it.shelf == name }
            .sortedWith(compareByDescending<Note> { it.pinned }.then(ByOrder))
    }
    val scroll = rememberLazyStaggeredGridState()
    var moving by remember { mutableStateOf<List<Note>?>(null) } // how they stand while one is being dragged
    var held by rememberSaveable { mutableStateOf<Long?>(null) } // the note whose options are open
    val view = settings.arrangement
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val bottom = PEEK + safe.calculateBottomPadding()
    val latest by rememberUpdatedState(shown)
    val sorter = rememberReorderableLazyStaggeredGridState(scroll, PaddingValues(top = safe.calculateTopPadding(), bottom = bottom)) { from, to ->
        moving = (moving ?: latest).moved(from.key, to.key)
    }
    val away by animateDpAsState(if (sorter.isAnyItemDragging) bottom + 40.dp else 0.dp, label = "blank page")
    val haptics = LocalHapticFeedback.current
    var still by remember { mutableStateOf(true) } // the finger hasn't moved since it came down

    /** Saves the place that the note has in [cards]. */
    fun keep(cards: List<Note>, id: Long) {
        val part = cards.filter { it.pinned == cards.first { note -> note.id == id }.pinned }
        for ((note, order) in reorder(part, part.indexOfFirst { it.id == id }, System.currentTimeMillis())) store.move(note, order)
    }
    /** For screen readers, which can't drag. */
    fun step(note: Note, by: Int): Boolean {
        val to = shown.getOrNull(shown.indexOf(note) + by) ?: return false
        val cards = shown.moved(note.id, to.id)
        if (cards == shown) return false
        keep(cards, note.id)
        return true
    }
    Box(modifier) {
        LazyVerticalStaggeredGrid(
            columns = if (view == Arrangement.Grid) StaggeredGridCells.Adaptive(150.dp) else StaggeredGridCells.Fixed(1),
            state = scroll,
            // Watched from out here, because a dragged card moves along with the finger.
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val start = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial).position
                    still = true
                    do {
                        val finger = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                        if ((finger.position - start).getDistance() > viewConfiguration.touchSlop) still = false
                    } while (finger.pressed)
                }
            },
            contentPadding = PaddingValues(
                start = 16.dp + if (book == null) safe.calculateLeftPadding(direction) else 0.dp,
                end = 16.dp + safe.calculateRightPadding(direction),
                top = 12.dp + safe.calculateTopPadding(),
                bottom = bottom + 28.dp,
            ),
            verticalItemSpacing = 10.dp,
            horizontalArrangement = spacedBy(10.dp),
        ) {
            item(key = "header", span = StaggeredGridItemSpan.FullLine) { top() }
            if (book != null) item(key = "title", span = StaggeredGridItemSpan.FullLine) { BookTitle(book, onRename) }
            if (shown.isEmpty()) item(key = "empty", span = StaggeredGridItemSpan.FullLine) { Empty() }
            val (pinned, others) = (moving ?: shown).partition { it.pinned }
            for ((title, cards) in listOf("Pinned" to pinned, "Others" to others)) {
                if (pinned.isNotEmpty() && cards.isNotEmpty()) item(key = title, span = StaggeredGridItemSpan.FullLine) { Part(title) }
                items(cards, key = { it.id }) { note ->
                    ReorderableItem(sorter, note.id) { lifted ->
                        Card(
                            note, view, (if (lifted) Modifier.rotate(1.5f).shadow(12.dp, NoteShape) else Modifier).then(cardModifier(note.id)),
                            Modifier.clickable(onClickLabel = "Open") { onOpen(note.id) }.semantics {
                                onLongClick("Show options") { held = note.id; true }
                                customActions = listOf(
                                    CustomAccessibilityAction("Move up") { step(note, -1) }, CustomAccessibilityAction("Move down") { step(note, 1) },
                                )
                            }.longPressDraggableHandle(
                                onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                                onDragStopped = {
                                    // The library may still hold an older [note] here, so only its id counts.
                                    moving?.let { keep(it, note.id) }
                                    moving = null
                                    if (still) held = note.id
                                },
                            ),
                        )
                    }
                }
            }
        }
        if (book != null) {
            val cover = LocalLibrary.current.cover(book, currentTheme.scene)
            NextPage(
                store.find(next), Scene.Page(cover.color, cover.ink, cover.ink), onWrite,
                Modifier.align(Alignment.BottomCenter).offset { IntOffset(0, away.roundToPx()) }.then(cardModifier(next)).height(bottom),
            )
        }
    }
    held?.let { NoteSheet(store, it) { held = null } }
}

/** The cards once [card] took the place of [other]. Pinned notes stay with the pinned ones. */
private fun List<Note>.moved(card: Any, other: Any): List<Note> {
    val from = indexOfFirst { it.id == card }
    val to = indexOfFirst { it.id == other }
    if (from < 0 || to < 0 || this[from].pinned != this[to].pinned) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

@Composable
private fun Part(title: String) =
    Text(title, Modifier.padding(start = 6.dp, top = 4.dp), style = NoteFonts[0].style(15f, MaterialTheme.colorScheme.onSurfaceVariant))

@Composable
private fun BookTitle(book: Book, onRename: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scene = currentTheme.scene
    Column(Modifier.padding(start = 6.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(book.name, Modifier.weight(1f, fill = false), style = bookStyle(scene, 31f, colors.onBackground))
            IconButton(onRename) { Icon(painterResource(R.drawable.ic_pen), "Rename this book", Modifier.size(20.dp), colors.onSurfaceVariant) }
        }
        Text(counted(book.count), style = bookStyle(scene, 16f, colors.onSurfaceVariant, bold = false))
    }
}

/** The buttons above the shelf and the notes. */
@Composable
fun Header(drive: Drive, onShelf: Boolean, archive: Boolean, onArchive: (Boolean) -> Unit, onSheet: (Sheet) -> Unit) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), spacedBy(4.dp), Alignment.CenterVertically) {
        Place(R.drawable.ic_shelf, "Shelf", onShelf) { onArchive(false) }
        Place(R.drawable.ic_drawer, "Archive", archive) { onArchive(true) }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { onSheet(Sheet.Drive) }) {
            val (icon, description) = when (drive) {
                Drive.Off -> R.drawable.ic_cloud to "Sign in with Google"
                Drive.Saving -> R.drawable.ic_cloud_sync to "Saving"
                is Drive.Saved -> R.drawable.ic_cloud_done to "Saved to Drive"
                is Drive.Failed -> R.drawable.ic_cloud_off to "Not saved to Drive"
            }
            Icon(painterResource(icon), description, tint = if (drive is Drive.Failed) MaterialTheme.colorScheme.error else soft)
        }
        IconButton(onClick = { onSheet(Sheet.Menu) }) { Icon(painterResource(R.drawable.ic_menu), "Views and themes", tint = soft) }
    }
}

/** The place you're in sits on a scrap of paper. */
@Composable
private fun Place(icon: Int, label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(56.dp, 48.dp).clip(NoteShape)
            .background(if (selected) colors.surface else Color.Transparent)
            .selectable(selected, role = Role.Tab, onClick = onClick),
        Alignment.Center,
    ) {
        Icon(painterResource(icon), label, Modifier.size(26.dp), tint = if (selected) colors.primary else colors.onSurfaceVariant)
    }
}

/** Instead of a button: the next blank page, peeking over the bottom edge. */
@Composable
fun NextPage(note: Note, page: Scene.Page, onClick: () -> Unit, modifier: Modifier, asking: Boolean = false) {
    val action = if (asking) "Not now" else "Write a new note"
    Box(
        modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 22.dp).offset(y = 14.dp).rotate(-1.5f)
            .shadow(12.dp, NoteShape).background(page.paper).clickable(onClickLabel = action, role = Role.Button, onClick = onClick),
    ) {
        if (asking) Column(Modifier.navigationBarsPadding().padding(horizontal = 22.dp, vertical = 14.dp)) {
            Text("Pick a book and start writing.", style = note.look.style(18f, page.ink))
            Text("Not now", style = note.look.style(16f, page.ink).copy(textDecoration = TextDecoration.Underline))
        } else Row(Modifier.padding(horizontal = 22.dp, vertical = 16.dp), spacedBy(8.dp), Alignment.CenterVertically) {
            Box(Modifier.width(2.5.dp).height(26.dp).background(page.caret))
            Text("Write here", style = note.look.style(20f, page.ink))
        }
    }
}

@Composable
private fun Empty() {
    val message = "Nothing archived. Hold a note and choose Archive to put it away here."
    Text(message, Modifier.padding(6.dp), style = NoteFonts[0].style(17f, MaterialTheme.colorScheme.onSurfaceVariant))
}
