package dev.quiet.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em

private val HEADING = Regex("""(?m)^(#{1,3} +)\S.*$""")
private val QUOTE = Regex("""(?m)^(> ?)(\S.*)$""")
private val BULLET = Regex("""(?m)^[ \t]*([-*+]) (?!\[[ xX]\] )""")
private val TASK = Regex("""(?m)^[ \t]*([-*+] \[([ xX])\]) (.*)$""")
private val LINE_MARK = Regex("""^(?:#{1,3} +|> ?)(?=\S)""")
/** A block of code between ``` lines, where # and > are ordinary characters. */
val CODE = Regex("""(?ms)^```.*?(?:^```[^\n]*|\z)""")
private val LIST_PREFIX = Regex("""^[ \t]*(?:[-*+] \[[ xX]\] |[-*+] |\d{1,9}\. )""")

// ponytail: regexes, so formatting inside `code` still applies. Swap in a real parser if that ever matters.
private val INLINE = listOf(
    Regex("""(\*\*|__)(?=\S)(.+?)(?<=\S)\1""") to SpanStyle(fontWeight = FontWeight.Bold),
    Regex("""(?<![\w*_])([*_])(?=[^\s*_])([^*_\n]*[^\s*_])\1(?![\w*_])""") to SpanStyle(fontStyle = FontStyle.Italic),
    Regex("""(~~)(?=\S)(.+?)(?<=\S)\1""") to SpanStyle(textDecoration = TextDecoration.LineThrough),
    Regex("""(`)([^`\n]+)\1""") to SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.92.em),
)

// Same length as "- [ ]" so caret positions need no mapping. FE0E asks for the plain glyph, not the emoji.
private const val PAD = "\uFE0E\u200B\u200B\u200B"
private const val UNCHECKED = "☐$PAD"
private const val CHECKED = "☑$PAD"

private fun MatchResult.at(group: Int) = groups[group]!!.range

/** The hidden heading or quote marker at the start of [line], which begins at [lineStart]. */
private fun lineMark(text: String, lineStart: Int, line: String): String? =
    LINE_MARK.find(line)?.value?.takeIf { CODE.findAll(blankDiagrams(text)).none { lineStart in it.range } }

// ponytail: the whole note is laid out again on every key; past this it shows plain Markdown to keep typing quick.
private const val MAX_STYLED_CHARS = 15_000
fun isLong(text: String) = text.length - findDiagrams(text).sumOf { it.to - it.from } > MAX_STYLED_CHARS

/** What a diagram shows as in the text: a blank as tall as its picture, which the editor draws on top. */
private const val PICTURE = '\u00A0'

/** [text] with every diagram as so many [PICTURE]s: the same length, but nothing in them looks like Markdown. */
fun blankDiagrams(text: String) = findDiagrams(text)
    .fold(text) { rest, d -> rest.replaceRange(d.from, d.to, PICTURE.toString().repeat(d.to - d.from)) }

/**
 * Styles Markdown and hides its markers. The ones around the words the [caret] touches stay, dimmed, so they can be edited.
 * [pictures] are the line heights that make room for each diagram.
 */
fun markdown(
    text: String, ink: Color, accent: Color, dark: Boolean = false, caret: TextRange? = null, pictures: List<TextUnit> = emptyList(),
    plain: Boolean = isLong(text),
): TransformedText {
    val hidden = mutableListOf<IntRange>()
    val source = blankDiagrams(text)
    val styled = if (plain) AnnotatedString(source) else style(source, ink, accent, dark, caret, hidden)
    val shown = buildAnnotatedString {
        append(styled)
        findDiagrams(text).forEachIndexed { i, diagram ->
            hidden += diagram.from + 1 until diagram.to
            pictures.getOrNull(i)?.let { addStyle(ParagraphStyle(lineHeight = it), diagram.from, diagram.from + 1) }
        }
    }
    return if (hidden.isEmpty()) TransformedText(shown, OffsetMapping.Identity) else TransformedText(shown.without(hidden), HiddenMarkers(text.length, hidden))
}

/** Styles [source] without changing its length, and adds the markers to hide to [hidden]. */
private fun style(source: String, ink: Color, accent: Color, dark: Boolean, caret: TextRange?, hidden: MutableList<IntRange>): AnnotatedString {
    val tasks = TASK.findAll(source).toList()
    val bullets = BULLET.findAll(source).toList()
    val shown = StringBuilder(source)
    for (t in tasks) shown.replace(t.at(1).first, t.at(1).last + 1, if (t.groupValues[2] == " ") UNCHECKED else CHECKED)
    for (b in bullets) shown.setCharAt(b.at(1).first, '•')

    val code = CODE.findAll(source).map { it.range }.toList()
    fun outsideCode(match: MatchResult) = code.none { match.range.first in it }
    val faded = ink.copy(alpha = 0.6f)
    return buildAnnotatedString {
        append(shown.toString())
        fun style(range: IntRange, style: SpanStyle) = addStyle(style, range.first, range.last + 1)

        for (h in HEADING.findAll(source).filter(::outsideCode)) {
            val level = h.groupValues[1].trimEnd().length
            style(h.range, SpanStyle(fontWeight = FontWeight.Bold, fontSize = (1.75f - 0.25f * level).em))
            hidden += h.at(1)
        }
        for (q in QUOTE.findAll(source).filter(::outsideCode)) {
            style(q.at(2), SpanStyle(color = faded, fontStyle = FontStyle.Italic))
            hidden += q.at(1)
        }
        for (b in bullets) style(b.at(1), SpanStyle(color = accent, fontWeight = FontWeight.Bold))
        for (t in tasks) {
            style(t.at(1), SpanStyle(color = accent))
            if (t.groupValues[2] != " " && t.groupValues[3].isNotEmpty()) {
                style(t.at(3), SpanStyle(color = faded, textDecoration = TextDecoration.LineThrough))
            }
        }
        for (words in findInks(source)) {
            val color = Inks.first { it.name == words.name }
            style(words.start until words.end, SpanStyle(color = if (dark) color.dark else color.light))
            hidden += listOf(words.from until words.start, words.end until words.to)
        }
        for ((regex, look) in INLINE) for (m in regex.findAll(source)) {
            style(m.at(2), look)
            val markers = listOf(m.at(1), m.range.last + 1 - m.groupValues[1].length..m.range.last)
            if (caret != null && caret.min <= m.range.last + 1 && caret.max >= m.range.first) {
                for (marker in markers) style(marker, SpanStyle(color = ink.copy(alpha = 0.35f)))
            } else {
                hidden += markers
            }
        }
    }
}

