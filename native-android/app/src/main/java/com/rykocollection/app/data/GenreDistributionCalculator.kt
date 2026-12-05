package com.rykocollection.app.data

/**
 * Builds a cautious, local estimate from AniList's tag relevance ranks.
 * AniList does not publish genre percentages; these values are relative metadata
 * emphasis and are shown only when at least two official genres have evidence.
 */
data class GenreDistributionItem(
    val name: String,
    val percentage: Int,
    val supportingTags: List<String>
)

data class GenreProfile(
    val distribution: List<GenreDistributionItem>,
    val themes: List<String>
)

object GenreDistributionCalculator {
    private const val MIN_TAG_RANK = 50

    private val tagToGenre = mapOf(
        "martial arts" to "Action",
        "swordplay" to "Action",
        "war" to "Action",
        "super power" to "Action",
        "assassins" to "Action",
        "revenge" to "Action",
        "dungeon" to "Adventure",
        "survival" to "Adventure",
        "exploration" to "Adventure",
        "travel" to "Adventure",
        "pirates" to "Adventure",
        "magic" to "Fantasy",
        "mythology" to "Fantasy",
        "dragons" to "Fantasy",
        "demons" to "Fantasy",
        "monsters" to "Fantasy",
        "vampire" to "Fantasy",
        "fairies" to "Fantasy",
        "parody" to "Comedy",
        "satire" to "Comedy",
        "slapstick" to "Comedy",
        "tragedy" to "Drama",
        "psychological" to "Drama",
        "coming of age" to "Drama",
        "ghost" to "Horror",
        "zombies" to "Horror",
        "body horror" to "Horror",
        "gore" to "Horror",
        "detective" to "Mystery",
        "conspiracy" to "Mystery",
        "thriller" to "Mystery",
        "crime" to "Mystery",
        "first love" to "Romance",
        "love triangle" to "Romance",
        "unrequited love" to "Romance",
        "marriage" to "Romance",
        "space" to "Sci-Fi",
        "mecha" to "Sci-Fi",
        "cyberpunk" to "Sci-Fi",
        "artificial intelligence" to "Sci-Fi",
        "time travel" to "Sci-Fi",
        "family life" to "Slice of Life",
        "workplace" to "Slice of Life",
        "cooking" to "Slice of Life",
        "iyashikei" to "Slice of Life",
        "basketball" to "Sports",
        "football" to "Sports",
        "baseball" to "Sports",
        "soccer" to "Sports",
        "volleyball" to "Sports"
    )

    fun calculate(genres: List<String>, tags: List<AniListMediaTag>): GenreProfile {
        val officialGenres = genres.distinctBy { it.trim().lowercase() }
            .filter { it.isNotBlank() }
        val usableTags = tags.asSequence()
            .filter { !it.isAdult && !it.isGeneralSpoiler && !it.isMediaSpoiler }
            .filter { it.rank >= MIN_TAG_RANK && it.name.isNotBlank() }
            .distinctBy { it.name.trim().lowercase() }
            .toList()

        val officialByKey = officialGenres.associateBy { it.trim().lowercase() }
        val evidence = linkedMapOf<String, MutableList<AniListMediaTag>>()
        usableTags.forEach { tag ->
            val mappedGenre = tagToGenre[tag.name.trim().lowercase()] ?: return@forEach
            val officialName = officialByKey[mappedGenre.lowercase()] ?: return@forEach
            evidence.getOrPut(officialName) { mutableListOf() }.add(tag)
        }

        val distribution = if (evidence.size >= 2) {
            val totals = evidence.mapValues { (_, values) -> values.sumOf { it.rank.toDouble() } }
            val total = totals.values.sum()
            val raw = totals.mapValues { (_, score) -> score / total * 100.0 }
            val floors = raw.mapValues { (_, value) -> kotlin.math.floor(value).toInt() }
            val remaining = 100 - floors.values.sum()
            val bonusGenres = raw.entries
                .sortedByDescending { it.value - kotlin.math.floor(it.value) }
                .take(remaining)
                .map { it.key }
                .toSet()

            evidence.entries.map { (name, supporting) ->
                GenreDistributionItem(
                    name = name,
                    percentage = floors.getValue(name) + if (name in bonusGenres) 1 else 0,
                    supportingTags = supporting.sortedByDescending { it.rank }.map { it.name }
                )
            }.sortedByDescending { it.percentage }
        } else {
            emptyList()
        }

        val mappedNames = usableTags.mapNotNull { tagToGenre[it.name.trim().lowercase()] }.toSet()
        val themes = usableTags.asSequence()
            .filter { tagToGenre[it.name.trim().lowercase()] == null }
            .map { it.name.trim() }
            .distinctBy { it.lowercase() }
            .take(6)
            .toList()

        return GenreProfile(distribution = distribution, themes = themes)
    }
}
