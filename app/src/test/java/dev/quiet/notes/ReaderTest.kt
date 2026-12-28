package dev.quiet.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderTest {
    private fun blocks(vararg heights: Int, leads: Set<Int> = emptySet()) = heights.indices.map { i ->
        val top = heights.take(i).sum().toFloat()
        Block(top, top + heights[i], i in leads)
    }

    @Test fun `pages fill up without splitting anything`() {
        assertEquals(listOf(0..2, 3..4), paginate(blocks(10, 10, 10, 10, 10), 30f))
        assertEquals("a diagram that doesn't fit moves on whole", listOf(0..1, 2..3), paginate(blocks(10, 10, 25, 5), 30f))
        assertEquals(listOf(0..0), paginate(blocks(10), 30f))
    }

    @Test fun `a heading stays with what follows it`() {
        assertEquals(listOf(0..1, 2..3), paginate(blocks(10, 10, 10, 10, leads = setOf(2)), 30f))
        assertEquals("unless that's all there is", listOf(0..1, 2..2), paginate(blocks(10, 10, 10, leads = setOf(0, 1)), 20f))
    }

    @Test fun `something taller than a page gets its own`() = assertEquals(listOf(0..0, 1..1, 2..2), paginate(blocks(10, 50, 10), 30f))
}
