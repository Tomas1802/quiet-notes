package dev.quiet.notes

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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

private const val SWATCHES = 4 // in a row

enum class Sheet { None, Menu, Drive }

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
    FlowRow(horizontalArrangement = spacedBy(10.dp), verticalArrangement = spacedBy(12.dp), maxItemsInEachRow = SWATCHES) {
        Swatch("Phone", settings.theme == null, listOf(DefaultLight, DefaultDark), Modifier.weight(1f)) { settings.use(null as NoteTheme?) }
        for (theme in NoteThemes) Swatch(theme.name, settings.theme === theme, listOf(theme), Modifier.weight(1f)) { settings.use(theme) }
        repeat((SWATCHES - (NoteThemes.size + 1) % SWATCHES) % SWATCHES) { Spacer(Modifier.weight(1f)) } // the last ones keep their size
    }
    Row(
        Modifier.fillMaxWidth().clip(NoteShape).background(colors.background).clickable(onClick = onDrive).padding(16.dp),
        spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_cloud), null, tint = colors.primary)
        Text("Google Drive", Modifier.weight(1f), style = NoteFonts[0].style(16f, colors.onBackground))
        val state = when (drive) {
            Drive.Off -> "Signed out"
            is Drive.Failed -> "Needs attention"
            is Drive.Saved -> "Signed in"
            Drive.Saving -> "Saving…"
        }
        Text(state, style = NoteFonts[0].style(14f, if (drive is Drive.Failed) colors.error else colors.onSurfaceVariant))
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
            for (theme in themes) Box(Modifier.weight(1f).fillMaxHeight().background(theme.scene.wall), Alignment.Center) {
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

@Composable
fun DriveSheet(store: Store, onSignIn: () -> Unit, onDismiss: () -> Unit) = Drawer(onDismiss) {
    val context = LocalContext.current
    val state = store.drive
    Title("Google Drive")
    Text(
        when (state) {
            Drive.Off -> "Sign in with the same Google account here and on your PC, and both show the same notes. " +
                "They live in one small file in your Google Drive. Notes can't see anything else there."
            Drive.Saving -> "Saving…"
            is Drive.Saved -> "Signed in as ${state.email}. Every change saves by itself. " +
                "Last checked at ${DateFormat.getTimeFormat(context).format(Date(state.at))}."
            is Drive.Failed -> state.why
        },
        style = NoteFonts[0].style(16f, MaterialTheme.colorScheme.onSurfaceVariant),
    )
    if (state is Drive.Off || state is Drive.Failed && state.lapsed) {
        Button(onSignIn, Modifier.fillMaxWidth()) { Text("Sign in with Google") }
    }
    if (store.email != null) TextButton({ store.signOut() }, Modifier.fillMaxWidth()) { Text("Sign out") }
}
