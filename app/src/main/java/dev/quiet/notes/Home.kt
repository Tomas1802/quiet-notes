package dev.quiet.notes

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

enum class Sheet { None, Menu, Drive }

private val PEEK = 84.dp

@Composable
fun Home(
    store: Store,
    settings: Settings,
    next: Long,
    archive: Boolean,
    onArchive: (Boolean) -> Unit,
    scroll: LazyStaggeredGridState,
    onOpen: (Long) -> Unit,
    cardModifier: @Composable (Long) -> Modifier,
) {
    val shown = remember(store.notes, archive) {
        store.notes.filter { it.archived == archive && it.text.isNotBlank() }
            .sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.modified })
    }
    var sheet by rememberSaveable { mutableStateOf(Sheet.None) }
    var held by rememberSaveable { mutableStateOf<Long?>(null) } // the note whose options are open
    // Out here, so Google's answer still arrives when the sheet was closed meanwhile.
    val google = rememberLauncherForActivityResult(StartIntentSenderForResult()) { store.signedIn(it.data) }
    val view = settings.arrangement
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    Box(Modifier.fillMaxSize()) {
        LazyVerticalStaggeredGrid(
            columns = if (view == Arrangement.Board) StaggeredGridCells.Adaptive(150.dp) else StaggeredGridCells.Fixed(1),
            state = scroll,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp + safe.calculateLeftPadding(direction),
                end = 16.dp + safe.calculateRightPadding(direction),
                top = 12.dp + safe.calculateTopPadding(),
                bottom = PEEK + 28.dp + safe.calculateBottomPadding(),
            ),
            verticalItemSpacing = when (view) {
                Arrangement.Lines -> 4.dp
                Arrangement.Pile -> 0.dp
                else -> 10.dp
            },
            horizontalArrangement = spacedBy(10.dp),
        ) {
            item(key = "header", span = StaggeredGridItemSpan.FullLine) { Header(store.drive, archive, onArchive) { sheet = it } }
            if (shown.isEmpty()) item(key = "empty", span = StaggeredGridItemSpan.FullLine) { Empty(archive) }
            itemsIndexed(
                shown,
                key = { _, note -> note.id },
                // On the board, pinned notes take the full width, so they need no section label.
                span = { _, note -> if (note.pinned) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane },
            ) { i, note ->
                NoteItem(note, view, last = i == shown.lastIndex, Modifier.animateItem(), cardModifier(note.id), onHold = { held = note.id }) { onOpen(note.id) }
            }
        }
        if (!archive) {
            NextPage(
                store.find(next), onClick = { onOpen(next) },
                Modifier.align(Alignment.BottomCenter).then(cardModifier(next)).height(PEEK + safe.calculateBottomPadding()),
            )
        }
    }
    when (sheet) {
        Sheet.None -> Unit
        Sheet.Menu -> MenuSheet(store.drive, settings, onDrive = { sheet = Sheet.Drive }) { sheet = Sheet.None }
        Sheet.Drive -> DriveSheet(
            store, onSignIn = { store.signIn { google.launch(IntentSenderRequest.Builder(it.intentSender).build()) } },
        ) { sheet = Sheet.None }
    }
    held?.let { NoteSheet(store, it) { held = null } }
}

@Composable
private fun Header(drive: Drive, archive: Boolean, onArchive: (Boolean) -> Unit, onSheet: (Sheet) -> Unit) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), spacedBy(4.dp), Alignment.CenterVertically) {
        Place(R.drawable.ic_notes, "Notes", !archive) { onArchive(false) }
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
private fun NextPage(note: Note, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.fillMaxWidth().padding(horizontal = 22.dp).offset(y = 14.dp).rotate(-1.5f)
            .shadow(12.dp, NoteShape).background(colors.surface).clickable(onClickLabel = "Write a new note", role = Role.Button, onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 22.dp, vertical = 16.dp), spacedBy(8.dp), Alignment.CenterVertically) {
            Box(Modifier.width(2.5.dp).height(26.dp).background(colors.primary))
            Text("Write here", style = note.look.style(20f, colors.onSurfaceVariant))
        }
    }
}

@Composable
private fun Empty(archive: Boolean) {
    val message = if (archive) "Nothing archived. Hold a note and choose Archive to put it away here."
    else "Nothing written yet. The blank page below is yours."
    Text(message, Modifier.padding(6.dp), style = NoteFonts[0].style(17f, MaterialTheme.colorScheme.onSurfaceVariant))
}
