package dev.quiet.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same cases as ink.test.js in the Windows app, plus typing around the hidden markers. */
class InksTest {
    /** `[` and `]` mark the selection, a lone `|` the caret. */
    private fun field(marked: String): TextFieldValue {
        val from = marked.indexOfFirst { it in "[|" }
        val to = if ('|' in marked) from else marked.indexOf(']') - 1
        return TextFieldValue(marked.replace(Regex("[\\[\\]|]"), ""), TextRange(from, to))
    }
    private fun show(field: TextFieldValue) = field.selection.run {
        if (collapsed) field.text.replaceRange(min, min, "|") else field.text.replaceRange(max, max, "]").replaceRange(min, min, "[")
    }
    private fun paint(marked: String, ink: String? = null) = colorWords(field(marked), ink)?.let(::show)

    private fun type(marked: String, typed: String): String = typed.fold(field(marked)) { old, char ->
        val at = old.selection
        smartEdit(old, TextFieldValue(old.text.replaceRange(at.min, at.max, "$char"), TextRange(at.min + 1)))
    }.let(::show)
    private fun erase(marked: String, before: Int = 0, after: Int = 0): String {
        val old = field(marked)
        val (from, to) = old.selection.min - before to old.selection.max + after
        return show(smartEdit(old, TextFieldValue(old.text.removeRange(from, to), TextRange(from))))
    }
    private fun step(marked: String, by: Int): String = field(marked).let { show(smartEdit(it, it.copy(selection = TextRange(it.selection.start + by)))) }

    @Test fun `colors the selected words, or the word at the caret`() {
        assertEquals("buy {red:[red apples]} now", paint("buy [red apples ]now", "red"))
        assertEquals("buy {blue:apples|} now", paint("buy ap|ples now", "blue"))
        assertEquals("{blue:apples|}", paint("apples|", "blue"))
        assertEquals("{blue:apples|}", paint("|apples", "blue"))
        assertEquals("{blue:niño|}", paint("niñ|o", "blue"))
        assertNull(paint("a  |  b", "blue"))
        assertNull(paint("|", "blue"))
    }

    @Test fun `recolors, splits and clears what is already colored`() {
        assertEquals("{blue:apples|}", paint("{red:ap|ples}", "blue"))
        assertEquals("{red:one }{blue:[two]}{red: three}", paint("{red:one [two] three}", "blue"))
        assertEquals("{red:one }[two]", paint("{red:one [two]}"))
        assertEquals("{red:[one two]}", paint("[{red:one} two]", "red"))
        assertEquals("[one two three]", paint("[{red:one} two {blue:three}]"))
    }

    @Test fun `several lines keep their list, heading and code marks`() {
        assertEquals("# {red:[Title}\n- {red:to do}\n\n> {red:quote]}", paint("[# Title\n- to do\n\n> quote]", "red"))
        assertEquals("- [ ] {red:milk}", colorWords(TextFieldValue("- [ ] milk", TextRange(0, 10)), "red")!!.text)
        assertEquals("{red:[a}\n```\nb\n```\n{red:c]}", paint("[a\n```\nb\n```\nc]", "red"))
        assertNull(paint("```\nco|de\n```", "red"))
        assertEquals("one\n{red:two|}\nthree", paint("one\nt|wo\nthree", "red"))
    }

    @Test fun `tells the color at the caret`() {
        assertEquals("red", inkAt("a {red:b} c", 7))
        assertNull(inkAt("a {red:b} c", 1))
        assertNull(inkAt("`{red:b}`", 6))
    }

    @Test fun `colored words show without their markers`() {
        val shown = markdown("a {red:b} **{blue:c}**", Color.Black, Color.Gray).text
        assertEquals("a b c", shown.text)
        val colors = shown.spanStyles.filter { it.item.color.isSpecified() }.map { shown.text.substring(it.start, it.end) to it.item.color }
        assertEquals(listOf("b" to Inks[0].light, "c" to Inks[3].light), colors)
        for (plain in listOf("{nope:b} {red:}", "`{red:b}`", "```\n{red:b}\n```")) {
            assertEquals(plain.trim('`').trim(), markdown(plain, Color.Black, Color.Gray).text.text.trim('`').trim())
        }
        assertEquals("milk", tasks("- [ ] {red:milk}").single().second)
    }
    private fun Color.isSpecified() = this != Color.Unspecified

