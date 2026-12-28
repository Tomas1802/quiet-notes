package dev.quiet.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Colored words, written {red:some words} in a note's text: the braces span [from] until [to], the words [start] until [end].
 * The Windows app reads and writes the same (ink.js).
 */
data class Inked(val name: String, val from: Int, val start: Int, val end: Int, val to: Int)

private val INK = Regex("""\{(${Inks.joinToString("|") { it.name }}):([^{}\n]+)\}""")
/** What a color can't span: the end of a line, other colored words, and braces. */
private val INK_END = Regex("""\n|$INK|[{}]""")
private val INLINE_CODE = Regex("""`[^`\n]+`""")
/** What comes before a line's words: a heading, quote or list marker. */
private val LINE_START = Regex("""^(?:#{1,3} +|> ?|[ \t]*(?:[-*+] (?:\[[ xX]] )?|\d+[.)] ))""")
private val WORD = Regex("""[\p{L}\p{N}\p{M}'’-]""")
private val JOINS = Regex("""^[\p{L}\p{N}\p{M}'’]""")

private fun find(text: String) = INK.findAll(text).map {
    val words = it.groups[2]!!.range
    Inked(it.groupValues[1], it.range.first, words.first, words.last + 1, it.range.last + 1)
}.toList()

/** The colored words of a note. In code and diagrams, braces are ordinary characters. */
fun findInks(text: String): List<Inked> {
    val source = blankDiagrams(text)
    val inks = find(source)
    if (inks.isEmpty()) return inks
    val code = (CODE.findAll(source) + INLINE_CODE.findAll(source)).map { it.range }.toList()
    return inks.filter { ink -> code.none { ink.from in it } }
}

fun withoutInks(text: String) = INK.replace(text) { it.groupValues[2] }

/** The color of the words at [at], if any. */
fun inkAt(text: String, at: Int): String? = findInks(text).find { at in it.from..it.to }?.name

// ---- coloring ----

/** A visible character of a line, and where it was. */
private data class Letter(val at: Int, val char: Char, val ink: String?)

private fun read(line: String): List<Letter> {
    val inks = find(line)
    return line.indices.mapNotNull { at ->
        val ink = inks.find { at in it.from until it.to }
        if (ink != null && at !in ink.start until ink.end) null else Letter(at, line[at], ink?.name)
    }
}

/** The line's text again, and where each visible character ended up. */
private fun write(letters: List<Letter>): Pair<String, List<Int>> {
    val text = StringBuilder()
    val places = letters.mapIndexed { i, (_, char, ink) ->
        if (ink != null && ink != letters.getOrNull(i - 1)?.ink) text.append("{$ink:")
        text.append(char)
        val place = text.length - 1
        if (ink != null && ink != letters.getOrNull(i + 1)?.ink) text.append('}')
        place
    }
    return text.toString() to places
}

/** Which of a [line]'s [letters] to color: the selected ones without the spaces around them, or the word at the caret. */
private fun choose(line: String, letters: List<Letter>, from: Int, to: Int): List<Int> {
    val lineStart = LINE_START.find(line)?.value?.length ?: 0
    fun usable(i: Int) = letters.getOrNull(i)?.let { it.at >= lineStart && it.char !in "{}" } == true
    fun inWord(i: Int) = usable(i) && WORD.matches(letters[i].char.toString())
    val next = letters.indexOfFirst { it.at >= from }.let { if (it < 0) letters.size else it }
    val range = if (from == to) {
        val first = generateSequence(next) { it - 1 }.first { !inWord(it - 1) }
        first..generateSequence(next - 1) { it + 1 }.first { !inWord(it + 1) }
    } else next..letters.indexOfLast { it.at < to }
    // A color can go around inline code, but not inside it.
    val code = INLINE_CODE.findAll(line).map { it.range }.filter { code ->
        letters.getOrNull(range.first)?.let { it.at > code.first } != false || letters.getOrNull(range.last)?.let { it.at < code.last } != false
    }.toList()
    return range.filter { i -> usable(i) && code.none { letters[i].at in it } }.dropWhile { letters[it].char.isWhitespace() }.dropLastWhile { letters[it].char.isWhitespace() }
}

/** Gives the selected words, or the one at the caret, the color [ink], or none. Null if there is nothing to color there. */
fun colorWords(field: TextFieldValue, ink: String?): TextFieldValue? {
    val (from, to) = field.selection.min to field.selection.max
    val out = StringBuilder()
    var at = 0
    var code = false
    var colored: TextRange? = null
    field.text.split('\n').forEachIndexed { i, line ->
        val start = at
        at += line.length + 1
        if (i > 0) out.append('\n')
        val fence = line.startsWith("```")
        if (fence) code = !code
        val letters = if (fence || code || start > to || start + line.length < from) emptyList() else read(line)
        val chosen = choose(line, letters, maxOf(from - start, 0), minOf(to - start, line.length))
        if (chosen.isEmpty()) {
            out.append(line)
            return@forEachIndexed
        }
        val picked = chosen.toSet()
        val (written, places) = write(letters.mapIndexed { n, letter -> if (n in picked) letter.copy(ink = ink) else letter })
        colored = TextRange(colored?.start ?: (out.length + places[chosen.first()]), out.length + places[chosen.last()] + 1)
        out.append(written)
    }
    return colored?.let { TextFieldValue(out.toString(), if (field.selection.collapsed) TextRange(it.end) else it) }
}

// ---- editing around the hidden markers ----

