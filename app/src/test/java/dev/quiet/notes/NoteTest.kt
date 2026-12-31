package dev.quiet.notes

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000

    @Test fun `round trip keeps every field`() {
        val notes = listOf(
            Note(now, now + 5, "# Title\n\"quoted\" / ñ 漢字 🌱\n- [x] done", font = 3, color = 5, pinned = true),
            Note(now + 1, now + 9, "b", archived = true),
            Note(now + 2),
            Note(now + 3, text = "moved up", order = now + 90, moved = now + 5),
            Note(now + 4, text = "moved down", order = now - 90, moved = now + 6),
        )
        assertEquals(notes, decode(encode(notes)))
    }

    @Test fun `every flag is kept`() {
        val notes = List(16) { i -> Note(now + i, text = "a", pinned = i and 1 != 0, archived = i and 2 != 0, justified = i and 4 != 0, paged = i and 8 != 0) }
        assertEquals(notes, decode(encode(notes)))
        assertEquals(List(16) { it }, notes.map { it.flags })
    }

    @Test fun `a new empty file holds no notes`() = assertEquals(emptyList<Note>(), decode(ByteArray(0)))

    @Test fun `foreign files are refused`() {
        assertThrows(BadFile::class.java) { decode("just some text".toByteArray()) }
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write("{\"a\":1}".toByteArray()) } }
        assertThrows(BadFile::class.java) { decode(zipped.toByteArray()) }
    }

    @Test fun `oversized and absurdly nested files are refused`() {
        assertThrows(BadFile::class.java) { ByteArray(100).inputStream().readCapped(limit = 99) }
        assertEquals(100, ByteArray(100).inputStream().readCapped(limit = 100).size)
        val nested = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write("[".repeat(200_000).toByteArray()) } }
        assertThrows(BadFile::class.java) { decode(nested.toByteArray()) }
    }

    @Test fun `truncated backup is refused`() {
        val bytes = encode(listOf(Note(now, text = "hello world ".repeat(20))))
        assertThrows(BadFile::class.java) { decode(bytes.copyOf(bytes.size / 2)) }
    }

    @Test fun `leftover bytes after a shorter write are ignored`() {
        val notes = listOf(Note(now, text = "short"))
        assertEquals(notes, decode(encode(notes) + ByteArray(40) { 7 }))
    }

    @Test fun `file is much smaller than the text`() {
        val notes = List(50) { Note(now + it, text = "# Groceries $it\n- [ ] milk\n- [ ] bread\n- [x] coffee beans\n") }
        assertTrue(encode(notes).size < notes.sumOf { it.text.length } / 4)
    }

    @Test fun `merge keeps the newest version of each note`() {
        val local = listOf(Note(now, now + 10, "local"), Note(now + 1, now + 10, "old"))
        val remote = listOf(Note(now + 2, text = "only remote"), Note(now + 1, now + 20, "new"), Note(now, now + 5, "stale"))
        assertEquals(listOf("local", "new", "only remote"), merge(local, remote, emptyList(), now).map { it.text })
    }

    /** Moves the note at [from] to [to], and returns the ids as they are shown afterwards. */
    private fun List<Note>.move(from: Int, to: Int): List<Note> {
        val moved = toMutableList().apply { add(to, removeAt(from)) }
        val orders = reorder(moved, to, now + day).toMap()
        val result = map { it.copy(order = orders[it.id] ?: it.order) }.sortedWith(ByOrder)
        assertEquals(moved.map { it.id }, result.map { it.id })
        return result
    }

    @Test fun `a moved note stays where it was put`() {
        val notes = List(5) { Note(now - it * 60_000, text = "a") }
        for (from in notes.indices) for (to in notes.indices) notes.move(from, to)
        assertEquals(1, reorder(notes, 2, now).size) // the others keep their place, so nothing else needs saving
    }

    @Test fun `notes give way when there is no room between them`() {
        var close = List(6) { Note(now - it, text = "a") }
        repeat(40) { close = close.move(from = 5, to = 1) }
        val tied = List(4) { Note(now - it, text = "a", order = now) }
        tied.move(3, 1)
    }

    @Test fun `a new note comes before one that was moved to the top`() {
        val moved = reorder(listOf(Note(now - 9), Note(now - 5)), 0, now).single().second
        assertTrue(moved > now - 5 && Note(now + 1).order > moved)
    }

    @Test fun `moving a note keeps newer text from another device, and the other way round`() {
        val dragged = Note(now, now + 1, "old text", order = now + 70, moved = now + 9)
        val edited = Note(now, now + 5, "new text", order = now + 30, moved = now + 2)
        val both = listOf(edited.copy(order = now + 70, moved = now + 9))
        assertEquals(both, merge(listOf(dragged), listOf(edited), emptyList(), now))
        assertEquals(both, merge(listOf(edited), listOf(dragged), emptyList(), now))
    }

    @Test fun `on a tie both devices pick the same version`() {
        val (local, remote) = listOf("local", "remote").map { listOf(Note(now, text = it)) }
        assertEquals("remote", merge(local, remote, emptyList(), now).single().text)
        assertEquals("remote", merge(remote, local, emptyList(), now).single().text)
    }

    @Test fun `an emptied note stays emptied on other devices, then expires`() {
        val emptied = Note(now, now + 10, "")
        assertEquals("", merge(listOf(Note(now, text = "text")), listOf(emptied), emptyList(), now).single().text)
        assertEquals(emptyList<Note>(), merge(listOf(emptied), emptyList(), emptyList(), now + 91 * day))
    }
}
