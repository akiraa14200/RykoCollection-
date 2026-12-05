package com.rykocollection.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenreDistributionCalculatorTest {
    @Test
    fun relevanceRanksProduceUnequalPercentagesThatTotalOneHundred() {
        val profile = GenreDistributionCalculator.calculate(
            genres = listOf("Action", "Fantasy", "Drama"),
            tags = listOf(
                AniListMediaTag(id = 1, name = "Magic", rank = 95),
                AniListMediaTag(id = 2, name = "Martial Arts", rank = 75),
                AniListMediaTag(id = 3, name = "Swordplay", rank = 60),
                AniListMediaTag(id = 4, name = "Tragedy", rank = 40)
            )
        )

        assertEquals(100, profile.distribution.sumOf { it.percentage })
        assertTrue(profile.distribution.map { it.percentage }.distinct().size > 1)
        assertEquals("Fantasy", profile.distribution.first().name)
    }

    @Test
    fun spoilerAndAdultTagsDoNotAffectDistribution() {
        val profile = GenreDistributionCalculator.calculate(
            genres = listOf("Action", "Fantasy"),
            tags = listOf(
                AniListMediaTag(id = 1, name = "Martial Arts", rank = 90),
                AniListMediaTag(id = 2, name = "Magic", rank = 85),
                AniListMediaTag(id = 3, name = "Swordplay", rank = 100, isGeneralSpoiler = true),
                AniListMediaTag(id = 4, name = "Demons", rank = 100, isAdult = true)
            )
        )

        assertEquals(2, profile.distribution.size)
        assertEquals(listOf("Martial Arts"), profile.distribution.first { it.name == "Action" }.supportingTags)
        assertEquals(listOf("Magic"), profile.distribution.first { it.name == "Fantasy" }.supportingTags)
    }

    @Test
    fun insufficientEvidenceDoesNotInventPercentages() {
        val profile = GenreDistributionCalculator.calculate(
            genres = listOf("Action", "Fantasy", "Comedy"),
            tags = listOf(AniListMediaTag(id = 1, name = "Martial Arts", rank = 95))
        )

        assertTrue(profile.distribution.isEmpty())
    }
}
