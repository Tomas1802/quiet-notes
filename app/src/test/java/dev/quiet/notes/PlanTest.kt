package dev.quiet.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlanTest {
    private fun note(id: Long, text: String, pinned: Boolean = true) = Note(id, text = text, pinned = pinned)

    @Test fun `only the pinned plan notes are shared`() {
        val notes = listOf(
            note(1, "# Tasks\n- [ ] old list"), note(2, "## {red:tasks} \n- [ ] milk"), note(3, "Habits", pinned = false),
            note(4, "# Goals").copy(archived = true), note(5, "# Habits of birds"), note(6, "secret\n# Goals"), note(7, "\nGoals\nx"), note(8, ""),
        )
        assertEquals(mapOf("Tasks" to 1L, "Goals" to 7L), planNotes(notes).mapValues { it.value.id })
        assertEquals(2L, planNotes(notes.drop(1))["Tasks"]?.id)
    }

    @Test fun `one exact line is replaced`() {
        val text = "# Tasks\n- [ ] milk\n- [ ] milk\n- [ ] milk and eggs"
        assertEquals("# Tasks\n- [x] milk\n- [ ] milk\n- [ ] milk and eggs", replaceLine(text, null, "- [ ] milk", "- [x] milk"))
        assertNull(replaceLine(text, null, "- [ ] Milk", "- [x] Milk"))
        for (end in listOf("\n", "\r")) assertNull(replaceLine(text, null, "- [ ] milk", "- [x] milk$end- [ ] more"))
        assertNull("a note can't be deleted this way", replaceLine("Tasks", null, "Tasks", " "))
    }

    @Test fun `the same habit is ticked on the right day`() {
        val text = "# Habits\n- [ ] Read\n## Mon Jan 4\n- [ ] Read\n### Later\n- [ ] Walk\n## Tue Jan 5 \n- [ ] Read\n## My habits\n- [ ] Swim"
        assertEquals(text.replace("Mon Jan 4\n- [ ]", "Mon Jan 4\n- [x]"), replaceLine(text, "Mon Jan 4", "- [ ] Read", "- [x] Read"))
        assertEquals(text.replace("Tue Jan 5 \n- [ ]", "Tue Jan 5 \n- [x]"), replaceLine(text, "tue jan 5", "- [ ] Read", "- [x] Read"))
        assertEquals(text.replace("[ ] Walk", "[x] Walk"), replaceLine(text, "Mon Jan 4", "- [ ] Walk", "- [x] Walk"))
        assertEquals(text.replace("[ ] Swim", "[x] Swim"), replaceLine(text, "My habits", "- [ ] Swim", "- [x] Swim"))
        assertNull("not in that day", replaceLine(text, "Tue Jan 5", "- [ ] Walk", "- [x] Walk"))
        assertNull("no such day", replaceLine(text, "Wed Jan 6", "- [ ] Read", "- [x] Read"))
    }
}