/** Where each character went. A spot next to a hidden marker counts as just after it, inside the words it styles. */
private class HiddenMarkers(length: Int, hidden: List<IntRange>) : OffsetMapping {
    private val gone = BooleanArray(length).also { for (range in hidden) for (i in range) it[i] = true }
    private val shown = IntArray(length + 1).also { for (i in 0 until length) it[i + 1] = it[i] + if (gone[i]) 0 else 1 }
    private val original = IntArray(shown.last() + 1).also { for (i in shown.indices) it[shown[i]] = i }
    override fun originalToTransformed(offset: Int) = shown[offset]
    override fun transformedToOriginal(offset: Int) = original[offset]
}

private fun AnnotatedString.without(ranges: List<IntRange>) = buildAnnotatedString {
    var at = 0
    for (r in ranges.sortedBy { it.first }) {
        if (r.first > at) append(this@without.subSequence(at, r.first))
        at = maxOf(at, r.last + 1)
    }
    append(this@without.subSequence(at, this@without.length))
}

/**
 * Enter continues a list, Enter on an empty item ends it, Enter before a heading makes room above it,
 * and Backspace right after a marker removes the marker. Diagrams stay whole, and words keep their colors.
 */
fun smartEdit(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
    val guarded = guardDiagrams(old, new)
    if (isLong(old.text)) return skipHidden(old, editLine(old, guarded))
    val (from, to) = overInks(old, guarded)
    return skipHidden(from, mendInks(from, editLine(from, to)))
}

private fun editLine(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
    val caret = old.selection.start
    if (!old.selection.collapsed || old.text == new.text) return new
    val lineStart = old.text.lastIndexOf('\n', caret - 1) + 1
    val line = old.text.substring(lineStart).substringBefore('\n')
    val mark = lineMark(old.text, lineStart, line)
    val prefix = mark ?: LIST_PREFIX.find(old.text.substring(lineStart, caret))?.value ?: return new
    val atStart = caret == lineStart + prefix.length
    val withoutPrefix = TextFieldValue(old.text.removeRange(lineStart, lineStart + prefix.length), TextRange(lineStart))
    return when (new.text) {
        old.text.replaceRange(caret, caret, "\n") -> when {
            line == prefix -> withoutPrefix
            mark == null -> {
                val next = "\n" + nextPrefix(prefix)
                TextFieldValue(old.text.replaceRange(caret, caret, next), TextRange(caret + next.length))
            }
            atStart -> TextFieldValue(old.text.replaceRange(lineStart, lineStart, "\n"), TextRange(caret + 1))
            else -> new
        }
        old.text.removeRange(maxOf(caret - 1, 0), caret) -> if (atStart) withoutPrefix else new
        else -> new
    }
}

/** Keeps the caret off diagrams, and out of a hidden heading, quote or color marker, where typing would break it. */
fun skipHidden(old: TextFieldValue, new: TextFieldValue): TextFieldValue =
    skipMarker(old, skipDiagrams(old, new)).let { if (isLong(it.text)) it else skipInks(it) }

/** Another device changed the text from [old] to [new]. Where the [caret] belongs now, so typing goes on at the same place. */
fun caretAfter(caret: Int, old: String, new: String): Int {
    val start = old.commonPrefixWith(new).length
    val end = old.drop(start).commonSuffixWith(new.drop(start)).length
    return when {
        caret <= start && caret < old.length - end -> caret
        caret >= old.length - end -> caret + new.length - old.length
        else -> minOf(caret, new.length - end)
    }
}

private fun skipMarker(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
    val caret = new.selection.start
    if (!new.selection.collapsed || isLong(new.text)) return new
    val lineStart = new.text.lastIndexOf('\n', caret - 1) + 1
    val mark = lineMark(new.text, lineStart, new.text.substring(lineStart).substringBefore('\n')) ?: return new
    val textStart = lineStart + mark.length
    if (caret >= textStart) return new
    val steppedLeft = old.text == new.text && old.selection == TextRange(textStart) && caret == textStart - 1
    return new.copy(selection = TextRange(if (steppedLeft && lineStart > 0) lineStart - 1 else textStart))
}

private fun nextPrefix(prefix: String) = prefix
    .replace(Regex("""\d+""")) { (it.value.toInt() + 1).toString() }
    .replace(Regex("""\[[xX]\]"""), "[ ]")

/** Every checkbox as its position and label, for screen readers. */
fun tasks(text: String): List<Pair<Int, String>> = TASK.findAll(text).map { it.at(1).first to withoutInks(it.groupValues[3]) }.toList()

/** Flips the checkbox touching caret position [offset], or returns null if there is none. */
fun toggleTask(text: String, offset: Int): String? {
    val task = TASK.findAll(text).firstOrNull { offset in it.at(1).first..it.at(1).last + 1 } ?: return null
    val mark = task.at(2).first
    return text.replaceRange(mark, mark + 1, if (text[mark] == ' ') "x" else " ")
}
