package com.rykocollection.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MangaChapterCacheKeyTest {
    @Test
    fun differentMediaIdsNeverShareChapterCacheEntries() {
        assertNotEquals(
            mangaChapterCacheKey(mediaId = 101, page = 0),
            mangaChapterCacheKey(mediaId = 202, page = 0)
        )
    }

    @Test
    fun pagesAndLanguagesHaveIndependentCacheEntries() {
        val firstPage = mangaChapterCacheKey(mediaId = 101, page = 0, language = "en")
        assertNotEquals(firstPage, mangaChapterCacheKey(mediaId = 101, page = 1, language = "en"))
        assertNotEquals(firstPage, mangaChapterCacheKey(mediaId = 101, page = 0, language = "ja"))
    }

    @Test
    fun languageIsNormalized() {
        assertEquals(
            mangaChapterCacheKey(mediaId = 101, page = 0, language = "EN"),
            mangaChapterCacheKey(mediaId = 101, page = 0, language = "en")
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidMediaIds() {
        mangaChapterCacheKey(mediaId = 0, page = 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativePages() {
        mangaChapterCacheKey(mediaId = 101, page = -1)
    }
}
