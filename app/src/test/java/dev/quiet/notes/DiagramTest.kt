package dev.quiet.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiagramTest {
    private val sample = File("../windows/src/sample-diagram.json").readText().trim()
    private val other = """[{"id":"0","type":"ellipse"}]"""
    private val block = block(sample)
    private val otherBlock = block(other)
    private fun block(source: String) = "```excalidraw\n$source\n```"

    /** Caret is written as | and a diagram as ◆ in both strings; [change] gets the text and the caret. */
    private fun edit(before: String, change: (TextFieldValue) -> TextFieldValue): String {
        val old = TextFieldValue(before.replace("|", "").replace("◆", block), TextRange(before.substringBefore('|').replace("◆", block).length))
        val now = smartEdit(old, change(old))
        val (from, to) = now.selection.min to now.selection.max
        val marked = if (from == to) now.text.replaceRange(from, from, "|")
        else now.text.replaceRange(to, to, ")").replaceRange(from, from, "(")
        return marked.replace(block, "◆")
    }
    private fun type(before: String, typed: String) =
        edit(before) { it.copy(it.text.replaceRange(it.selection.start, it.selection.end, typed), TextRange(it.selection.start + typed.length)) }
    private fun backspace(before: String, times: Int = 1) =
        edit(before) { it.copy(it.text.removeRange(it.selection.start - times, it.selection.start), TextRange(it.selection.start - times)) }
    private fun move(before: String, to: (TextFieldValue) -> Int) = edit(before) { it.copy(selection = TextRange(to(it))) }

    @Test fun `diagrams made on Windows are found, damaged ones stay text`() {
        assertEquals(listOf(Diagram(2, 2 + block.length, sample)), findDiagrams("a\n$block\nb"))
        assertEquals("a\nb", withoutDiagrams("a\n$block\nb"))
        for (bad in listOf("[]", "[1]", """[{"id":"a"}]""", """[{"id":]""", "[null]", "[".repeat(50_000) + "]")) {
            assertEquals(emptyList<Diagram>(), findDiagrams("a\n${block(bad)}"))
        }
    }

    @Test fun `adding, replacing and removing leaves the rest of the note alone`() {
        fun put(text: String, old: Diagram?, caret: Int, source: String): String {
            val (changed, now) = putDiagram(text, old, caret, source)
            if (now != null) assertEquals("where it says it is", block(now.source), changed.substring(now.from, now.to))
            return changed
        }
        assertEquals("$block\n", put("", null, 0, sample))
        assertEquals("a\n$block\nb", put("ab", null, 1, sample))
        assertEquals("a\n$block\nb", put("a\n\nb", null, 2, sample))
        assertEquals("a", put("a", null, 1, ""))
        val two = "a\n$block\nb\n$block\nc"
        val (first, second) = findDiagrams(two)
        assertEquals("a\n$block\nb\n$otherBlock\nc", put(two, second, 0, other))
        assertEquals("a\nb\n$block\nc", put(two, first, 0, ""))
        assertEquals("a line to write on between two", "$block\n\n$otherBlock\n", put("$block\n", null, block.length + 1, other))
        assertEquals("also above one", "a\n$otherBlock\n\n$block\n", put("a\n$block\n", null, 1, other))
        assertEquals("another device put one above", "$otherBlock\n${block("[$other]".drop(1).dropLast(1).replace("ellipse", "diamond"))}\n", put("$otherBlock\n$block\n", Diagram(0, block.length, sample), 0, other.replace("ellipse", "diamond")))
        assertEquals("already gone", "$otherBlock\n", put("$otherBlock\n", Diagram(0, block.length, sample), 0, ""))
    }

    @Test fun `typing beside a diagram gets its own line`() {
        assertEquals("a\n◆\nx|", type("a\n◆|", "x"))
        assertEquals("x|\n◆\nb", type("|◆\nb", "x"))
        assertEquals("a\n◆\nx|b", type("a\n◆\n|b", "x"))
    }

    @Test fun `backspace selects a diagram first and deletes it second`() {
        assertEquals("a\n(◆)\nb", backspace("a\n◆\n|b"))
        assertEquals("a\n(◆)\n", backspace("a\n◆\n|"))
        assertEquals("a\n(◆)", backspace("a\n◆|"))
        assertEquals("a word at a time, reaching into the diagram", "a\n(◆)\nb", backspace("a\n◆\n|b", times = 9))
        val picked = TextFieldValue("a\n$block\nb", TextRange(2, 2 + block.length))
        assertEquals("a\n\nb", smartEdit(picked, TextFieldValue("a\n\nb", TextRange(2))).text)
        assertEquals("", smartEdit(picked, TextFieldValue("", TextRange(0))).text)
    }

    @Test fun `deleting one of two neighbours keeps the other`() {
        val two = "$block\n$otherBlock\n"
        val picked = TextFieldValue(two, TextRange(0, block.length + 1))
        assertEquals("$otherBlock\n", smartEdit(picked, TextFieldValue("$otherBlock\n", TextRange(0))).text)
    }

    @Test fun `the caret never rests on a picture's line`() {
        assertEquals("a|\n◆\nb", move("a\n◆\n|b") { it.selection.start - 1 })
        assertEquals("a\n◆\n|b", move("|a\n◆\nb") { 2 })
        assertEquals("◆\n|b", move("◆\n|b") { it.selection.start - 1 })
        assertEquals("a\n◆|", move("a|\n◆") { it.text.length })
    }

    @Test fun `a diagram shows as one tall character with nothing styled inside`() {
        val text = "# T\n${block(other.replace("0", "**b** `c`"))}\n**b**"
        val shown = markdown(text, Color.Black, Color.Blue, pictures = listOf(100.sp))
        assertEquals("T\n\u00A0\nb", shown.text.text)
        assertEquals(1, shown.text.paragraphStyles.count { it.item.lineHeight == 100.sp })
        val (from, to) = findDiagrams(text).single().let { it.from to it.to }
        assertEquals(listOf(from, to), listOf(2, 3).map(shown.offsetMapping::transformedToOriginal))
        assertEquals(listOf(2, 3, 3), listOf(from, from + 5, to).map(shown.offsetMapping::originalToTransformed))
    }

    @Test fun `a big diagram doesn't turn off the styles of a short note`() {
        val big = block("[" + List(1_000) { """{"id":"$it","type":"ellipse"}""" }.joinToString(",") + "]")
        assertEquals("\u00A0\nT", markdown("$big\n# T", Color.Black, Color.Blue).text.text)
        assertEquals("\u00A0\n# " + "a".repeat(15_000), markdown("$big\n# " + "a".repeat(15_000), Color.Black, Color.Blue).text.text)
    }

    @Test fun `there is nothing to change when no diagram was there and none was drawn`() = assertNull(putDiagram("a", null, 0, "").second)
}