/** [caret] on the far side of any marker right before it (left) or after it (right): the same spot on screen. */
private tailrec fun left(inks: List<Inked>, caret: Int): Int {
    val ink = inks.find { it.start == caret || it.to == caret } ?: return caret
    return left(inks, if (ink.start == caret) ink.from else ink.end)
}
private tailrec fun right(inks: List<Inked>, caret: Int): Int {
    val ink = inks.find { it.from == caret || it.end == caret } ?: return caret
    return right(inks, if (ink.from == caret) ink.start else ink.to)
}

/**
 * Makes an edit or a step of the caret do what it looks like on screen, where the color markers don't show. Letters typed at
 * the edge of a colored word join it, anything else stays outside. Returns the edit as it should have been, before and after.
 */
fun overInks(old: TextFieldValue, new: TextFieldValue): Pair<TextFieldValue, TextFieldValue> {
    val same = old to new
    val inks = findInks(old.text)
    if (inks.isEmpty()) return same
    val caret = old.selection.start
    fun from(at: Int, change: (Int) -> TextFieldValue) = if (at == caret) same else old.copy(selection = TextRange(at)) to change(at)

    if (new.text == old.text) {
        if (!old.selection.collapsed || !new.selection.collapsed) return same
        return when (new.selection.start) {
            caret - 1 -> from(left(inks, caret)) { new.copy(selection = TextRange(maxOf(it - 1, 0))) }
            // From the end of a word, one further is a tap on that same spot.
            caret + 1 -> if (inks.any { it.end == caret }) same
            else from(right(inks, caret)) { new.copy(selection = TextRange(minOf(it + 1, old.text.length))) }
            else -> same
        }
    }
    val (start, end, insert) = editBetween(old, new)
    fun put(first: Int, last: Int) = TextFieldValue(old.text.replaceRange(first, last, insert), TextRange(first + insert.length))
    if (!old.selection.collapsed) {
        // A whole word selected by touch ends after its marker, but what replaces it keeps the color.
        val ink = inks.find { end == it.to && start >= it.start } ?: return same
        return old.copy(selection = TextRange(start, ink.end)) to put(start, ink.end)
    }
    if (start == end) {
        val ink = inks.find { start == it.from || start == it.start || start == it.end || start == it.to } ?: return same
        val joins = JOINS.containsMatchIn(insert)
        val at = if (start <= ink.start) (if (joins) ink.start else ink.from) else (if (joins) ink.end else ink.to)
        return if (at == start) same else old.copy(selection = TextRange(at)) to put(at, at)
    }
    if (insert.isNotEmpty() || end - start != 1) return same
    return if (end == caret) from(left(inks, caret)) { if (it == 0) old else put(old.text.offsetByCodePoints(it, -1), it) }
    else from(right(inks, caret)) { if (it == old.text.length) old else put(it, old.text.offsetByCodePoints(it, 1)) }
}

/** Mends colors that an edit cut through: what's left of the words keeps its color, piece by piece. */
fun mendInks(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
    if (new.text == old.text) return new
    val inks = findInks(old.text)
    if (inks.isEmpty()) return new
    val (start, end, insert) = editBetween(old, new)
    /** Where [at] is after the edit; text inserted right there comes after it if [side] is negative. */
    fun moved(at: Int, side: Int) = when {
        at < start || (at == start && (end > start || side < 0)) -> at
        at >= end -> at + insert.length - (end - start)
        else -> if (side < 0) start else start + insert.length
    }
    fun kept(from: Int, to: Int) = moved(to, -1) - moved(from, 1) == to - from && new.text.startsWith(old.text.substring(from, to), moved(from, 1))

    val mends = inks.flatMap { ink ->
        val (opened, closed) = kept(ink.from, ink.start) to kept(ink.end, ink.to)
        if (!opened && !closed) return@flatMap emptyList()
        val start = moved(ink.start, if (opened) -1 else 1)
        val words = new.text.substring(start, maxOf(start, moved(ink.end, if (closed) 1 else -1)))
        val ends = INK_END.findAll(words).toList()
        (0..ends.size).flatMap { i ->
            val before = ends.getOrNull(i - 1)
            val from = before?.range?.last?.plus(1) ?: 0
            val to = ends.getOrNull(i)?.range?.first ?: words.length
            val mark = if (before?.value == "\n") LINE_START.find(words.substring(from, to))?.value?.length ?: 0 else 0
            val (first, last) = start + from + mark to start + to
            val (open, close) = (i == 0 && opened) to (i == ends.size && closed)
            if (first == last) listOfNotNull(
                if (open) Triple(first - (ink.start - ink.from), first, "") else null,
                if (close) Triple(last, last + 1, "") else null,
            ) else listOfNotNull(
                if (open) null else Triple(first, first, "{${ink.name}:"),
                if (close) null else Triple(last, last, "}"),
            )
        }
    }
    return mends.asReversed().fold(new) { field, (from, to, mark) ->
        val caret = field.selection.start
        TextFieldValue(
            field.text.replaceRange(from, to, mark),
            TextRange(if (caret <= from) caret else maxOf(from, caret - (to - from)) + mark.length),
        )
    }
}

/** The selected text to copy. Of a color that reaches beyond the selection, only the words. */
fun copied(field: TextFieldValue): String {
    val (from, to) = field.selection.min to field.selection.max
    val cut = if (isLong(field.text)) emptyList() else findInks(field.text).filter { it.from < from || it.to > to }
    val markers = cut.flatMap { listOf(it.from until it.start, it.end until it.to) }
    return (from until to).filter { at -> markers.none { at in it } }.joinToString("") { field.text[it].toString() }
}

/** Keeps the caret out of a hidden color marker. */
fun skipInks(new: TextFieldValue): TextFieldValue {
    if (!new.selection.collapsed) return new
    val ink = findInks(new.text).find { new.selection.start in it.from + 1 until it.start } ?: return new
    return new.copy(selection = TextRange(ink.start))
}