    @Test fun `letters join a colored word, anything else stays outside`() {
        assertEquals("buy {red:apples} and|", type("buy {red:apples}|", " and"))
        assertEquals("buy {red:apples} and|", type("buy {red:apples|}", " and"))
        assertEquals("{red:apples} x|", type("{red:apple}|", "s x"))
        assertEquals("{red:apples|}", type("{red:|pples}", "a").replace("a|pples", "apples|"))
        assertEquals("a !|{red:b}", type("a {red:|b}", "!"))
        assertEquals("a {red:x|} b", type("a {red:[word}] b", "x"))
    }

    @Test fun `erasing never leaves half a marker`() {
        assertEquals("a {red:b|} d", erase("a {red:bc}| d", before = 1))
        assertEquals("a | d", erase("a {red:b}| d", before = 1))
        assertEquals("a|{red:bc} d", erase("a {red:|bc} d", before = 1))
        assertEquals("a |{red:c} d", erase("a |{red:bc} d", after = 1).replace("{red:|c}", "|{red:c}"))
        assertEquals("a{red:|ef} gh", erase("a[b {red:cd]ef} gh").replace("|{red:ef}", "{red:|ef}"))
        assertEquals("ab {red:cd|}gh", erase("ab {red:cd[ef} ]gh"))
        assertEquals("ab | gh", erase("ab {red:[cdef}] gh"))
        assertEquals("ab |{red:cd} gh", erase("ab [x {red:]cd} gh").replace("{red:|cd}", "|{red:cd}"))
        assertEquals("|{red:Title}", erase("# {red:|Title}", before = 1).replace("{red:|T", "|{red:T"))
        assertEquals("{red:a}{blue:c|}", erase("{red:a}{blue:cb}|", before = 1))
        assertEquals("{red:a|}{blue:b}", erase("{red:ax}{blue:|b}", before = 1))
        assertEquals("|{red:b}", erase("|{red:b}").replace("{red:|b}", "|{red:b}"))
    }

    @Test fun `Enter splits the words and both halves keep the color`() {
        assertEquals("x {red:one tw}\n|{red:o} y", type("x {red:one tw|o} y", "\n"))
        assertEquals("- {red:one tw}\n- |{red:o} y", type("- {red:one tw|o} y", "\n"))
        assertEquals("- {red:one}\n- |", type("- {red:one}|", "\n"))
        assertEquals("# {red:one}\n|", type("# {red:one}|", "\n"))
        assertEquals("a \n|{red:b}", type("a {red:|b}", "\n"))
    }

    @Test fun `the caret never rests in a marker, and no step seems lost`() {
        assertEquals("a| {red:bc}", step("a {red:|bc}", -1))
        assertEquals("a {red:b|c}", step("a {red:bc}|", -1))
        assertEquals("a {red:b|c}", step("a |{red:bc}", 1))
        assertEquals("a {red:bc} |d", step("a {red:bc}| d", 1))
        assertEquals("a {red:|bc}", step("a {red:bc|}", -5))
        assertEquals("x|\n# {red:T}", step("x\n# {red:|T}", -1))
    }

    @Test fun `copying never takes half a marker`() {
        fun copy(marked: String) = copied(field(marked))
        assertEquals("cd", copy("a {red:[cd}] e"))
        assertEquals("d", copy("a {red:c[d]} e"))
        assertEquals("cd ef gh", copy("a {red:[cd} ef {blue:gh]}"))
        assertEquals("a {red:cd} e", copy("[a {red:cd} e]"))
        assertEquals("a } b", copy("[a } b]"))
    }

    @Test fun `a color goes around inline code, not into it`() {
        assertNull(paint("run `ma|ke` now", "red"))
        assertEquals("{red:[run]} `make` now", paint("[run `ma]ke` now", "red"))
        assertEquals("{red:[run `make` now]}", paint("[run `make` now]", "red"))
    }

    @Test fun `braces and other colors split a colored word`() {
        assertEquals("{red:ab}}|{red:cd}", type("{red:ab|cd}", "}"))
        assertEquals("{red:ab}{|{red:cd}", type("{red:ab|cd}", "{"))
        val old = field("{red:ab|cd}")
        assertEquals("{red:ab}{blue:x}|{red:cd}", show(smartEdit(old, TextFieldValue("{red:ab{blue:x}cd}", TextRange(15)))))
    }
}
