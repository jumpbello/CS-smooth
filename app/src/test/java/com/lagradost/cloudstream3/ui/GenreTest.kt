package com.lagradost.cloudstream3.ui

import com.lagradost.cloudstream3.ui.search.animeGenres
import com.lagradost.cloudstream3.ui.search.animeQuery
import com.lagradost.cloudstream3.ui.search.catalogGenre
import org.junit.Assert.assertEquals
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
    fun animeQueryAlwaysHidesAdultTitles() {
        val query = animeQuery("Slice of Life", 2)
        assertTrue(query.contains("page:2") && query.contains("genre:\"Slice of Life\""))
        assertTrue(query.contains("isAdult:false"))
        assertTrue(animeGenres.none { it == "Hentai" || it == "Ecchi" })
    }
}
