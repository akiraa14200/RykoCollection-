package com.rykocollection.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AniListSyncPolicyTest {
    @Test
    fun unchangedSidesDoNotWrite() {
        assertEquals(AniListSyncDecision.NO_CHANGE, AniListSyncPolicy.decide(100, 100_000, 100))
    }

    @Test
    fun remoteOnlyChangeIsImported() {
        assertEquals(AniListSyncDecision.IMPORT_REMOTE, AniListSyncPolicy.decide(100, 100_000, 101))
    }

    @Test
    fun localOnlyChangeIsUploaded() {
        assertEquals(AniListSyncDecision.UPLOAD_LOCAL, AniListSyncPolicy.decide(100, 100_001, 100))
    }

    @Test
    fun bothChangedUseFieldLevelMergeWhenLocalIsNewer() {
        assertEquals(AniListSyncDecision.MERGE_FIELDS, AniListSyncPolicy.decide(100, 102_001, 102))
    }

    @Test
    fun bothChangedUseFieldLevelMergeWhenRemoteIsNewer() {
        assertEquals(AniListSyncDecision.MERGE_FIELDS, AniListSyncPolicy.decide(100, 101_000, 102))
    }

    @Test
    fun equalTimestampsAlsoUseFieldLevelMerge() {
        assertEquals(AniListSyncDecision.MERGE_FIELDS, AniListSyncPolicy.decide(100, 102_000, 102))
    }
}
