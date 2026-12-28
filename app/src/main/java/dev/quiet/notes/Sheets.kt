package dev.quiet.notes

import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Drawer(onDismiss: () -> Unit, paper: Color = MaterialTheme.colorScheme.surface, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = paper) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            spacedBy(12.dp), content = content,
        )
    }

@Composable
private fun Title(text: String) =
    Text(text, style = NoteFonts[0].style(20f, MaterialTheme.colorScheme.onSurface).copy(fontWeight = FontWeight.Medium))

@Composable
fun MenuSheet(drive: Drive, settings: Settings, onDrive: () -> Unit, onDismiss: () -> Unit) = Drawer(onDismiss) {
    val colors = MaterialTheme.colorScheme
    Title("View")
    Row(horizontalArrangement = spacedBy(8.dp)) {
        for (view in Arrangement.entries) {
            val selected = settings.arrangement == view
            Column(
                Modifier.weight(1f).clip(NoteShape).background(if (selected) colors.primary else colors.background)
                    .selectable(selected, role = Role.RadioButton) { settings.use(view) }.padding(vertical = 12.dp),
                spacedBy(4.dp), Alignment.CenterHorizontally,
            ) {
                val ink = if (selected) colors.onPrimary else colors.onBackground
                Icon(painterResource(view.icon), null, tint = ink)
                Text(view.label, style = NoteFonts[0].style(14f, ink))
            }
        }
    }
    Title("Theme")
    FlowRow(horizontalArrangement = spacedBy(10.dp), verticalArrangement = spacedBy(12.dp), maxItemsInEachRow = 4) {
        Swatch("Phone", settings.theme == null, listOf(DefaultLight, DefaultDark), Modifier.weight(1f)) { settings.use(null as NoteTheme?) }
        for (theme in NoteThemes) Swatch(theme.name, settings.theme === theme, listOf(theme), Modifier.weight(1f)) { settings.use(theme) }
    }
    Row(
        Modifier.fillMaxWidth().clip(NoteShape).background(colors.background).clickable(onClick = onDrive).padding(16.dp),
        spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_cloud), null, tint = colors.primary)
        Text("Google Drive", Modifier.weight(1f), style = NoteFonts[0].style(16f, colors.onBackground))
        val state = when (drive) {
            Drive.Off -> "Not connected"
            is Drive.Failed -> "Needs attention"
            is Drive.Saved -> if (drive.inDrive) "Connected" else "Not in Drive"
            Drive.Saving -> "Saving…"
        }
        Text(state, style = NoteFonts[0].style(14f, if (drive.needsAttention) colors.error else colors.onSurfaceVariant))
    }
}

/** A tiny desk with one note on it; two halves for the choice that follows the phone. */
@Composable
private fun Swatch(name: String, selected: Boolean, themes: List<NoteTheme>, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.clip(NoteShape).selectable(selected, role = Role.RadioButton, onClick = onClick),
        spacedBy(4.dp), Alignment.CenterHorizontally,
    ) {
        val edge = if (selected) Modifier.border(2.5.dp, colors.primary, NoteShape) else Modifier.border(1.dp, colors.onSurface.copy(alpha = 0.15f), NoteShape)
        Row(Modifier.fillMaxWidth().height(56.dp).clip(NoteShape).then(edge)) {
            for (theme in themes) Box(Modifier.weight(1f).fillMaxHeight().background(theme.background), Alignment.Center) {
                Row(
                    Modifier.size(if (themes.size > 1) 24.dp else 38.dp, 28.dp).clip(NoteShape).background(theme.paper).padding(7.dp),
                    spacedBy(3.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(2.5.dp).fillMaxHeight().background(theme.accent))
                    Box(Modifier.weight(1f).height(2.5.dp).background(theme.ink))
                }
            }
        }
        Text(name, style = NoteFonts[0].style(13f, if (selected) colors.onSurface else colors.onSurfaceVariant))
    }
}

/**
 * Asks the picker to open in Drive's first account instead of wherever it was last.
 * ponytail: Drive doesn't document this address. If it ever changes, the picker just opens in its usual place.
 */
private fun Intent.startInDrive() = putExtra(
    DocumentsContract.EXTRA_INITIAL_URI,
    DocumentsContract.buildRootUri("com.google.android.apps.docs.storage", "acc=1"),
)

private class CreateInDrive : CreateDocument("application/gzip") {
    override fun createIntent(context: Context, input: String) = super.createIntent(context, input).startInDrive()
}

private class OpenFromDrive : OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>) = super.createIntent(context, input).startInDrive()
}

@Composable
fun DriveSheet(store: Store, onDismiss: () -> Unit) = Drawer(onDismiss) {
    val create = rememberLauncherForActivityResult(CreateInDrive()) { if (it != null) store.connect(it, created = true) }
    val open = rememberLauncherForActivityResult(OpenFromDrive()) { if (it != null) store.connect(it, created = false) }
    val context = LocalContext.current
    val body = NoteFonts[0].style(16f, MaterialTheme.colorScheme.onSurfaceVariant)
    val state = store.drive
    Title("Google Drive")
    Text(
        when (state) {
            Drive.Off -> "Keep all your notes in one small compressed file. Your phone will ask where to put it: choose Drive, then Save."
            Drive.Saving -> "Saving…"
            is Drive.Saved -> {
                val time = DateFormat.getTimeFormat(context).format(Date(state.at))
                if (state.inDrive) "Every change saves by itself to your file in Google Drive. Last saved at $time."
                else "Your notes file isn't in Google Drive but somewhere else, probably on this phone, so your other devices can't see it. " +
                    "To move to Drive, create a new file there. All your notes go along."
            }
            is Drive.Failed -> state.why
        },
        style = body,
    )
    if (state is Drive.Off || state.needsAttention) {
        Button({ create.launch("notes.json.gz") }, Modifier.fillMaxWidth()) { Text("Create a new file") }
        TextButton({ open.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) { Text("Use a file I already have") }
        Text(
            "If it opens somewhere else, tap ☰ at the top left of that screen and pick Drive. An arrow there instead? " +
                "Tap it until ☰ shows. If Drive isn't listed, open the Drive app and sign in first.",
            style = NoteFonts[0].style(14f, MaterialTheme.colorScheme.onSurfaceVariant),
        )
    }
    if (state is Drive.Failed) TextButton({ store.sync() }, Modifier.fillMaxWidth()) { Text("Try again") }
    if (state !is Drive.Off) TextButton({ store.disconnect() }, Modifier.fillMaxWidth()) { Text("Disconnect") }
}
