package dev.quiet.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemesTest {
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun check(what: String, a: Color, b: Color, least: Float) =
        assertTrue("$what is ${contrast(a, b)}, needs $least", contrast(a, b) >= least)

    @Test fun `every theme is readable`() {
        for (t in NoteThemes) {
            for ((on, back) in listOf("background" to t.background, "paper" to t.paper)) {
                check("${t.name} ink on $on", t.ink, back, 7f)
                check("${t.name} soft on $on", t.soft, back, 4.5f)
                check("${t.name} accent on $on", t.accent, back, 4.5f)
            }
            for (c in NoteColors) {
                val paper = (if (t.dark) c.dark else c.light) ?: t.paper
                check("${t.name} ink on ${c.name}", t.ink, paper, 7f)
                check("${t.name} accent on ${c.name}", t.accent, paper, 3f)
                for (ink in Inks) check("${ink.name} words on ${c.name} in ${t.name}", if (t.dark) ink.dark else ink.light, paper, 4.49f)
            }
        }
    }

    @Test fun `word colors are the same as on Windows`() {
        val look = File("../windows/src/look.js").readText().substringAfter("export const inks = [").substringBefore("]")
        val theirs = Regex("""name: '(\w+)', light: '#(\w+)', dark: '#(\w+)'""").findAll(look).map { it.groupValues.drop(1) }.toList()
        fun hex(color: Color) = "%06X".format(color.toArgb() and 0xFFFFFF)
        assertEquals(theirs, Inks.map { listOf(it.name, hex(it.light), hex(it.dark)) })
    }

    @Test fun `theme names are unique because the choice is stored by name`() =
        assertEquals(NoteThemes.size, NoteThemes.map { it.name }.toSet().size)

    @Test fun `the picker offers every font once`() = assertEquals(NoteFonts.indices.toList(), FontOrder.sorted())
}
