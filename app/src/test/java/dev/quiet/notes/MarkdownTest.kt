package dev.quiet.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    private fun reading(text: String) = markdown(text, Color.Black, Color.Blue).text

    /** What the editor shows with the caret at | in [text]. */
    private fun editing(text: String) =
        markdown(text.replace("|", ""), Color.Black, Color.Blue, caret = TextRange(text.indexOf('|'))).text.text

    /** Moves the caret from the first | to the second, and returns where it settles. */
    private fun move(text: String, to: Int): String {
        val plain = text.replace("|", "")
        val old = TextFieldValue(plain, TextRange(text.indexOf('|')))
        return smartEdit(old, old.copy(selection = TextRange(to))).let { plain.replaceRange(it.selection.start, it.selection.start, "|") }
    }

    /** Caret is written as | in both strings. */
    private fun edit(before: String, typed: String): String {
        val caret = before.indexOf('|')
        val old = TextFieldValue(before.replace("|", ""), TextRange(caret))
        val new = if (typed == "<") TextFieldValue(old.text.removeRange(caret - 1, caret), TextRange(caret - 1))
        else TextFieldValue(old.text.replaceRange(caret, caret, typed), TextRange(caret + typed.length))
        return smartEdit(old, new).let { it.text.replaceRange(it.selection.start, it.selection.start, "|") }
    }

    @Test fun `heading markers vanish as soon as there is a title`() {
        assertEquals("## ", editing("## |"))
        assertEquals("S", editing("## S|"))
        assertEquals("quote", editing("> quote|"))
    }

    @Test fun `other markers show only around the caret`() {
        assertEquals("a **b** c d", editing("a **b|** c *d*"))
        assertEquals("a b c d", editing("a **b** c| *d*"))
    }

    @Test fun `caret positions survive hidden markers both ways`() {
        val source = "x\n## Hi **b**\n- [ ] c\n> q"
        val styled = markdown(source, Color.Black, Color.Blue)
        val map = styled.offsetMapping
        for (shown in 0..styled.text.length) assertEquals(shown, map.originalToTransformed(map.transformedToOriginal(shown)))
        assertEquals("a tap before the title lands after its marker", source.indexOf("Hi"), map.transformedToOriginal(2))
        assertEquals(styled.text.length, map.originalToTransformed(source.length))
    }

    @Test fun `the caret never rests inside a hidden heading marker`() {
        assertEquals("x\n## |Hi", move("x|\n## Hi", 2))
        assertEquals("x|\n## Hi", move("x\n## |Hi", 4))
        assertEquals("## |Hi", move("## |Hi", 2))
        assertEquals("## |Hi", move("## H|i", 0))
    }

    @Test fun `typing before a heading in a note too long to style`() {
        val title = "# Title\n" + "a".repeat(15_000)
        assertEquals("x|$title", edit("|$title", "x"))
    }

    @Test fun `code blocks keep their # and quote signs`() {
        val code = "```\n# install\n> dir\n```"
        assertEquals("$code\nHi", reading("$code\n# Hi").text)
        assertEquals("```\n#| install", move("```\n# |install", 5))
        assertEquals("```\n#|install", edit("```\n# |install", "<"))
    }

    @Test fun `headings edit like plain lines`() {
        assertEquals("x\n|Hi", edit("x\n## |Hi", "<"))
        assertEquals("x\n\n## |Hi", edit("x\n## |Hi", "\n"))
        assertEquals("## Hi\n|", edit("## Hi|", "\n"))
        assertEquals("## H|", edit("## Hi|", "<"))
    }

    @Test fun `reading hides the markers`() {
        assertEquals("Hi\n• a\nbold and it and no and x", reading("## Hi\n- a\n**bold** and *it* and ~~no~~ and `x`").text)
        assertTrue(reading("- [x] c").text.startsWith("☑"))
    }

    @Test fun `styles land on the right text`() {
        val out = reading("a **b** *c*")
        assertEquals("b", out.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }.joinToString { out.text.substring(it.start, it.end) })
        assertEquals("c", out.spanStyles.filter { it.item.fontStyle == FontStyle.Italic }.joinToString { out.text.substring(it.start, it.end) })
    }

    @Test fun `ordinary punctuation is left alone`() {
        for (s in listOf("2 * 3 * 4", "snake_case_name", "#tag", "a - b", "**", "")) {
            assertTrue(s, reading(s).spanStyles.none { it.item.fontStyle != null || it.item.fontWeight != null })
        }
        assertEquals("2 * 3 * 4 snake_case_name #tag", reading("2 * 3 * 4 snake_case_name #tag").text)
    }

    @Test fun `enter continues lists`() {
        assertEquals("- a\n- |", edit("- a|", "\n"))
        assertEquals("  - [x] a\n  - [ ] |", edit("  - [x] a|", "\n"))
        assertEquals("9. a\n10. |b", edit("9. a|b", "\n"))
        assertEquals("plain\n|", edit("plain|", "\n"))
        assertEquals("|- a".replace("|", "\n|"), edit("|- a", "\n"))
    }

    @Test fun `enter on an empty item ends the list`() = assertEquals("- a\n|\nb", edit("- a\n- |\nb", "\n"))

    @Test fun `backspace after a marker removes the whole marker`() {
        assertEquals("x\n|a", edit("x\n- [ ] |a", "<"))
        assertEquals("- |", edit("- a|", "<"))
    }

    @Test fun `tapping a checkbox toggles only that one`() {
        val text = "- [ ] a\n- [x] b"
        assertEquals("- [x] a\n- [x] b", toggleTask(text, 1))
        assertEquals("- [ ] a\n- [ ] b", toggleTask(text, 9))
        assertEquals("right half of the box", "- [x] a\n- [x] b", toggleTask(text, 5))
        assertNull(toggleTask(text, 6))
    }

    @Test fun `the caret stays at its words when another device changes the text`() {
        fun after(old: String, new: String) = caretAfter(old.indexOf('|'), old.replace("|", ""), new.replace("|", "")).let { new.replace("|", "").run { take(it) + "|" + drop(it) } }
        for ((old, new) in listOf(
            "# Shop\n- [ ] eggs|" to "# Shop\n- [ ] tea\n- [ ] eggs|", // added above
            "# Shop\n- [ ] eggs|\n- [ ] ham" to "# Shop\n- [ ] eggs|\n- [x] ham", // ticked below
            "# Shop\n- [ ] tea\n- [ ] eg|gs" to "# Shop\n- [ ] eg|gs", // removed above
            "|" to "new|",
            "all of i|t" to "|",
        )) assertEquals(new, after(old, new))
        assertTrue("rewritten right here", caretAfter(6, "one two three", "one four") in 0..8)
    }
}
