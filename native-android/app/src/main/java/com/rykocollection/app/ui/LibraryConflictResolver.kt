package com.rykocollection.app.ui

// Purpose: Merge local and AniList list fields without replacing a newer local record wholesale.
internal data class LibraryMergeResult(
    val entry: LibraryEntry,
    val shouldPush: Boolean,
    val scoreConflict: Boolean,
    val notesMerged: Boolean
)

internal object LibraryConflictResolver {
    fun merge(local: LibraryEntry, remote: LibraryEntry): LibraryMergeResult {
        val progress = maxOf(local.progress, remote.progress)
        val status = if (
            local.status in setOf("Plan to Read", "Plan to Watch") &&
            remote.status == "Completed"
        ) remote.status else local.status

        val scoreConflict = local.score != remote.score
        val score = if (scoreConflict) local.score else remote.score ?: local.score
        val localNotes = local.notes.orEmpty()
        val remoteNotes = remote.notes.orEmpty()
        val notes = when {
            localNotes.length > remoteNotes.length -> local.notes
            remoteNotes.length > localNotes.length -> remote.notes
            localNotes.isNotBlank() -> local.notes
            else -> remote.notes
        }
        val notesMerged = localNotes != remoteNotes
        val customLists = (local.customLists.keys + remote.customLists.keys).associateWith { key ->
            local.customLists[key] == true || remote.customLists[key] == true
        }.filterValues { it }

        val merged = local.copy(
            progress = progress,
            status = status,
            score = score,
            notes = notes,
            customLists = customLists,
            progressVolumes = maxOf(local.progressVolumes, remote.progressVolumes),
            repeatCount = maxOf(local.repeatCount, remote.repeatCount),
            remoteUpdatedAt = remote.remoteUpdatedAt,
            lastSyncedAt = remote.lastSyncedAt,
            lastReadAt = listOfNotNull(local.lastReadAt, remote.lastReadAt).maxOrNull()
        )
        val shouldPush = merged.progress != remote.progress ||
            merged.status != remote.status ||
            merged.score != remote.score ||
            merged.notes != remote.notes ||
            merged.customLists != remote.customLists ||
            merged.progressVolumes != remote.progressVolumes ||
            merged.repeatCount != remote.repeatCount ||
            merged.isPrivate != remote.isPrivate ||
            merged.hiddenFromStatusLists != remote.hiddenFromStatusLists

        return LibraryMergeResult(
            entry = merged.copy(dirty = shouldPush),
            shouldPush = shouldPush,
            scoreConflict = scoreConflict,
            notesMerged = notesMerged
        )
    }
}
