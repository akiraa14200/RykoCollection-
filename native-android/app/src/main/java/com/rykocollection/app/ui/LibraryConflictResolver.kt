package com.rykocollection.app.ui

internal data class LibraryMergeResult(
    val entry: LibraryEntry,
    val shouldPush: Boolean,
    val scoreConflict: Boolean,
    val notesMerged: Boolean
)

internal object LibraryConflictResolver {
    fun merge(local: LibraryEntry, remote: LibraryEntry): LibraryMergeResult {
        val localFields = local.dirtyFields
        val progress = if ("progress" in localFields) local.progress else remote.progress
        val status = if ("status" in localFields) local.status else remote.status
        val scoreConflict = "score" in localFields && local.score != remote.score
        val score = if ("score" in localFields) local.score else remote.score
        val localNotes = local.notes.orEmpty()
        val remoteNotes = remote.notes.orEmpty()
        val notesConflict = "notes" in localFields && localNotes != remoteNotes
        val notes = if ("notes" in localFields) local.notes else remote.notes
        val customLists = if ("customLists" in localFields) {
            local.customLists.filterValues { it }
        } else {
            remote.customLists.filterValues { it }
        }

        val merged = local.copy(
            progress = progress,
            status = status,
            score = score,
            notes = notes,
            customLists = customLists,
            progressVolumes = if ("progressVolumes" in localFields) local.progressVolumes else remote.progressVolumes,
            repeatCount = if ("repeatCount" in localFields) local.repeatCount else remote.repeatCount,
            isPrivate = if ("isPrivate" in localFields) local.isPrivate else remote.isPrivate,
            hiddenFromStatusLists = if ("hiddenFromStatusLists" in localFields) local.hiddenFromStatusLists else remote.hiddenFromStatusLists,
            priority = if ("priority" in localFields) local.priority else remote.priority,
            startedAtYear = if ("startedAt" in localFields) local.startedAtYear else remote.startedAtYear,
            startedAtMonth = if ("startedAt" in localFields) local.startedAtMonth else remote.startedAtMonth,
            startedAtDay = if ("startedAt" in localFields) local.startedAtDay else remote.startedAtDay,
            completedAtYear = if ("completedAt" in localFields) local.completedAtYear else remote.completedAtYear,
            completedAtMonth = if ("completedAt" in localFields) local.completedAtMonth else remote.completedAtMonth,
            completedAtDay = if ("completedAt" in localFields) local.completedAtDay else remote.completedAtDay,
            remoteUpdatedAt = remote.remoteUpdatedAt,
            lastSyncedAt = remote.lastSyncedAt,
            lastReadAt = listOfNotNull(local.lastReadAt, remote.lastReadAt).maxOrNull()
        )
        val pushFields = buildSet {
            if (merged.progress != remote.progress) add("progress")
            if (merged.status != remote.status) add("status")
            if (merged.score != remote.score) add("score")
            if (merged.notes != remote.notes) add("notes")
            if (merged.customLists != remote.customLists) add("customLists")
            if (merged.progressVolumes != remote.progressVolumes) add("progressVolumes")
            if (merged.repeatCount != remote.repeatCount) add("repeatCount")
            if (merged.isPrivate != remote.isPrivate) add("isPrivate")
            if (merged.hiddenFromStatusLists != remote.hiddenFromStatusLists) add("hiddenFromStatusLists")
            if (merged.priority != remote.priority) add("priority")
            if (merged.startedAtYear != remote.startedAtYear || merged.startedAtMonth != remote.startedAtMonth || merged.startedAtDay != remote.startedAtDay) add("startedAt")
            if (merged.completedAtYear != remote.completedAtYear || merged.completedAtMonth != remote.completedAtMonth || merged.completedAtDay != remote.completedAtDay) add("completedAt")
        }
        val shouldPush = pushFields.isNotEmpty()

        return LibraryMergeResult(
            entry = merged.copy(dirty = shouldPush, dirtyFields = pushFields),
            shouldPush = shouldPush,
            scoreConflict = scoreConflict,
            notesMerged = notesConflict
        )
    }
}
