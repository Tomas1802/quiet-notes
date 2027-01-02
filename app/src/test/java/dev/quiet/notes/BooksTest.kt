package dev.quiet.notes

import java.io.File
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BooksTest {
    private val library = Library(File("src/main/assets/books.json").readText())

    private fun JSONArray.rows() = List(length()) { getJSONArray(it) }

    @Test fun `books are the same as in the Windows app`() {
        val cases = JSONArray(File("../shared/shelves.json").readText())
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val notes = case.getJSONArray("notes").rows().map {
                Note(it.getLong(0), book = it.getString(1), filed = it.getLong(2), text = it.getString(3), archived = it.optBoolean(4))
            }
            val expected = case.getJSONArray("books").rows().map { listOf(it.getString(0), it.getInt(1), it.getInt(2), it.getString(3)) }
            assertEquals(case.getString("name"), expected, library.books(notes).map { listOf(it.name, it.count, it.cover, it.mark) })
        }
    }

    @Test fun `covers only repeat once all were used`() {
        val books = library.books(List(40) { Note(it + 1L, text = "a", book = "Book $it", filed = it + 1L) })
        assertEquals(13, books.take(13).map { it.cover }.toSet().size)
        assertEquals(13, books.slice(13..25).map { it.cover }.toSet().size)
        assertTrue(books.all { it.mark in library.marks })
    }

    @Test fun `a name finds the book there is`() {
        val notes = listOf(Note(1, text = "a", book = "Diseño", filed = 1), Note(2, text = "b"), Note(3, text = "c", book = "Trips", filed = 3, archived = true))
        assertEquals("Diseño", library.named("  diseno ", notes)?.name)
        assertEquals("Notes", library.named("notes", notes)?.name)
        assertEquals("it only has archived notes", "Trips", library.named("trips", notes)?.name)
        assertEquals("が", library.named("が", listOf(Note(1, text = "a", book = "か", filed = 1)))?.name)
        assertEquals("My new book", library.named(" My   new\nbook ", notes)?.name)
        assertEquals(24, library.named("x".repeat(40), notes)?.name?.length)
        assertNull(library.named(" \n", notes))
    }

    @Test fun `long names take two lines`() {
        val names = listOf("Journal", "Money matters", "Gifts for Leo", "Bookkeepingdepartments")
        assertEquals(listOf(7, 7, 7, 12), names.map { Book(it, 1, 0, "star", 190).letters })
    }

    @Test fun `books fill one shelf after the other`() {
        assertEquals(listOf(emptyList<Int>()), shelve(emptyList(), 300, 100))
        assertEquals(listOf(listOf(0, 1), listOf(2, 3)), shelve(listOf(60, 60, 60, 60), 200, 70))
        assertEquals(listOf(listOf(0, 1, 2), listOf(3, 4)), shelve(List(5) { 60 }, 200, 0))
        assertEquals(listOf(emptyList(), listOf(0), listOf(1), listOf(2)), shelve(listOf(60, 300, 60), 200, 180))
    }
}
