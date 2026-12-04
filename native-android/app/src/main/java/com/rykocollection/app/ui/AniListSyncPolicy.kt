package com.rykocollection.app.ui

/**
 * Deterministic three-way sync policy.
 *
 * AniList updatedAt values are Unix seconds; local updatedAt values are milliseconds.
 * If both sides changed since the last confirmed remote revision, the newer timestamp
 * wins. Exact ties are resolved in favour of AniList to avoid endless re-upload loops.
 */
internal enum class AniListSyncDecision {
    NO_CHANGE,
    IMPORT_REMOTE,
    UPLOAD_LOCAL,
    MERGE_FIELDS
}

internal object AniListSyncPolicy {
    fun decide(
        baseRemoteTime: Long,
        localUpdatedAt: Long,
        remoteUpdatedAt: Long
    ): AniListSyncDecision {
        val baseRemoteMillis = baseRemoteTime * 1_000L
        val remoteUpdatedMillis = remoteUpdatedAt * 1_000L

        val localChanged = localUpdatedAt > baseRemoteMillis
        val remoteChanged = remoteUpdatedAt > baseRemoteTime

        return when {
            !localChanged && !remoteChanged -> AniListSyncDecision.NO_CHANGE
            localChanged && !remoteChanged -> AniListSyncDecision.UPLOAD_LOCAL
            !localChanged && remoteChanged -> AniListSyncDecision.IMPORT_REMOTE
            localChanged && remoteChanged -> AniListSyncDecision.MERGE_FIELDS
            else -> AniListSyncDecision.NO_CHANGE
        }
    }
}
