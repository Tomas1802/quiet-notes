package dev.quiet.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONException

/**
 * A diagram's place in a note's text, where it is one line of Excalidraw JSON between ``` fences.
 * The Windows app reads and writes the same (diagram.js).
 */
data class Diagram(val from: Int, val to: Int, val source: String)

private val FENCE = Regex("""(?dm)^```excalidraw\n(\[.*])\n```$""")

/** Every readable diagram in [text]. Damaged ones stay plain text. */
fun findDiagrams(text: String): List<Diagram> = FENCE.findAll(text)
    .map { Diagram(it.range.first, it.range.last + 1, it.groupValues[1]) }
    .filter { diagram -> readable.getOrPut(diagram.source) { isReadable(diagram.source) } }
    .toList()

/** Checking takes a while and the editor asks on every key, so the latest answers are kept. */
private val readable = object : LinkedHashMap<String, Boolean>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: Map.Entry<String, Boolean>) = size > 50
}

private fun isReadable(source: String): Boolean = try {
    val elements = JSONArray(source)
    elements.length() > 0 && (0 until elements.length()).all { i ->
        elements.optJSONObject(i)?.let { it.optString("type").isNotEmpty() && it.optString("id").isNotEmpty() } == true
    }
} catch (e: JSONException) {
    false
} catch (e: StackOverflowError) { // absurdly nested JSON
    false
}

/** The note without its diagrams. */
fun withoutDiagrams(text: String): String = findDiagrams(text)
    .foldRight(text) { diagram, rest -> rest.removeRange(diagram.from, minOf(diagram.to + 1, rest.length)) }

/**
 * Turns the diagram [old] into [source], or removes it if [source] is empty. If [old] isn't in the note, [source] is added
 * at [caret]. Returns the new text, and the diagram as it is now.
 */
fun putDiagram(text: String, old: Diagram?, caret: Int, source: String): Pair<String, Diagram?> {
    val all = findDiagrams(text)
    // The place only tells identical twins apart: another device may have added or removed text meanwhile.
    val found = old?.let { all.filter { it.source == old.source }.minByOrNull { abs(it.from - old.from) } }
    if (source.isEmpty()) return (if (found == null) text else text.removeRange(found.from, minOf(found.to + 1, text.length))) to null
    val block = "```excalidraw\n$source\n```"
    fun at(start: Int) = Diagram(start, start + block.length, source)
    if (found != null) return text.replaceRange(found.from, found.to, block) to at(found.from)

    val place = all.find { it.from < caret && caret < it.to }?.to ?: caret
    // Between two diagrams, an empty line leaves room to write.
    val before = if (all.any { it.to == place - 1 }) "\n" else if (place > 0 && text[place - 1] != '\n') "\n" else ""
    val after = when {
        all.any { it.from == place } -> "\n\n"
        text.getOrNull(place) != '\n' || all.any { it.from == place + 1 } -> "\n"
        else -> ""
    }
    return text.replaceRange(place, place, before + block + after) to at(place + before.length)
}

/** The edit replaced [start] until [end] of the old text with [insert]. */
data class Edit(val start: Int, val end: Int, val insert: String)

fun editBetween(old: TextFieldValue, new: TextFieldValue): Edit {
    // The selection settles it when repeated letters leave a doubt.
    val start = minOf(old.text.commonPrefixWith(new.text).length, old.selection.min, new.selection.min)
    val tail = minOf(old.text.commonSuffixWith(new.text).length, old.text.length - maxOf(start, old.selection.max), new.text.length - start)
    return Edit(start, old.text.length - tail, new.text.substring(start, new.text.length - tail))
}

/**
 * Keeps an edit from breaking a diagram. Typing beside one gets a line of its own; Backspace below one, or anything that
 * would cut into it, selects it, so the next Backspace deletes it.
 */
fun guardDiagrams(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
    val diagrams = findDiagrams(old.text)
    if (diagrams.isEmpty() || new.text == old.text) return new
    fun select(diagram: Diagram) = TextFieldValue(old.text, TextRange(diagram.from, diagram.to))

    val (start, end) = editBetween(old, new)
    val growth = new.text.length - old.text.length
    val erasing = old.selection.collapsed && end + growth == start

    val gaps = mutableListOf<Int>() // where the new text lacks a line break
    for (diagram in diagrams) when {
        end <= diagram.from -> (diagram.from + growth).let { if (it > 0 && new.text[it - 1] != '\n') gaps += it }
        start >= diagram.to -> if ((new.text.getOrNull(diagram.to) ?: '\n') != '\n') {
            if (erasing) return select(diagram) else gaps += diagram.to
        }
        start > diagram.from || end < diagram.to -> return select(diagram)
    }
    // Also when the line below is empty, where erasing the line break would do no harm.
    if (erasing) diagrams.find { it.to == start && it.to + 1 == end }?.let { return select(it) }
    return gaps.foldRight(new) { gap, field ->
        // Typed below a diagram, the caret moves down with the text; typed above one, it stays.
        val caret = if (gap < field.selection.start) field.selection.start + 1 else field.selection.start
        TextFieldValue(field.text.replaceRange(gap, gap, "\n"), TextRange(caret))
    }
}

/** Keeps the caret off a diagram's line, where it would be as tall as the picture. */
fun skipDiagrams(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
    if (!new.selection.collapsed) return new
    val diagrams = findDiagrams(new.text)
    fun under(caret: Int) = diagrams.find { caret in it.from..it.to }
    val start = new.selection.start
    if (under(start) == null) return new
    if (old.text == new.text && old.selection.start > start) {
        var caret = start
        while (caret >= 0) caret = (under(caret) ?: return new.copy(selection = TextRange(caret))).from - 1
    }
    var caret = start
    while (true) {
        val diagram = under(caret) ?: break
        caret = minOf(diagram.to + 1, new.text.length)
        if (diagram.to == new.text.length) break // nothing below it: typing there starts a new line
    }
    return new.copy(selection = TextRange(caret))
}
