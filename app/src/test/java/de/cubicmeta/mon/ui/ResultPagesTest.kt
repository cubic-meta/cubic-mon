package de.cubicmeta.mon.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The paging of the speed test results: five per page, the requested page kept in range. */
class ResultPagesTest {
    @Test
    fun `no results is one empty page without neighbours`() {
        val pages = ResultPages.of(3, 0)
        assertEquals(ResultPages(page = 0, first = 0, last = 0, count = 0), pages)
        assertFalse(pages.hasNewer)
        assertFalse(pages.hasOlder)
    }

    @Test
    fun `up to five results fit the first page`() {
        val pages = ResultPages.of(0, 5)
        assertEquals(ResultPages(0, 1, 5, 5), pages)
        assertFalse(pages.hasNewer)
        assertFalse(pages.hasOlder)
    }

    @Test
    fun `the pages cover the results five at a time`() {
        assertEquals(ResultPages(0, 1, 5, 12), ResultPages.of(0, 12))
        assertTrue(ResultPages.of(0, 12).hasOlder)
        assertEquals(ResultPages(1, 6, 10, 12), ResultPages.of(1, 12))
        val last = ResultPages.of(2, 12)
        assertEquals(ResultPages(2, 11, 12, 12), last)
        assertTrue(last.hasNewer)
        assertFalse(last.hasOlder)
    }

    @Test
    fun `a page beyond the end or below zero is brought into range`() {
        // Six results were cleared down to five while page 1 was showing.
        assertEquals(ResultPages(0, 1, 5, 5), ResultPages.of(1, 5))
        assertEquals(ResultPages(2, 11, 11, 11), ResultPages.of(9, 11))
        assertEquals(ResultPages(0, 1, 5, 11), ResultPages.of(-1, 11))
    }
}
