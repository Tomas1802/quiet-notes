package dev.quiet.notes

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONArray
import org.json.JSONException

/** [id] is the creation time. A note with blank text counts as deleted. */
data class Note(
    val id: Long,
    val modified: Long = id,
    val text: String = "",
    val font: Int = 0,
    val color: Int = 0,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val justified: Boolean = false,
    /** Read page by page instead of scrolling. */
    val paged: Boolean = false,
    /** Notes with a higher number come first. A note keeps its creation time until someone moves it. */
    val order: Long = id,
    /** When it was last given a place. Apart from [modified], so moving a note never beats newer text from another device. */
    val moved: Long = 0,
    /** The name of the book it's in. Notes from before there were books have none. */
    val book: String = "",
    /** When it was put in that book, which decides between two devices. */
    val filed: Long = 0,
) {
    val flags get() = (if (pinned) 1 else 0) + (if (archived) 2 else 0) + (if (justified) 4 else 0) + (if (paged) 8 else 0)
}

class BadFile(cause: Throwable? = null) : IOException("Not a notes backup", cause)

// ponytail: a device that stays offline longer than this can bring a deleted note back.
private const val KEEP_DELETED_MS = 90L * 24 * 60 * 60 * 1000

/** Far above any real set of notes; stops a wrongly picked video or a zip bomb from exhausting memory. */
private const val MAX_BYTES = 32 * 1024 * 1024

/** The notes of both sides, those on both joined by the rules in Merge.kt. [base] is what they had in common last. */
fun merge(local: List<Note>, remote: List<Note>, base: List<Note>, now: Long): List<Note> {
    val common = base.associateBy { it.id }
    return (local + remote).groupBy { it.id }.values
        .map { versions -> versions.reduce { mine, other -> join(mine, other, common[mine.id]) } }
        .filter { it.text.isNotBlank() || it.modified > now - KEEP_DELETED_MS }
        .sortedBy { it.id }
}

val ByOrder = compareByDescending<Note> { it.order }.thenByDescending { it.id }

private const val ROOM_MS = 60_000L

/**
 * New (id, order) pairs once the note at [at] was moved there. [notes] are in the order they are shown.
 * The notes below only give way when there is no number left in between. Must match order.js in the Windows app.
 */
fun reorder(notes: List<Note>, at: Int, now: Long): List<Pair<Long, Long>> {
    val above = notes.getOrNull(at - 1)?.order
    val below = notes.getOrNull(at + 1)?.order
    var order = when {
        above == null -> maxOf(now, (below ?: 0) + 1)
        below == null -> above - ROOM_MS
        else -> minOf(above - 1, (above + below).floorDiv(2))
    }
    val changes = mutableListOf(notes[at].id to order)
    for (note in notes.drop(at + 1)) {
        if (note.order < order) break
        changes += note.id to --order
    }
    return changes
}

/**
 * One gzipped JSON row per note: [id, modified - id, flags, font, color, text], plus order - id and moved - id if it was moved,
 * plus the book and filed - id if it is in one. Any unzip tool opens it.
 */
fun encode(notes: List<Note>): ByteArray {
    val rows = JSONArray()
    for (n in notes) {
        val row = JSONArray().put(n.id).put(n.modified - n.id).put(n.flags).put(n.font).put(n.color).put(n.text)
        if (n.moved != 0L || n.filed != 0L) row.put(n.order - n.id).put(n.moved - n.id)
        if (n.filed != 0L) row.put(n.book).put(n.filed - n.id)
        rows.put(row)
    }
    val out = ByteArrayOutputStream()
    val gzip = object : GZIPOutputStream(out) {
        init { def.setLevel(Deflater.BEST_COMPRESSION) }
    }
    gzip.use { it.write(rows.toString().toByteArray()) }
    return out.toByteArray()
}

fun InputStream.readCapped(limit: Int = MAX_BYTES): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > limit) throw BadFile()
        out.write(buffer, 0, n)
    }
}

fun decode(bytes: ByteArray): List<Note> {
    if (bytes.isEmpty()) return emptyList()
    return try {
        val rows = JSONArray(GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readCapped() }.decodeToString())
        List(rows.length()) { i ->
            val row = rows.getJSONArray(i)
            val id = row.getLong(0)
            val flags = row.getInt(2)
            val moved = row.length() > 7
            val filed = row.length() > 9
            Note(
                id, id + row.getLong(1), row.getString(5), row.getInt(3), row.getInt(4),
                pinned = flags and 1 != 0, archived = flags and 2 != 0, justified = flags and 4 != 0, paged = flags and 8 != 0,
                order = if (moved) id + row.getLong(6) else id, moved = if (moved) id + row.getLong(7) else 0,
                book = if (filed) row.getString(8) else "", filed = if (filed) id + row.getLong(9) else 0,
            )
        }
    } catch (e: IOException) {
        throw BadFile(e)
    } catch (e: JSONException) {
        throw BadFile(e)
    } catch (e: StackOverflowError) { // absurdly nested JSON
        throw BadFile(e)
    }
}
