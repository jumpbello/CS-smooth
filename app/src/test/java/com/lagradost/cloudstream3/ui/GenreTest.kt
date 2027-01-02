package com.lagradost.cloudstream3.ui

import com.lagradost.cloudstream3.ui.search.adultAnimeGenres
import com.lagradost.cloudstream3.ui.search.animeGenres
import com.lagradost.cloudstream3.ui.search.animeQuery
import com.lagradost.cloudstream3.ui.search.catalogGenre
import com.lagradost.cloudstream3.ui.search.malGenreIds
import com.lagradost.cloudstream3.ui.search.malUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenreTest {
    @Test
    fun providerTagsMapToCatalogGenres() {
        assertEquals("Action", catalogGenre(" action "))
        assertEquals("Comedy", catalogGenre("Komedi"))
        assertEquals("Sci-Fi", catalogGenre("Science Fiction"))
        assertNull(catalogGenre("Isekai"))
    }

    @Test
    fun malUrlCoversEveryGenreAndHidesAdultTitlesByDefault() {
        assertTrue((animeGenres + adultAnimeGenres).all { it in malGenreIds })
        val url = malUrl("Thriller", 3)
        assertTrue(url.startsWith("https://api.tenrai.org/v1/anime?"))
        assertTrue(url.contains("sfw=true") && url.contains("genres_exclude=9,12,49"))
        assertTrue(url.contains("page=3") && url.endsWith("&genres=41"))
    }

    @Test
    fun animeQueryHidesAdultTitlesByDefault() {
        val query = animeQuery("Slice of Life", 2)
        assertTrue(query.contains("page:2") && query.contains("genre:\"Slice of Life\""))
        assertTrue(query.contains("isAdult:false") && query.contains("genre_not_in"))
        assertTrue(animeGenres.none { it in adultAnimeGenres })
    }

    @Test
    fun adultToggleRemovesCatalogRestrictions() {
        val url = malUrl("Hentai", 1, adult = true)
        assertFalse(url.contains("sfw") || url.contains("genres_exclude"))
        assertTrue(url.endsWith("&genres=12"))
        val query = animeQuery("Ecchi", 1, adult = true)
        assertFalse(query.contains("isAdult") || query.contains("genre_not_in"))
        assertTrue(query.contains("genre:\"Ecchi\""))
    }
}
