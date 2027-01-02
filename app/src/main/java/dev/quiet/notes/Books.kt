package dev.quiet.notes

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import java.text.Normalizer
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

// Must match books.js in the Windows app; both are tested with shared/shelves.json. A book is only the name its notes carry,
// so there is no list of books to keep in step.

/** Where notes from before there were books are. */
const val LEFTOVER = "Notes"
const val NAME_LENGTH = 24

/** [cover] is a place in the list of covers, and [height] is for a shelf of 290 dp. */
data class Book(val name: String, val count: Int, val cover: Int, val mark: String, val height: Int) {
    /** Long names take two lines on the spine. */
    val isLong get() = name.length > 11
    /** How many letters its longest line has there. */
    val letters get() = if (!isLong) name.length
    else name.indices.filter { name[it] == ' ' }.minOfOrNull { maxOf(it, name.length - it - 1) }.let { minOf(it ?: NAME_LENGTH, (name.length + 1) / 2 + 1) }
    /** Books get thicker with every note. */
    val thickness get() = minOf(84, maxOf(if (isLong) 58 else 46, 42 + 2 * count))
}

class Cover(val color: Color, val ink: Color)

/** The book a note is in. */
val Note.shelf get() = book.ifEmpty { LEFTOVER }

private val Accents = Regex("[\\u0300-\\u036f]+")
private val NotLetters = Regex("[^\\p{L}]+")
private val Spaces = Regex("\\s+")
private fun plain(name: String) = Normalizer.normalize(name, Normalizer.Form.NFD).replace(Accents, "").lowercase(Locale.ROOT)
private fun spread(name: String, over: Int) = (name.hashCode().toUInt() % over.toUInt()).toInt()

private fun JSONArray.strings() = List(length()) { getString(it) }

/** Which books there are and how each one looks, from books.json. */
class Library(source: String) {
    private class Kind(val mark: String, val cover: Int, val words: List<String>)

    private val json = JSONObject(source)
    private val others = json.getJSONArray("others").strings()
    private val kinds = json.getJSONArray("kinds").let { list ->
        List(list.length()) { i -> list.getJSONObject(i).run { Kind(getString("mark"), getInt("cover"), getJSONArray("words").strings()) } }
    }
    private val warm = covers("warm")
    private val cool = covers("cool")
    val marks = json.getJSONObject("marks").let { all -> all.keys().asSequence().associateWith { all.getString(it) } }

    private fun covers(name: String) = json.getJSONArray(name).let { list ->
        fun color(hex: String) = Color(0xFF000000 or hex.drop(1).toLong(16))
        List(list.length()) { i -> list.getJSONArray(i).strings().let { (cover, ink) -> Cover(color(cover), color(ink)) } }
    }

    fun cover(book: Book, scene: Scene) = (if (scene.cool) cool else warm)[book.cover]

    /** What a name is about decides its mark and its favorite cover. */
    private fun kindOf(name: String): Kind {
        val words = plain(name).split(NotLetters)
        return kinds.find { kind -> kind.words.any { start -> words.any { if (start.length < 4) it == start else it.startsWith(start) } } }
            ?: Kind(others[spread(name, others.size)], spread(name, warm.size), emptyList())
    }

    /** The books on the shelf, oldest first. No two look alike while there are covers left. */
    fun books(notes: List<Note>): List<Book> =
        notes.filter { it.text.isNotBlank() || it.filed != 0L }.groupBy { it.shelf }
            .map { (name, all) -> Triple(name, all.count { it.text.isNotBlank() && !it.archived }, all.minOf { it.filed }) }
            .filter { (_, count) -> count > 0 }
            .sortedWith(compareBy({ it.third }, { it.first }))
            .fold(emptyList()) { books, (name, count) ->
                val kind = kindOf(name)
                val taken = books.takeLast(if (books.size % warm.size == 0) warm.size else books.size % warm.size).map { it.cover }
                val cover = warm.indices.map { (kind.cover + it) % warm.size }.find { it !in taken } ?: kind.cover
                books + Book(name, count, cover, kind.mark, 190 + 6 * spread(name, 7))
            }

    /** The book that [name] means: one there is, whatever the capitals, or a new one. Null for no name at all. */
    fun named(name: String, notes: List<Note>): Book? {
        val clean = name.replace(Spaces, " ").trim().take(NAME_LENGTH).trimEnd { it.isWhitespace() || it.isHighSurrogate() }
        if (clean.isEmpty()) return null
        val there = books(notes).map { it.name } + notes.filter { it.text.isNotBlank() }.map { it.shelf } // some have only archived notes
        val exact = there.find { plain(it) == plain(clean) } ?: clean
        val now = System.currentTimeMillis()
        return books(notes + Note(now, text = "new", book = exact, filed = now)).find { it.name == exact }
    }
}

val LocalLibrary = staticCompositionLocalOf<Library> { error("No library") }

/** Spreads books of these widths over shelves of [width]. The first shelf keeps [corner] free, for the lamp or the cat. */
fun shelve(widths: List<Int>, width: Int, corner: Int, gap: Int = 4): List<List<Int>> {
    val shelves = mutableListOf(mutableListOf<Int>())
    var room = width - corner
    for ((i, wide) in widths.withIndex()) {
        if (wide > room && (shelves.size == 1 || shelves.last().isNotEmpty())) {
            shelves += mutableListOf<Int>()
            room = width
        }
        shelves.last() += i
        room -= wide + gap
    }
    return shelves
}
