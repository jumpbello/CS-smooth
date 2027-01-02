package com.lagradost.cloudstream3.ui.search

/** Genre yang dikenal katalog Cinemeta. */
val catalogGenres = listOf(
    "Action", "Adventure", "Animation", "Biography", "Comedy", "Crime", "Documentary", "Drama",
    "Family", "Fantasy", "History", "Horror", "Mystery", "Romance", "Sci-Fi", "Sport",
    "Thriller", "War", "Western",
)

private val genreAliases = mapOf(
    "aksi" to "Action", "petualangan" to "Adventure", "animasi" to "Animation", "anime" to "Animation",
    "cartoon" to "Animation", "komedi" to "Comedy", "kejahatan" to "Crime", "dokumenter" to "Documentary",
    "keluarga" to "Family", "fantasi" to "Fantasy", "sejarah" to "History", "horor" to "Horror",
    "misteri" to "Mystery", "romantis" to "Romance", "science fiction" to "Sci-Fi", "sci fi" to "Sci-Fi",
    "scifi" to "Sci-Fi", "sports" to "Sport", "olahraga" to "Sport", "perang" to "War",
)

/** Samakan tulisan genre dari penyedia dengan genre katalog; null kalau tidak ada padanannya. */
fun catalogGenre(tag: String): String? {
    val wanted = tag.trim().lowercase()
    return catalogGenres.firstOrNull { it.lowercase() == wanted } ?: genreAliases[wanted]
}
