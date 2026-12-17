package com.espitman.sdm.domain

import org.junit.Assert.*
import org.junit.Test

class DuplicateSkipPlanTest {
    private val a = "https://example.org/a"
    private val b = "https://example.org/b?token=123"
    private val history = mapOf(a to listOf(HistoryMatch("old", DownloadState.PAUSED)))

    @Test fun previewKeepsOneNewLinkAndAllErrorsInInputOrder() {
        val lines = listOf("invalid", a, "[new]($b)", "[old]($a)", b, "also invalid")
        val plan = duplicateSkipPlan(classifyDownloadLinks(lines), history)!!
        assertEquals(listOf(0, 2, 5), plan.keep)
        assertEquals(3, plan.skipped)
        assertEquals(1, plan.remaining)
        assertEquals(2, plan.invalid)
    }

    @Test fun allDuplicatesMayLeaveAnEmptyDraft() {
        val plan = duplicateSkipPlan(classifyDownloadLinks(listOf(a, a)), history)!!
        assertTrue(plan.keep.isEmpty())
        assertEquals(2, plan.skipped)
    }

    @Test fun onlyExactDuplicatesAreRemoved() {
        assertNull(duplicateSkipPlan(classifyDownloadLinks(listOf(b, b+"4")), history))
        assertNull(duplicateSkipPlan(classifyDownloadLinks(listOf(a)), history))
        assertEquals(listOf(0), duplicateSkipPlan(classifyDownloadLinks(listOf(b, b)), emptyMap())!!.keep)
    }
}
