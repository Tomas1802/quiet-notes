package dev.quiet.notes

import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val PREVIEW_CHARS = 600
private const val PAGE_CHARS = 2_000
private val SHEET_HEIGHT = 168.dp
private val SHEET_SHOWING = 82.dp
private val THUMBNAIL_HEIGHT = 240.dp

/** [place] moves the item within the list; [grow] turns it into the open page. */
@Composable
fun NoteItem(note: Note, view: Arrangement, last: Boolean, place: Modifier, grow: Modifier, onHold: () -> Unit, onClick: () -> Unit) {
    val open = Modifier.combinedClickable(onClickLabel = "Open", onLongClickLabel = "Show options", onLongClick = onHold, onClick = onClick)
    when (view) {
        Arrangement.Board -> Card(note, if (note.pinned) 16f else 15f, if (note.pinned) 8 else 11, PREVIEW_CHARS, place.then(grow), open)
        Arrangement.Pages -> Card(note, 17f, 40, PAGE_CHARS, place.then(grow), open)
        Arrangement.Lines -> Line(note, place.then(grow), open)
        Arrangement.Pile -> Card(
            note, 17f, 5, PREVIEW_CHARS,
            (if (last) place else place.showing(SHEET_SHOWING)).then(grow).height(SHEET_HEIGHT)
                .rotate(tilt(note)).shadow(6.dp, NoteShape)
                .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), NoteShape),
            open,
        )
    }
}

/** A steady -1.2 to 1.2 degrees per note, so the pile looks dropped rather than aligned. */
private fun tilt(note: Note) = (note.id % 5 - 2) * 0.6f

/** Takes up only [height] in the list, letting the next sheet cover the rest. */
private fun Modifier.showing(height: Dp) = layout { measurable, constraints ->
    val sheet = measurable.measure(constraints)
    layout(sheet.width, height.roundToPx()) { sheet.place(0, 0) }
}

@Composable
fun styled(text: String): AnnotatedString {
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    val dark = darkTheme
    return remember(text, ink, accent, dark) { markdown(text, ink, accent, dark).text }
}

@Composable
private fun Card(note: Note, size: Float, lines: Int, chars: Int, modifier: Modifier, open: Modifier) {
    val words = remember(note.text) { withoutDiagrams(note.text).trim() }
    val diagram = remember(note.text) { findDiagrams(note.text).firstOrNull() }
    Box(modifier.fillMaxWidth().clip(NoteShape).background(note.paper).then(open)) {
        Column(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 16.dp, end = 16.dp), spacedBy(10.dp)) {
            if (words.isNotEmpty()) Text(
                styled(words.take(chars)),
                style = note.look.style(size, MaterialTheme.colorScheme.onSurface),
                maxLines = lines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = if (note.pinned) 24.dp else 0.dp),
            )
            if (diagram != null) Thumbnail(diagram)
        }
        if (note.pinned) Pinned(Modifier.align(Alignment.TopEnd).padding(14.dp))
    }
}

@Composable
private fun Thumbnail(diagram: Diagram) {
    val picture = picture(diagram.source)
    val size = Modifier.fillMaxWidth().heightIn(max = THUMBNAIL_HEIGHT)
    if (picture == null) Box(size.height(THUMBNAIL_HEIGHT / 2)) else Image(picture, "Diagram", size)
}

@Composable
private fun Line(note: Note, modifier: Modifier, open: Modifier) {
    val context = LocalContext.current
    val date = remember(note.modified) {
        DateUtils.formatDateTime(context, note.modified, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)
    }
    Row(
        modifier.fillMaxWidth().clip(NoteShape).background(note.paper).then(open).heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Text(
            styled(remember(note.text) { firstLine(note.text) }.take(PREVIEW_CHARS)),
            Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = note.look.style(17f, MaterialTheme.colorScheme.onSurface),
        )
        if (note.pinned) Pinned()
        Text(date, style = NoteFonts[0].style(13f, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)))
    }
}

fun firstLine(text: String) = withoutDiagrams(text).trim().lineSequence().first().trimStart('#', ' ').ifEmpty { "Diagram" }

@Composable
private fun Pinned(modifier: Modifier = Modifier) =
    Icon(painterResource(R.drawable.ic_pin_filled), "Pinned", modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
