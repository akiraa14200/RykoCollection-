package com.rykocollection.app.ui

/**
 * Deterministic three-way sync policy. AniList timestamps are seconds; local timestamps are milliseconds.
 */
internal enum class AniListSyncDecision {
    NO_CHANGE,
    IMPORT_REMOTE,
    UPLOAD_LOCAL,
    CONFLICT_UPLOAD_LOCAL,
    CONFLICT_IMPORT_REMOTE
}

internal object AniListSyncPolicy {
    fun decide(baseRemoteTime: Long, localUpdatedAt: Long, remoteUpdatedAt: Long): AniListSyncDecision {
        val localChanged = localUpdatedAt > baseRemoteTime * 1000L
        val remoteChanged = remoteUpdatedAt > baseRemoteTime
        return when {
            !localChanged && !remoteChanged -> AniListSyncDecision.NO_CHANGE
            !localChanged && remoteChanged -> AniListSyncDecision.IMPORT_REMOTE
            localChanged && !remoteChanged -> AniListSyncDecision.UPLOAD_LOCAL
            localUpdatedAt >= remoteUpdatedAt * 1000L -> AniListSyncDecision.CONFLICT_UPLOAD_LOCAL
            else -> AniListSyncDecision.CONFLICT_IMPORT_REMOTE
        }
    }
}
