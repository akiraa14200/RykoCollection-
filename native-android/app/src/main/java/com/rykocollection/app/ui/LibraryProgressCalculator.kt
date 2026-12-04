package com.rykocollection.app.ui

import java.util.Calendar

// Purpose: Apply safe progress, auto-start, and auto-complete rules consistently for anime and manga.
internal object LibraryProgressCalculator {
    fun apply(entry: LibraryEntry, requestedProgress: Int, nowMillis: Long): LibraryEntry {
        val maximum = entry.total.takeIf { it > 0 } ?: Int.MAX_VALUE
        val progress = requestedProgress.coerceIn(0, maximum)
        val date = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val year = date.get(Calendar.YEAR)
        val month = date.get(Calendar.MONTH) + 1
        val day = date.get(Calendar.DAY_OF_MONTH)

        val started = progress > 0 && entry.startedAtYear == null
        val shouldComplete = entry.total > 0 &&
            progress >= entry.total &&
            entry.status !in setOf("On Hold", "Dropped")
        val wasAutoCompleted = entry.status == "Completed" && entry.total > 0 && entry.progress >= entry.total
        val shouldReopen = wasAutoCompleted && progress < entry.total

        return entry.copy(
            progress = progress,
            status = when {
                shouldComplete -> "Completed"
                shouldReopen -> if (entry.type == "Manga") "Reading" else "Watching"
                else -> entry.status
            },
            startedAtYear = if (started) year else entry.startedAtYear,
            startedAtMonth = if (started) month else entry.startedAtMonth,
            startedAtDay = if (started) day else entry.startedAtDay,
            completedAtYear = when {
                shouldComplete && entry.completedAtYear == null -> year
                shouldReopen -> null
                else -> entry.completedAtYear
            },
            completedAtMonth = when {
                shouldComplete && entry.completedAtYear == null -> month
                shouldReopen -> null
                else -> entry.completedAtMonth
            },
            completedAtDay = when {
                shouldComplete && entry.completedAtYear == null -> day
                shouldReopen -> null
                else -> entry.completedAtDay
            }
        )
    }
}
