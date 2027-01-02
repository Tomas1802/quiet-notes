package dev.quiet.notes

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Windows app reads and writes the same Drive file, so each side checks a file written by the other. */
class SharedFormatTest {
    private val now = 1_800_000_000_000

    /** The same notes as in notes.rs. */
    private val shared = listOf(
        Note(now, now + 5, "# Title\n\"quoted\" / ñ 漢字 🌱\n- [x] done", font = 3, color = 5, pinned = true),
        Note(now + 1, now + 9, "b", archived = true),
        Note(now + 2),
        Note(now + 3, now + 4, "{red:one} two", justified = true, paged = true),
        Note(now + 4, text = "moved", order = now - 7, moved = now + 6),
        Note(now + 5, text = "in a book", book = "Diseño 🌙", filed = now + 8),
        Note(now + 6, text = "moved, in a book", order = now - 9, moved = now + 7, book = "Work", filed = now + 6),
    )

    @Test fun `reads what both apps write`() {
        val mine = File("../shared/from-android.json.gz")
        if (!mine.exists()) mine.writeBytes(encode(shared))
        for (file in listOf(mine, File("../shared/from-windows.json.gz"))) {
            if (file.exists()) assertEquals(file.name, shared, decode(file.readBytes()))
        }
    }
}
