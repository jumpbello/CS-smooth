package com.lagradost.cloudstream3.ui.search

/** Genre yang dikenal katalog Cinemeta. */
val catalogGenres = listOf(
    "Action", "Adventure", "Animation", "Biography", "Comedy", "Crime", "Documentary", "Drama",
    "Family", "Fantasy", "History", "Horror", "Mystery", "Romance", "Sci-Fi", "Sport",
    "Thriller", "War", "Western",
)

/** Genre anime di AniList; Ecchi dan Hentai sengaja tidak ada. */
val animeGenres = listOf(
    "Action", "Adventure", "Comedy", "Drama", "Fantasy", "Horror", "Mahou Shoujo", "Mecha", "Music",
    "Mystery", "Psychological", "Romance", "Sci-Fi", "Slice of Life", "Sports", "Supernatural", "Thriller",
)

/** ID genre MyAnimeList untuk tiap isi [animeGenres]. MAL menyebut Thriller "Suspense". */
val malGenreIds = mapOf(
    "Action" to 1, "Adventure" to 2, "Comedy" to 4, "Drama" to 8, "Fantasy" to 10, "Horror" to 14,
    "Mahou Shoujo" to 66, "Mecha" to 18, "Music" to 19, "Mystery" to 7, "Psychological" to 40,
    "Romance" to 22, "Sci-Fi" to 24, "Slice of Life" to 36, "Sports" to 30, "Supernatural" to 37,
    "Thriller" to 41,
)

/** Tidak ditampilkan di katalog, juga kalau server mengabaikan pengecualiannya. */
val hiddenAnimeGenres = setOf("Ecchi", "Hentai", "Erotica")

/**
 * MyAnimeList lewat Tenrai (tidak resmi, tanpa kunci, format sama dengan Jikan v4 yang sudah ditutup).
 * Ecchi, Hentai, Erotica dikecualikan.
 */
fun malUrl(genre: String?, page: Int) =
    "https://api.tenrai.org/v1/anime?sfw=true&genres_exclude=9,12,49&order_by=members&sort=desc&limit=25&page=$page" +
            genre?.let { "&genres=${malGenreIds.getValue(it)}" }.orEmpty()

/** Katalog anime publik; judul dewasa disaring di permintaannya. [genre] harus dari [animeGenres]. */
fun animeQuery(genre: String?, page: Int) =
    "query{Page(page:$page,perPage:30){media(type:ANIME,${genre?.let { "genre:\"$it\"," }.orEmpty()}isAdult:false," +
            "genre_not_in:[\"Ecchi\",\"Hentai\"],sort:POPULARITY_DESC){title{romaji english}coverImage{large}" +
            "seasonYear genres averageScore}}}"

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
