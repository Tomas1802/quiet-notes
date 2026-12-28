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
) {
    val flags get() = (if (pinned) 1 else 0) + (if (archived) 2 else 0) + (if (justified) 4 else 0) + (if (paged) 8 else 0)
}

class BadFile(cause: Throwable? = null) : IOException("Not a notes backup", cause)

// ponytail: a device that stays offline longer than this can bring a deleted note back.
private const val KEEP_DELETED_MS = 90L * 24 * 60 * 60 * 1000

/** Far above any real set of notes; stops a wrongly picked video or a zip bomb from exhausting memory. */
private const val MAX_BYTES = 32 * 1024 * 1024

/** The newest version of each note wins; on a tie [local] does. */
fun merge(local: List<Note>, remote: List<Note>, now: Long): List<Note> =
    (remote + local).groupBy { it.id }.values
        .map { versions -> versions.reduce { a, b -> if (b.modified >= a.modified) b else a } }
        .filter { it.text.isNotBlank() || it.modified > now - KEEP_DELETED_MS }
        .sortedBy { it.id }

/** One gzipped JSON row per note: [id, modified - id, flags, font, color, text]. Any unzip tool opens it. */
fun encode(notes: List<Note>): ByteArray {
    val rows = JSONArray()
    for (n in notes) {
        rows.put(JSONArray().put(n.id).put(n.modified - n.id).put(n.flags).put(n.font).put(n.color).put(n.text))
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
            Note(
                id, id + row.getLong(1), row.getString(5), row.getInt(3), row.getInt(4),
                pinned = flags and 1 != 0, archived = flags and 2 != 0, justified = flags and 4 != 0, paged = flags and 8 != 0,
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
