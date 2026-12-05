package com.rykocollection.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryConflictResolverTest {
    private fun entry(
        progress: Int,
        status: String = "Reading",
        score: Double? = 80.0,
        notes: String? = null,
        customLists: Map<String, Boolean> = emptyMap(),
        remoteUpdatedAt: Long = 100L,
        dirtyFields: Set<String> = emptySet(),
        progressVolumes: Int = 0,
        repeatCount: Int = 0
    ) = LibraryEntry(
        id = 12,
        type = "Manga",
        title = "Test manga",
        cover = "",
        format = "MANGA",
        status = status,
        progress = progress,
        total = 100,
        savedAt = 1L,
        score = score,
        notes = notes,
        customLists = customLists,
        remoteUpdatedAt = remoteUpdatedAt,
        dirtyFields = dirtyFields,
        progressVolumes = progressVolumes,
        repeatCount = repeatCount
    )

    @Test
    fun untouchedProgressUsesRemoteValue() {
        val result = LibraryConflictResolver.merge(entry(45), entry(50))
        assertEquals(50, result.entry.progress)
        assertFalse(result.shouldPush)
    }

    @Test
    fun explicitlyEditedProgressCanMoveDown() {
        val result = LibraryConflictResolver.merge(entry(45, dirtyFields = setOf("progress")), entry(50))
        assertEquals(45, result.entry.progress)
        assertTrue(result.shouldPush)
        assertTrue(result.entry.dirty)
    }

    @Test
    fun explicitlyEditedProgressCanMoveUp() {
        val result = LibraryConflictResolver.merge(entry(55, dirtyFields = setOf("progress")), entry(50))
        assertEquals(55, result.entry.progress)
        assertTrue(result.shouldPush)
    }

    @Test
    fun remoteCompletionWinsWhenLocalStatusWasNotEdited() {
        val result = LibraryConflictResolver.merge(entry(20, status = "Plan to Read"), entry(100, status = "Completed"))
        assertEquals("Completed", result.entry.status)
    }

    @Test
    fun explicitlyEditedLocalStatusWins() {
        val result = LibraryConflictResolver.merge(
            entry(20, status = "On Hold", dirtyFields = setOf("status")),
            entry(100, status = "Completed")
        )
        assertEquals("On Hold", result.entry.status)
        assertTrue(result.shouldPush)
    }

    @Test
    fun scoreConflictKeepsExplicitLocalScore() {
        val result = LibraryConflictResolver.merge(
            entry(20, score = 90.0, dirtyFields = setOf("score")),
            entry(20, score = 70.0)
        )
        assertEquals(90.0, result.entry.score)
        assertTrue(result.scoreConflict)
    }

    @Test
    fun explicitlyEditedShorterNoteIsPreserved() {
        val result = LibraryConflictResolver.merge(
            entry(20, notes = "Short", dirtyFields = setOf("notes")),
            entry(20, notes = "A much longer remote note")
        )
        assertEquals("Short", result.entry.notes)
        assertTrue(result.notesMerged)
        assertTrue(result.shouldPush)
    }

    @Test
    fun explicitlyClearedNotesStayCleared() {
        val result = LibraryConflictResolver.merge(
            entry(20, notes = null, dirtyFields = setOf("notes")),
            entry(20, notes = "Remote note")
        )
        assertEquals(null, result.entry.notes)
        assertTrue(result.shouldPush)
    }

    @Test
    fun explicitlyRemovedCustomListIsNotRestored() {
        val result = LibraryConflictResolver.merge(
            entry(20, customLists = emptyMap(), dirtyFields = setOf("customLists")),
            entry(20, customLists = mapOf("Favourites" to true))
        )
        assertTrue(result.entry.customLists.isEmpty())
        assertTrue(result.shouldPush)
    }

    @Test
    fun untouchedCustomListsUseRemoteSnapshot() {
        val result = LibraryConflictResolver.merge(
            entry(20, customLists = mapOf("Old local" to true)),
            entry(20, customLists = mapOf("Remote list" to true))
        )
        assertEquals(setOf("Remote list"), result.entry.customLists.keys)
    }
}
