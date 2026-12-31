package dev.quiet.notes

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private const val PREVIEW_CHARS = 600
private val THUMBNAIL_HEIGHT = 160.dp
private val BLANK_LINES = Regex("\\n\\s*\\n")

@Composable
fun styled(text: String): AnnotatedString {
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    val dark = darkTheme
    return remember(text, ink, accent, dark) { markdown(text, ink, accent, dark).text }
}

/** A box with the start of the note. [touch] is what tapping and holding it do. */
@Composable
fun Card(note: Note, view: Arrangement, modifier: Modifier, touch: Modifier) {
    val words = remember(note.text) { withoutDiagrams(note.text).trim().replace(BLANK_LINES, "\n") }
    val diagram = remember(note.text) { findDiagrams(note.text).firstOrNull() }
    Box(modifier.fillMaxWidth().clip(NoteShape).background(note.paper).then(touch)) {
        Column(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 16.dp, end = 16.dp), spacedBy(10.dp)) {
            if (words.isNotEmpty()) Text(
                styled(words.take(PREVIEW_CHARS)),
                style = note.look.style(if (view == Arrangement.Grid) 15f else 16f, MaterialTheme.colorScheme.onSurface),
                maxLines = if (view == Arrangement.Grid) 8 else 5,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = if (note.pinned) 24.dp else 0.dp),
            )
            if (diagram != null) Thumbnail(diagram)
        }
        if (note.pinned) Icon(
            painterResource(R.drawable.ic_pin_filled), "Pinned",
            Modifier.align(Alignment.TopEnd).padding(14.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun Thumbnail(diagram: Diagram) {
    val picture = picture(diagram.source)
    val size = Modifier.fillMaxWidth().heightIn(max = THUMBNAIL_HEIGHT)
    if (picture == null) Box(size.height(THUMBNAIL_HEIGHT / 2)) else Image(picture, "Diagram", size)
}

fun firstLine(text: String) = withoutDiagrams(text).trim().lineSequence().first().trimStart('#', ' ').ifEmpty { "Diagram" }
