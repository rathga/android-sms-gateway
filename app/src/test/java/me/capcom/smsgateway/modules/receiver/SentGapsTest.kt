package me.capcom.smsgateway.modules.receiver

import org.junit.Assert.assertEquals
import org.junit.Test

class SentGapsTest {
    @Test
    fun `id passed by the mark without being read becomes a gap`() {
        // Row 11 is still in the outbox, so only 12 is readable.
        val gaps = sentGaps(mark = 10, gaps = emptySet(), read = setOf(12L), top = 12)

        assertEquals(setOf(11L), gaps)
    }

    @Test
    fun `gap read in a later scan is dropped`() {
        // Row 11 has reached the sent box, and 13 arrived after it.
        val gaps = sentGaps(mark = 12, gaps = setOf(11L), read = setOf(11L, 13L), top = 13)

        assertEquals(emptySet<Long>(), gaps)
    }

    @Test
    fun `gap not read again is kept`() {
        val gaps = sentGaps(mark = 12, gaps = setOf(11L), read = setOf(13L), top = 13)

        assertEquals(setOf(11L), gaps)
    }

    @Test
    fun `no gap when every id up to the top is read`() {
        val gaps = sentGaps(mark = 10, gaps = emptySet(), read = setOf(11L, 12L), top = 12)

        assertEquals(emptySet<Long>(), gaps)
    }

    @Test
    fun `gap further than the window below the top is dropped`() {
        val gaps = sentGaps(
            mark = 1_000,
            gaps = setOf(5L, 999L),
            read = setOf(1_005L),
            top = 1_005,
        )

        assertEquals(setOf(999L, 1_001L, 1_002L, 1_003L, 1_004L), gaps)
    }

    @Test
    fun `jump far above the mark keeps only ids within the window`() {
        val gaps = sentGaps(mark = 0, gaps = emptySet(), read = setOf(5_000L), top = 5_000)

        assertEquals((4_001L..4_999L).toSet(), gaps)
    }
}
