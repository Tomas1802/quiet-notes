package dev.quiet.notes

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(listOf("local", "new", "only remote"), merge(local, remote, now).map { it.text })
    }

    @Test fun `an unsynced local edit wins a tie`() =
        assertEquals("local", merge(listOf(Note(now, text = "local")), listOf(Note(now, text = "remote")), now).single().text)

    @Test fun `an emptied note stays emptied on other devices, then expires`() {
        val emptied = Note(now, now + 10, "")
        assertEquals("", merge(listOf(Note(now, text = "text")), listOf(emptied), now).single().text)
        assertEquals(emptyList<Note>(), merge(listOf(emptied), emptyList(), now + 91 * day))
    }

    @Test fun `only files in Google Drive count as saved to Drive`() {
        assertTrue(isInDrive("com.google.android.apps.docs.storage"))
        assertTrue(isInDrive("com.google.android.apps.docs.storage.legacy"))
        for (elsewhere in listOf("com.android.externalstorage.documents", "com.android.providers.downloads.documents", null)) {
            assertFalse(isInDrive(elsewhere))
        }
        assertTrue(Drive.Saved(0, inDrive = false).needsAttention)
        assertFalse(Drive.Saved(0, inDrive = true).needsAttention)
    }
}
