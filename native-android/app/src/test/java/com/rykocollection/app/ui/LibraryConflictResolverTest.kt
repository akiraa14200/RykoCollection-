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
        dirtyFields: Set<String> = emptySet()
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
        dirtyFields = dirtyFields
    )

    @Test
    fun progressUsesMaximumOfLocalAndRemote() {
        val result = LibraryConflictResolver.merge(entry(45), entry(50))
        assertEquals(50, result.entry.progress)
    }

    @Test
    fun localProgressAheadIsQueuedForPush() {
        val result = LibraryConflictResolver.merge(entry(55), entry(50))
        assertEquals(55, result.entry.progress)
        assertTrue(result.shouldPush)
        assertTrue(result.entry.dirty)
    }

    @Test
    fun remoteCompletionWinsOverLocalPlanning() {
        val result = LibraryConflictResolver.merge(
            entry(20, status = "Plan to Read"),
            entry(100, status = "Completed")
        )
        assertEquals("Completed", result.entry.status)
    }

    @Test
    fun scoreConflictKeepsLocalScoreAndIsReported() {
        val result = LibraryConflictResolver.merge(entry(20, score = 90.0, dirtyFields = setOf("score")), entry(20, score = 70.0))
        assertEquals(90.0, result.entry.score)
        assertTrue(result.scoreConflict)
    }

    @Test
    fun longerNoteIsPreserved() {
        val result = LibraryConflictResolver.merge(
            entry(20, notes = "Short", dirtyFields = setOf("notes")),
            entry(20, notes = "A much longer remote note")
        )
        assertEquals("A much longer remote note", result.entry.notes)
        assertTrue(result.notesMerged)
    }

    @Test
    fun customListsAreUnioned() {
        val result = LibraryConflictResolver.merge(
            entry(20, customLists = mapOf("Favourites" to true)),
            entry(20, customLists = mapOf("Waiting for Season" to true))
        )
        assertEquals(setOf("Favourites", "Waiting for Season"), result.entry.customLists.keys)
        assertFalse(result.entry.customLists.values.any { !it })
    }
}
