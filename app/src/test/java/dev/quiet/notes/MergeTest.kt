package dev.quiet.notes

import java.io.File
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same cases as in merge.rs. */
class MergeTest {
    private fun note(modified: Long, text: String) = Note(1, modified, text)

    @Test fun `joins the same way as the Windows app`() {
        val cases = JSONArray(File("../shared/merges.json").readText())
        assertTrue(cases.length() > 20)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            assertEquals(case.getString("name"), case.getString("joined"), joinTexts(case.getString("base"), case.getString("new"), case.getString("old")))
        }
    }

    @Test fun `both sides reach the same note`() {
        val base = note(10, "- [ ] a\n- [ ] b")
        val phone = note(20, "- [x] a\n- [ ] b").copy(color = 4)
        val pc = note(30, "- [ ] a\n- [x] b").copy(pinned = true, color = 5, order = 9, moved = 25)
        val both = pc.copy(modified = 31, text = "- [x] a\n- [x] b")
        assertEquals(both, join(phone, pc, base))
        assertEquals(both, join(pc, phone, base))
        assertEquals(both, join(phone, both, phone)) // and then only one side has something new
        assertEquals(both, join(pc, both, pc))
        assertEquals(pc, join(phone, pc, null))
        for (tie in listOf(note(30, "- [ ] a\n- [x] c"), pc.copy(color = 9), pc.copy(order = 7))) for (common in listOf(null, base, pc)) {
            assertEquals(join(tie, pc, common), join(pc, tie, common))
        }
    }

    @Test fun `a book stays when another device does not know about it`() {
        val filed = note(20, "a").copy(book = "Work", filed = 20)
        val typed = note(30, "a b") // by an older version of the app
        val both = typed.copy(book = "Work", filed = 20)
        for (base in listOf(null, note(10, "a"), filed)) {
            assertEquals(both, join(filed, typed, base))
            assertEquals(both, join(typed, filed, base))
        }
        assertEquals("Ideas", join(both, note(25, "a").copy(book = "Ideas", filed = 25), null).book)
        val tie = filed.copy(book = "Zoo")
        assertEquals(join(filed, tie, null), join(tie, filed, null))
    }

    @Test fun `a change of look does not undo a tick`() =
        assertEquals(note(31, "- [x] a").copy(pinned = true), join(note(20, "- [x] a"), note(30, "- [ ] a").copy(pinned = true), note(10, "- [ ] a")))

    @Test fun `very long texts fall back to the newest`() {
        fun long(mark: String) = List(1500) { "$mark$it" }.joinToString("\n")
        assertEquals(long("b"), joinTexts(long("a"), long("b"), long("c")))
    }
}
