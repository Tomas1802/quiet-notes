package dev.quiet.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private class Switch(val icon: Int, val label: String, val isOn: Note.() -> Boolean, val flip: Note.() -> Note)

private val Switches = listOf(
    Switch(R.drawable.ic_pin, "Pin", { pinned }) { copy(pinned = !pinned) },
    Switch(R.drawable.ic_drawer, "Archive", { archived }) { copy(archived = !archived, pinned = false) },
    Switch(R.drawable.ic_justify, "Justify", { justified }) { copy(justified = !justified) },
    Switch(R.drawable.ic_book, "Pages", { paged }) { copy(paged = !paged) },
)

/** What a held note can do, on a sheet that looks like the note. */
@Composable
fun NoteSheet(store: Store, id: Long, onDismiss: () -> Unit) {
    val note = store.find(id)
    val paper = note.paper
    val ink = MaterialTheme.colorScheme.onSurface
    val danger = MaterialTheme.colorScheme.error
    var asking by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    fun move(book: String) {
        store.edit(id) { copy(book = book) }
        onDismiss() // it left this place
    }
    Drawer(onDismiss, paper) {
        Text(
            styled(firstLine(note.text)), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = note.look.style(20f, ink).copy(fontWeight = FontWeight.Bold),
        )
        if (asking) {
            Text("Delete this note on all your devices? This can't be undone.", style = NoteFonts[0].style(16f, ink))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), spacedBy(8.dp, Alignment.End)) {
                Choice("Keep it", ink) { asking = false }
                Choice("Delete note", danger) {
                    store.edit(id) { copy(text = "") }
                    onDismiss()
                }
            }
            return@Drawer
        }
        Row(horizontalArrangement = spacedBy(8.dp)) {
            for (switch in Switches) {
                val on = switch.isOn(note)
                val color = if (on) paper else ink
                Column(
                    Modifier.weight(1f).clip(NoteShape).background(if (on) ink else ink.copy(alpha = 0.07f))
                        .toggleable(on, role = Role.Switch) {
                            store.edit(id, switch.flip)
                            if (store.find(id).archived != note.archived) onDismiss() // it left this place
                        }.padding(vertical = 12.dp),
                    spacedBy(4.dp), Alignment.CenterHorizontally,
                ) {
                    Icon(painterResource(switch.icon), null, tint = color)
                    Text(switch.label, style = NoteFonts[0].style(14f, color))
                }
            }
        }
        BookChoices(store, note.shelf, onNew = { naming = true }) { if (it == note.shelf) onDismiss() else move(it) }
        Row(Modifier.padding(vertical = 4.dp).selectableGroup(), spacedBy(4.dp)) {
            NoteColors.forEachIndexed { i, color ->
                val selected = note.color == i
                Box(
                    Modifier.weight(1f).aspectRatio(1f).clip(CircleShape)
                        .selectable(selected, role = Role.RadioButton) { store.edit(id) { copy(color = i) } }
                        .semantics { contentDescription = color.name }
                        .padding(3.dp).background(color.now, CircleShape)
                        .border(if (selected) 2.5.dp else 1.dp, ink.copy(alpha = if (selected) 1f else 0.25f), CircleShape),
                )
            }
        }
        FlowRow(Modifier.offset(x = (-12).dp).selectableGroup()) {
            for (i in FontOrder) {
                val font = NoteFonts[i]
                val selected = note.look === font
                Box(
                    Modifier.clip(RoundedCornerShape(16.dp)).background(ink.copy(alpha = if (selected) 0.13f else 0f))
                        .selectable(selected, role = Role.RadioButton) { store.edit(id) { copy(font = i) } }
                        .heightIn(min = 44.dp).padding(horizontal = 12.dp),
                    Alignment.CenterStart,
                ) { Text(font.name, style = font.style(17f, ink), maxLines = 1) }
            }
        }
        Row(
            Modifier.clip(NoteShape).clickable(role = Role.Button) { asking = true }.heightIn(min = 48.dp).padding(end = 16.dp),
            spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_delete), null, tint = danger)
            Text("Delete", style = NoteFonts[0].style(16f, danger).copy(fontWeight = FontWeight.Medium))
        }
    }
    if (naming) NameBook(store, "Move it there", onDismiss = { naming = false }, onDone = ::move)
}

@Composable
private fun Choice(label: String, color: Color, onClick: () -> Unit) = Box(
    Modifier.clip(NoteShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 18.dp),
    Alignment.Center,
) { Text(label, style = NoteFonts[0].style(16f, color).copy(fontWeight = FontWeight.Medium)) }
