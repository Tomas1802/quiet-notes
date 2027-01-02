package dev.quiet.notes

/** Two texts with more lines than this between them (times each other) aren't compared: the newest wins. */
private const val MAX_CELLS = 1_000_000L

/**
 * One note out of two versions of it. Must match merge.rs in the Windows app; both are tested with shared/merges.json.
 *
 * [base] is the last version both sides had. If both changed since, each keeps what it changed, and the newest wins only
 * where they changed the same thing. Without a [base], or if one side didn't change, the newest version wins. A note's
 * place goes by its own time, and so does its book, which an app without books leaves out. On a tie the content decides, so that both devices end up with the same note.
 */
fun join(mine: Note, other: Note, base: Note?): Note {
    val (new, old) = if (ByAge.compare(mine, other) >= 0) mine to other else other to mine
    val place = if (ByPlace.compare(mine, other) >= 0) mine else other
    val joined = if (base != null && old.modified > base.modified) joinChanges(base, new, old) else new
    val shelf = if (ByBook.compare(mine, other) >= 0) mine else other
    return joined.copy(order = place.order, moved = place.moved, book = shelf.book, filed = shelf.filed)
}

private val ByAge = compareBy<Note>({ it.modified }, { it.text }, { it.font }, { it.color }, { it.pinned }, { it.archived }, { it.justified }, { it.paged })
private val ByPlace = compareBy<Note>({ it.moved }, { it.order })
private val ByBook = compareBy<Note>({ it.filed }, { it.book })

private fun joinChanges(base: Note, new: Note, old: Note): Note {
    fun <T> pick(part: (Note) -> T) = part(if (part(new) == part(base)) old else new)
    val joined = new.copy(
        text = joinTexts(base.text, new.text, old.text),
        font = pick { it.font }, color = pick { it.color }, pinned = pick { it.pinned }, archived = pick { it.archived },
        justified = pick { it.justified }, paged = pick { it.paged },
    )
    // Something both sides still have to hear about must count as newer than either.
    return if (joined == new) joined else joined.copy(modified = new.modified + 1)
}

fun joinTexts(base: String, new: String, old: String): String = when {
    // A deleted note only stays deleted if that was the last thing to happen.
    new.isBlank() || old.isBlank() || old == base || old == new -> new
    new == base -> old
    else -> joinLines(base, new, old)?.takeIf { it.isNotBlank() } ?: new
}

private fun joinLines(baseText: String, newText: String, oldText: String): String? {
    val base = units(baseText)
    val new = units(newText)
    val old = units(oldText)
    val inNew = align(base, new) ?: return null
    val inOld = align(base, old) ?: return null
    val joined = mutableListOf<String>()
    var fromNew = 0
    var fromOld = 0
    for (at in 0..base.size) {
        val addedNew = new.subList(fromNew, endOfAdded(inNew, at, fromNew, new.size))
        val addedOld = old.subList(fromOld, endOfAdded(inOld, at, fromOld, old.size))
        joined += joinAdded(addedNew, addedOld) ?: return null
        fromNew += addedNew.size
        fromOld += addedOld.size
        val was = base.getOrNull(at) ?: break
        val lineNew = inNew[at]
        val lineOld = inOld[at]
        if (lineNew != null) {
            fromNew = lineNew + 1
            when {
                new[lineNew] != was -> joined += new[lineNew]
                lineOld != null -> joined += old[lineOld]
                // else the other side removed it
            }
        }
        if (lineOld != null) fromOld = lineOld + 1
    }
    return joined.joinToString("\n")
}

/** What both sides added at the same place. A line that both added comes once, ticked if it is on either side. */
private fun joinAdded(new: List<String>, old: List<String>): List<String>? {
    val plainNew = new.map(::unticked)
    val plainOld = old.map(::unticked)
    val both = (align(plainNew, plainOld) ?: return null).mapIndexedNotNull { i, j -> if (j != null && plainNew[i] == plainOld[j]) i to j else null }
    val joined = mutableListOf<String>()
    var fromNew = 0
    var fromOld = 0
    for ((i, j) in both + (new.size to old.size)) {
        joined += old.subList(fromOld, j)
        joined += new.subList(fromNew, i)
        if (i < new.size) joined += if (old[j] == plainOld[j]) new[i] else old[j]
        fromNew = i + 1
        fromOld = j + 1
    }
    return joined
}

/** Where the lines end that stand before line [at] of the base and weren't in it. They follow the last line that was. */
private fun endOfAdded(places: List<Int?>, at: Int, from: Int, size: Int): Int =
    if (at > 0 && places[at - 1] == null) from else (at until places.size).firstNotNullOfOrNull { places[it] } ?: size

/** The lines of a text. A block between ``` lines, such as a diagram, counts as one, so it never gets torn apart. */
private fun units(text: String): List<String> {
    val units = mutableListOf<String>()
    val block = mutableListOf<String>()
    for (line in text.split('\n')) {
        val fence = line.startsWith("```")
        val open = block.isNotEmpty()
        when {
            open && fence -> { units += (block + line).joinToString("\n"); block.clear() }
            open || fence -> block += line
            else -> units += line
        }
    }
    if (block.isNotEmpty()) units += block.joinToString("\n")
    return units
}

/** Where each line of [base] is in [side], maybe changed a little, or null if it's gone. */
private fun align(base: List<String>, side: List<String>): List<Int?>? {
    val head = base.zip(side).takeWhile { (a, b) -> a == b }.size
    val tail = base.drop(head).asReversed().zip(side.drop(head).asReversed()).takeWhile { (a, b) -> a == b }.size
    val a = base.subList(head, base.size - tail)
    val b = side.subList(head, side.size - tail)
    if (a.size.toLong() * b.size > MAX_CELLS) return null
    val wordsA = a.map(::words)
    val wordsB = b.map(::words)
    // A heading counts for more, so that the lines below it stay below it.
    fun likeness(i: Int, j: Int) = if (a[i] == b[j]) (if (a[i].startsWith("#")) 9 else 3) else if (alike(wordsA[i], wordsB[j])) 1 else 0
    // The best total likeness of everything from line i of the base and line j of the side on.
    val best = Array(a.size + 1) { IntArray(b.size + 1) }
    for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
        val points = likeness(i, j)
        best[i][j] = maxOf(if (points > 0) points + best[i + 1][j + 1] else 0, best[i + 1][j], best[i][j + 1])
    }
    var j = 0
    val middle = a.indices.map { i ->
        while (j < b.size && best[i][j] > 0 && best[i][j] == best[i][j + 1]) j++
        val points = if (j < b.size) likeness(i, j) else 0
        if (points > 0 && best[i][j] == points + best[i + 1][j + 1]) head + j++ else null
    }
    return List(head) { it } + middle + List(tail) { side.size - tail + it }
}

private val MARKER = Regex("""^[ \t]*(?:[-*+] (?:\[[ xX]] )?)?""")

/** A line without its list marker and checkbox. */
private fun words(line: String) = line.substring(MARKER.find(line)?.value?.length ?: 0)

private fun unticked(line: String) = words(line).let { line.removeSuffix(it).replace('x', ' ').replace('X', ' ') + it }

/** Whether one may be an edit of the other: it goes on where the other stops, or half of the longer one is the same. */
private fun alike(a: String, b: String): Boolean {
    val short = minOf(a.length, b.length)
    var start = 0
    while (start < short && a[start] == b[start]) start++
    var end = 0
    while (end < short - start && a[a.length - 1 - end] == b[b.length - 1 - end]) end++
    return short > 0 && (start == short || (start + end) * 2 >= maxOf(a.length, b.length))
}
