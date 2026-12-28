package dev.quiet.notes

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

private val PICTURE_MAX_HEIGHT = 420.dp
val PICTURE_EDGE = 12.dp
private val PICTURE_GAP = 8.dp

/** A diagram of a note as it's shown: [image] is null until it's drawn, and [room] is the line height that makes place for it. */
data class Picture(val diagram: Diagram, val image: ImageBitmap?, val size: DpSize, val room: TextUnit)

/** The diagrams of a note whose lines are [width] wide. Each takes up [maxHeight] at most, with the space around it. */
@Composable
fun pictures(text: String, style: TextStyle, width: Dp, maxHeight: Dp = Dp.Infinity): List<Picture> {
    val density = LocalDensity.current
    val around = (PICTURE_EDGE + PICTURE_GAP) * 2
    return remember(text) { findDiagrams(text) }.map { diagram ->
        val image = picture(diagram.source)
        val size = image.fit(width - PICTURE_EDGE * 2, minOf(PICTURE_MAX_HEIGHT, maxHeight - around), density)
        // A line with its own height is a paragraph of its own, and Compose adds an empty line where paragraphs meet.
        val meetings = listOf(diagram.from > 0, diagram.to < text.length).count { it }
        val room = with(density) { (size.height + around - (style.fontSize * style.lineHeight.value * meetings).toDp()).coerceAtLeast(1.dp).toSp() }
        Picture(diagram, image, size, room)
    }
}

/** At its own size, or smaller if that's too wide or too tall. A picture that isn't drawn yet gets a place to appear in. */
private fun ImageBitmap?.fit(width: Dp, height: Dp, density: Density): DpSize = with(density) {
    if (this@fit == null) return DpSize(width, minOf(120.dp, height))
    val scale = minOf(1f, width / this@fit.width.toDp(), height / this@fit.height.toDp())
    DpSize(this@fit.width.toDp() * scale, this@fit.height.toDp() * scale)
}

/** The lines that make room for the diagram shown at [offset]: its own, and the empty ones next to it. */
fun TextLayoutResult.linesFor(offset: Int): IntRange {
    val end = layoutInput.text.length
    val first = if (offset == 0) 0 else getLineForOffset(minOf(offset - 1, end)) + 1
    val last = if (offset + 2 > end) lineCount - 1 else getLineForOffset(offset + 2) - 1
    return minOf(first, lineCount - 1)..maxOf(last, minOf(first, lineCount - 1))
}

/** From where to where those lines reach. */
fun TextLayoutResult.roomFor(offset: Int): ClosedFloatingPointRange<Float> = linesFor(offset).let { getLineTop(it.first)..getLineBottom(it.last) }

/** A diagram in the note, drawn over the room the text leaves for it. */
@Composable
fun PictureInNote(picture: Picture, picked: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val edge = if (picked) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, NoteShape) else Modifier
    Box(
        modifier.fillMaxWidth().clip(NoteShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)).then(edge)
            .clickable(onClickLabel = "Edit the diagram", role = Role.Button, onClick = onClick).padding(PICTURE_EDGE),
        Alignment.Center,
    ) {
        if (picture.image == null) Box(Modifier.size(picture.size).semantics { contentDescription = "Diagram" })
        else Image(picture.image, "Diagram", Modifier.size(picture.size))
    }
}
