package com.rykocollection.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class LibraryProgressCalculatorTest {
    private fun entry(
        type: String = "Manga",
        status: String = "Reading",
        progress: Int = 0,
        total: Int = 10
    ) = LibraryEntry(
        id = 1,
        type = type,
        title = "Test title",
        cover = "",
        format = "",
        status = status,
        progress = progress,
        total = total,
        savedAt = 1L
    )

    @Test
    fun firstProgressAutomaticallySetsStartedDate() {
        val result = LibraryProgressCalculator.apply(entry(), 1, 1_767_000_000_000L)
        assertEquals(1, result.progress)
        assertEquals(Calendar.getInstance().apply { timeInMillis = 1_767_000_000_000L }.get(Calendar.YEAR), result.startedAtYear)
        assertEquals(true, result.startedAtMonth != null)
        assertEquals(true, result.startedAtDay != null)
        assertEquals("Reading", result.status)
    }

    @Test
    fun reachingKnownTotalAutomaticallyCompletes() {
        val result = LibraryProgressCalculator.apply(entry(progress = 9, total = 10), 10, 1_767_000_000_000L)
        assertEquals(10, result.progress)
        assertEquals("Completed", result.status)
        assertEquals(Calendar.getInstance().apply { timeInMillis = 1_767_000_000_000L }.get(Calendar.YEAR), result.completedAtYear)
    }

    @Test
    fun onHoldAndDroppedAreNotAutomaticallyCompleted() {
        val onHold = LibraryProgressCalculator.apply(entry(status = "On Hold", progress = 9), 10, 1_767_000_000_000L)
        val dropped = LibraryProgressCalculator.apply(entry(status = "Dropped", progress = 9), 10, 1_767_000_000_000L)
        assertEquals("On Hold", onHold.status)
        assertEquals("Dropped", dropped.status)
    }

    @Test
    fun reducingAutoCompletedProgressReopensEntry() {
        val completed = entry(status = "Completed", progress = 10, total = 10).copy(
            completedAtYear = 2026,
            completedAtMonth = 1,
            completedAtDay = 1
        )
        val result = LibraryProgressCalculator.apply(completed, 9, 1_767_000_000_000L)
        assertEquals("Reading", result.status)
        assertNull(result.completedAtYear)
        assertNull(result.completedAtMonth)
        assertNull(result.completedAtDay)
    }

    @Test
    fun progressNeverGoesBelowZeroOrAboveKnownTotal() {
        assertEquals(0, LibraryProgressCalculator.apply(entry(), -5, 1L).progress)
        assertEquals(10, LibraryProgressCalculator.apply(entry(), 99, 1L).progress)
    }
}
